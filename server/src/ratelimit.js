'use strict';
// Per-principal token bucket (memory) + daily write counter (SQLite, UTC day).

function makeLimiter(now = Date.now) {
  const buckets = new Map();
  /** Returns 0 when allowed, else seconds to wait. */
  function take(name, rpm, burst) {
    const t = now();
    let b = buckets.get(name);
    if (!b) { b = { tokens: burst, at: t }; buckets.set(name, b); }
    b.tokens = Math.min(burst, b.tokens + ((t - b.at) * rpm) / 60000);
    b.at = t;
    if (b.tokens >= 1) { b.tokens -= 1; return 0; }
    return Math.max(1, Math.ceil(((1 - b.tokens) * 60) / rpm));
  }
  return { take, reset: () => buckets.clear() };
}

/** Burst = a third of a minute's allowance: agents 30/min → 10, phone 120/min → 40. */
function burstFor(p) { return Math.max(1, Math.round(p.rpm / 3)); }

const utcDay = (ms) => new Date(ms).toISOString().slice(0, 10);

/** Counts one write for the agent; false when the daily limit is already used up. */
function takeWrite(db, p, now) {
  const day = utcDay(now);
  const row = db.get('SELECT n FROM write_counts WHERE agent = ? AND day = ?', p.name, day);
  if (row && row.n >= p.writes_per_day) return false;
  db.run('INSERT INTO write_counts(agent, day, n) VALUES(?, ?, 1) ON CONFLICT(agent, day) DO UPDATE SET n = n + 1', p.name, day);
  return true;
}

module.exports = { makeLimiter, burstFor, takeWrite, utcDay };
