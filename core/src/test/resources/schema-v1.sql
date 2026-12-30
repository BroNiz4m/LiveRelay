CREATE TABLE raw_frame (
  id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
  session_id TEXT NOT NULL,
  method TEXT NOT NULL,
  payload BLOB NOT NULL,
  received_at INTEGER NOT NULL,
  decode_status INTEGER NOT NULL
);
CREATE INDEX raw_frame_session ON raw_frame(session_id, id);
CREATE TABLE session (
  id TEXT NOT NULL PRIMARY KEY,
  room_id TEXT NOT NULL,
  streamer_user_id TEXT,
  streamer_handle TEXT NOT NULL,
  title TEXT,
  live_started_at INTEGER,
  live_ended_at INTEGER,
  first_monitored INTEGER NOT NULL,
  status TEXT NOT NULL,
  rules_version INTEGER NOT NULL
);
CREATE TABLE monitor_span (
  id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
  session_id TEXT NOT NULL,
  device_id TEXT NOT NULL,
  origin TEXT NOT NULL,
  started_at INTEGER NOT NULL,
  ended_at INTEGER,
  last_alive INTEGER NOT NULL,
  end_reason TEXT,
  app_version TEXT NOT NULL
);
CREATE INDEX span_session ON monitor_span(session_id, started_at);
CREATE TABLE event (
  seq INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
  session_id TEXT NOT NULL,
  event_key TEXT NOT NULL,
  key_kind TEXT NOT NULL,
  type TEXT NOT NULL,
  server_time INTEGER NOT NULL,
  received_at INTEGER NOT NULL,
  received_by TEXT NOT NULL,
  provenance TEXT NOT NULL,
  merge_conf TEXT NOT NULL,
  user_id TEXT,
  gift_id TEXT,
  streak_key TEXT,
  repeat_count INTEGER,
  counter INTEGER,
  body TEXT NOT NULL,
  v INTEGER NOT NULL
);
CREATE UNIQUE INDEX event_identity ON event(session_id, event_key);
CREATE INDEX event_time ON event(session_id, server_time);
CREATE INDEX event_type ON event(session_id, type, server_time);
CREATE INDEX event_streak ON event(session_id, streak_key);
CREATE INDEX event_gift_user ON event(session_id, user_id, server_time, event_key) WHERE type = 'GIFT';
CREATE TABLE gift_tx (
  session_id TEXT NOT NULL,
  tx_key TEXT NOT NULL,
  streak_key TEXT NOT NULL,
  user_id TEXT NOT NULL,
  gift_id TEXT NOT NULL,
  gift_name TEXT,
  quantity INTEGER NOT NULL,
  unit_coins INTEGER,
  first_time INTEGER NOT NULL,
  last_time INTEGER NOT NULL,
  state TEXT NOT NULL,
  provenance TEXT NOT NULL,
  to_guest INTEGER NOT NULL,
  PRIMARY KEY (session_id, tx_key)
);
CREATE INDEX gift_tx_user ON gift_tx(session_id, user_id);
CREATE INDEX gift_tx_streak ON gift_tx(session_id, streak_key);
CREATE INDEX gift_tx_state ON gift_tx(session_id, state);
CREATE TABLE gifter (
  session_id TEXT NOT NULL,
  user_id TEXT NOT NULL,
  handle TEXT,
  nickname TEXT,
  avatar_url TEXT,
  gift_count INTEGER NOT NULL,
  total_coins INTEGER NOT NULL,
  unknown_value_tx INTEGER NOT NULL,
  first_gift_at INTEGER NOT NULL,
  last_gift_at INTEGER NOT NULL,
  has_peer_data INTEGER NOT NULL,
  PRIMARY KEY (session_id, user_id)
);
CREATE TABLE alert_delivery (
  id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
  session_id TEXT,
  event_key TEXT,
  kind TEXT NOT NULL,
  outcome TEXT NOT NULL,
  at INTEGER NOT NULL,
  detail TEXT
);
CREATE TABLE peer (
  peer_id TEXT NOT NULL PRIMARY KEY,
  role TEXT NOT NULL,
  name TEXT NOT NULL,
  secret TEXT NOT NULL,
  host TEXT,
  port INTEGER,
  relay_url TEXT,
  paired_at INTEGER NOT NULL,
  revoked_at INTEGER
);
CREATE TABLE sync_state (
  session_id TEXT NOT NULL,
  peer_id TEXT NOT NULL,
  peer_epoch TEXT NOT NULL,
  acked_seq INTEGER NOT NULL,
  last_sync_at INTEGER NOT NULL,
  PRIMARY KEY (session_id, peer_id)
);
CREATE TABLE event_peer_seen (
  session_id TEXT NOT NULL,
  peer_id TEXT NOT NULL,
  event_key TEXT NOT NULL,
  server_time INTEGER NOT NULL,
  PRIMARY KEY (session_id, peer_id, event_key)
);
CREATE TABLE recovery_run (
  id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
  session_id TEXT NOT NULL,
  peer_id TEXT NOT NULL,
  transport TEXT NOT NULL,
  started_at INTEGER NOT NULL,
  finished_at INTEGER NOT NULL,
  received INTEGER NOT NULL,
  merged INTEGER NOT NULL,
  duplicates INTEGER NOT NULL,
  quarantined INTEGER NOT NULL,
  inside_overlap INTEGER NOT NULL,
  divergent INTEGER NOT NULL,
  result TEXT NOT NULL
);
CREATE TABLE quarantine (
  id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
  session_id TEXT NOT NULL,
  peer_id TEXT NOT NULL,
  reason TEXT NOT NULL,
  body TEXT NOT NULL,
  at INTEGER NOT NULL
);
CREATE TABLE setting (
  name TEXT NOT NULL PRIMARY KEY,
  value TEXT NOT NULL
);
CREATE TABLE recent_user (
  handle TEXT NOT NULL PRIMARY KEY,
  last_used INTEGER NOT NULL
);
