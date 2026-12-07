'use strict';
// SQLite (node:sqlite) — parameterised statements only, WAL, numbered migrations.
const { DatabaseSync } = require('node:sqlite');
const crypto = require('node:crypto');

const MIGRATIONS = [
  `CREATE TABLE principals(
     name TEXT PRIMARY KEY, type TEXT NOT NULL CHECK(type IN ('phone','agent')),
     client_id TEXT NOT NULL UNIQUE, level TEXT NOT NULL DEFAULT 'view' CHECK(level IN ('view','edit_own','full')),
     rpm INTEGER NOT NULL, writes_per_day INTEGER NOT NULL, revoked_at INTEGER, created_at INTEGER NOT NULL, last_seen_at INTEGER);
   CREATE TABLE setup_keys(name TEXT PRIMARY KEY, secret TEXT NOT NULL, expires_at INTEGER NOT NULL);
   CREATE TABLE devices(id TEXT PRIMARY KEY, principal TEXT NOT NULL, key_hash BLOB NOT NULL,
     status TEXT NOT NULL CHECK(status IN ('active','replaced','offline')), link_version INTEGER,
     push_token TEXT, push_note TEXT, created_at INTEGER NOT NULL, last_seen_at INTEGER);
   CREATE TABLE mirror(device_id TEXT PRIMARY KEY, device_seq INTEGER NOT NULL, zone TEXT NOT NULL,
     body TEXT NOT NULL, received_at INTEGER NOT NULL);
   CREATE TABLE commands(id TEXT PRIMARY KEY, agent TEXT NOT NULL, request_id TEXT NOT NULL, level TEXT NOT NULL,
     change TEXT NOT NULL, status TEXT NOT NULL, reason TEXT, alarm_uuid TEXT, after TEXT, device_id TEXT,
     created_at INTEGER NOT NULL, expires_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, UNIQUE(agent, request_id));
   CREATE INDEX commands_status ON commands(status, expires_at);
   CREATE TABLE write_counts(agent TEXT NOT NULL, day TEXT NOT NULL, n INTEGER NOT NULL, PRIMARY KEY(agent, day));`,
  // 2 — v1.3 M2: setup keys are bound to the device that may reveal them. Keys stashed before had no device: dropped
  // (re-stash after the phone is linked). Principals, devices and commands are kept.
  `ALTER TABLE setup_keys ADD COLUMN device_id TEXT;
   DELETE FROM setup_keys WHERE device_id IS NULL;`,
  // 3 — v1.4 reliability: push bookkeeping (sweep re-push caps per command and per device, staleness after a push the phone
  // never fetched) + an index for retention. Additive only: the v1.3 image runs unchanged on this schema (rollback).
  `ALTER TABLE commands ADD COLUMN pushes INTEGER NOT NULL DEFAULT 0;
   ALTER TABLE commands ADD COLUMN pushed_at INTEGER;
   ALTER TABLE devices ADD COLUMN last_push_at INTEGER;
   ALTER TABLE devices ADD COLUMN last_fetch_at INTEGER;
   CREATE TABLE push_log(device_id TEXT NOT NULL, at INTEGER NOT NULL);
   CREATE INDEX push_log_dev ON push_log(device_id, at);
   CREATE INDEX commands_final ON commands(status, updated_at);`,
  // 4 — v1.5 (lane S5). F3: what the phone told the server about each agent's confirmation, per device (derived from the
  // phone's own Connected-agents calls; src/agentlevel.js). F9: push coalescing (push attempts since the phone last fetched
  // commands + when the last one started). Additive only: the v1.4 image runs unchanged on this schema (rollback).
  `CREATE TABLE agent_confirm(device_id TEXT NOT NULL, agent TEXT NOT NULL,
     level TEXT NOT NULL CHECK(level IN ('view','edit_own','full')), revoked INTEGER NOT NULL DEFAULT 0,
     confirmed_at INTEGER NOT NULL, PRIMARY KEY(device_id, agent));
   ALTER TABLE devices ADD COLUMN push_since_fetch INTEGER NOT NULL DEFAULT 0;
   ALTER TABLE devices ADD COLUMN push_attempt_at INTEGER;`,
  // 5 — v1.5.1 (lane S6) R2-4: when the device's first PUT /state was accepted. A keyless register of the same phone
  // principal may replace an active device that never uploaded (its register reply was lost). Every device that exists
  // at migration time counts as uploaded (conservative: it keeps blocking as before). Additive only: the v1.5 image runs
  // unchanged on this schema (rollback).
  `ALTER TABLE devices ADD COLUMN first_upload_at INTEGER;
   UPDATE devices SET first_upload_at = COALESCE((SELECT received_at FROM mirror WHERE mirror.device_id = devices.id), created_at);`,
];

function open(file) {
  const raw = new DatabaseSync(file);
  raw.exec('PRAGMA journal_mode=WAL; PRAGMA busy_timeout=5000; PRAGMA synchronous=NORMAL; PRAGMA foreign_keys=ON;');
  raw.exec('CREATE TABLE IF NOT EXISTS meta(k TEXT PRIMARY KEY, v TEXT NOT NULL)');
  const cache = new Map();
  const st = (sql) => { let s = cache.get(sql); if (!s) { s = raw.prepare(sql); cache.set(sql, s); } return s; };
  const db = {
    raw,
    get: (sql, ...p) => st(sql).get(...p),
    all: (sql, ...p) => st(sql).all(...p),
    run: (sql, ...p) => st(sql).run(...p),
    tx(fn) {
      raw.exec('BEGIN IMMEDIATE');
      try { const r = fn(); raw.exec('COMMIT'); return r; } catch (e) { raw.exec('ROLLBACK'); throw e; }
    },
    close: () => raw.close(),
  };
  const cur = Number((db.get("SELECT v FROM meta WHERE k='schema'") || { v: 0 }).v);
  for (let i = cur; i < MIGRATIONS.length; i++) {
    db.tx(() => { raw.exec(MIGRATIONS[i]); db.run("INSERT OR REPLACE INTO meta(k,v) VALUES('schema',?)", String(i + 1)); });
  }
  if (!db.get("SELECT v FROM meta WHERE k='session_key'")) {
    db.run("INSERT INTO meta(k,v) VALUES('session_key',?)", crypto.randomBytes(32).toString('hex'));
  }
  return db;
}

// ---- principals (shared by the server and bin/wakelu-admin)
const NAME_RE = /^[a-z0-9][a-z0-9-]{0,19}$/;
const CLIENT_ID_RE = /^[A-Za-z0-9._-]{1,128}$/;
const LEVELS = ['view', 'edit_own', 'full'];

function addPrincipal(db, { type, name, clientId, level, rpm, writesPerDay }, now = Date.now()) {
  if (!['phone', 'agent'].includes(type)) throw new Error('type must be phone or agent');
  if (!NAME_RE.test(name || '')) throw new Error('name must match ' + NAME_RE);
  if (!CLIENT_ID_RE.test(clientId || '')) throw new Error('client id must match ' + CLIENT_ID_RE);
  const lvl = type === 'phone' ? 'full' : (level || 'view');
  if (!LEVELS.includes(lvl)) throw new Error('level must be one of ' + LEVELS.join('|'));
  const r = Number(rpm ?? (type === 'phone' ? 120 : 30)), w = Number(writesPerDay ?? (type === 'phone' ? 0 : 500));
  if (!Number.isInteger(r) || r < 1 || r > 600 || !Number.isInteger(w) || w < 0 || w > 100000) throw new Error('bad rpm/writes-per-day');
  db.run('INSERT INTO principals(name,type,client_id,level,rpm,writes_per_day,created_at) VALUES(?,?,?,?,?,?,?)',
    name, type, clientId, lvl, r, w, now);
}

module.exports = { open, addPrincipal, NAME_RE, CLIENT_ID_RE, LEVELS, MIGRATIONS };
