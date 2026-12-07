'use strict';
// v1.4 R-S8: event-loop watchdog. The main thread measures how late its own 1 s timer fires; a lag over lagMs (10 s) logs
// one line and exits with code 70, so Docker's restart policy (unless-stopped) brings the server back. A loop that never
// comes back cannot measure anything, so a small worker thread backstops it: no heartbeat from the main thread for
// backstopMs (3 × lagMs) → SIGKILL of the whole process (exit 137; Docker restarts it the same way). When the whole process
// was frozen (docker pause, host suspend) the worker sees its own timer late too and gives the main thread a fresh
// backstop window, so the main thread's exit 70 path reports the lag.
const { Worker } = require('node:worker_threads');

const EXIT_CODE = 70;

const WORKER_SRC = `
const { workerData } = require('node:worker_threads');
const beat = new Int32Array(workerData.sab);
let seen = Atomics.load(beat, 0); let since = performance.now(); let prev = since;
setInterval(() => {
  const now = performance.now();
  if (now - prev > workerData.tickMs * 5) since = now; // this thread was frozen too: restart the window
  prev = now;
  const v = Atomics.load(beat, 0);
  if (v !== seen) { seen = v; since = now; return; }
  if (now - since > workerData.backstopMs) process.kill(process.pid, 'SIGKILL');
}, workerData.tickMs);
`;

/**
 * Start the watchdog. Returns { stop() }. Options are for tests; production uses the defaults.
 *  lagMs: measured timer lag that ends the process (exit 70); tickMs: timer period (default lagMs / 4, at most 1 s);
 *  backstopMs: worker kill window (default 3 × lagMs, never under 5 ticks); exit / log: injectable; worker: false = main
 *  thread check only.
 */
function start({ lagMs = 10000, tickMs, backstopMs, exit = (c) => process.exit(c), log = () => {}, worker = true } = {}) {
  tickMs = tickMs || Math.min(1000, Math.max(20, Math.floor(lagMs / 4)));
  backstopMs = Math.max(backstopMs || 3 * lagMs, 5 * tickMs);
  const sab = new SharedArrayBuffer(4);
  const beat = new Int32Array(sab);
  let expected = performance.now() + tickMs;
  let fired = false;
  const timer = setInterval(() => {
    const now = performance.now();
    const lag = now - expected;
    expected = now + tickMs;
    Atomics.add(beat, 0, 1);
    if (lag > lagMs && !fired) {
      fired = true;
      try { log({ t: new Date().toISOString(), evt: 'watchdog', lagMs: Math.round(lag), exit: EXIT_CODE }); } catch { /* exit anyway */ }
      exit(EXIT_CODE);
    }
  }, tickMs);
  timer.unref();
  let w = null;
  if (worker) {
    w = new Worker(WORKER_SRC, { eval: true, workerData: { sab, tickMs, backstopMs } });
    w.unref();
    w.on('error', () => { /* the main-thread check still runs */ });
  }
  return { stop() { clearInterval(timer); if (w) w.terminate(); } };
}

module.exports = { start, EXIT_CODE };
