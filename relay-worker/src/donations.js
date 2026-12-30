// What Sociabuzz sends to the streamer's own webhook address waits here for the streamer's own apps.
//
// The apps hold a random key. The address given to Sociabuzz contains only its SHA-256, so whoever sees the address can
// send donations (with the token from Sociabuzz) but never read any. The donor's e-mail address is used for one thing,
// telling a test notification from a donation, and is never written down.
import { DurableObject } from 'cloudflare:workers';

const KEEP_MS = 30 * 86_400_000, KEEP = 2_000, MAX_BODY = 64 * 1024, PAGE = 100;
const TOKEN_FIELDS = ['sb_webhook_token', 'webhook_token', 'token'];

const text = (v, max) => (v === undefined || v === null || typeof v === 'object' ? '' : String(v)).trim().slice(0, max);
/** Sociabuzz does not publish the names of its fields, so the likely ones are tried in turn. */
const first = (o, names) => { for (const n of names) { const v = o[n]; const t = text(v && typeof v === 'object' ? v.name ?? v.username : v, 2_000); if (t) return t; } return ''; };
export const sha = async v => [...new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(v)))].map(b => b.toString(16).padStart(2, '0')).join('');

/** The body as an object, whether it came as JSON or as a form. */
export function read(raw) {
  let o; try { o = JSON.parse(raw); } catch { o = Object.fromEntries(new URLSearchParams(raw)); }
  if (!o || typeof o !== 'object' || Array.isArray(o)) return {};
  return o.data && typeof o.data === 'object' && !Array.isArray(o.data) && o.amount === undefined ? { ...o, ...o.data } : o;
}

const SKIP = /message|note|avatar|profile|e-?mail|callback|webhook|redirect|receipt|invoice/i;
const address = v => { try { const u = new URL(v); return u.protocol === 'https:' && !u.username && v.length <= 1_000 ? u : null; } catch { return null; } };
/**
 * Voice messages and videos. Sociabuzz does not say which field they come in, so an address counts by its ending, by
 * where it leads, or by the name of its field. Never one that somebody wrote into the message.
 */
export function media(o) {
  const found = new Map(); let seen = 0;
  const look = (v, name, depth) => {
    if (depth > 4 || ++seen > 300 || SKIP.test(name)) return;
    if (v && typeof v === 'object') { for (const [k, x] of Object.entries(v)) look(x, Array.isArray(v) ? name : name + '.' + k, depth + 1); return; }
    if (typeof v !== 'string') return;
    const s = v.trim(), u = address(/youtube|\byt/i.test(name) && /^[\w-]{11}$/.test(s) ? 'https://www.youtube.com/watch?v=' + s : s); if (!u) return;
    const kind = /\.(mp4|webm|mov|m4v)$/i.test(u.pathname) || /(^|\.)(youtube\.com|youtu\.be|tiktok\.com|instagram\.com)$/i.test(u.hostname) ? 'video' : /\.(mp3|wav|ogg|oga|opus|m4a|aac|weba)$/i.test(u.pathname) ? 'voice'
      : /\.(png|jpe?g|gif|webp|svg)$/i.test(u.pathname) ? '' : /voice|audio|sound|record|vn\b/i.test(name) ? 'voice' : /video|media/i.test(name) ? 'video' : '';
    if (kind && found.size < 4) found.set(u.href, { kind, url: u.href });
  };
  look(o, '', 0); return [...found.values()];
}
/** Names only, also of what is inside: "media.url". */
const names = (o, at = '', depth = 0) => Object.entries(o).flatMap(([k, v]) => [at + k, ...(v && typeof v === 'object' && !Array.isArray(v) && depth < 2 ? names(v, at + k + '.', depth + 1) : [])]);

/** Only what the apps show. Everything else, the e-mail address above all, ends here. */
export function donation(o) {
  const email = first(o, ['email_supporter', 'supporter_email', 'email']), message = first(o, ['message', 'supporter_message', 'note']).slice(0, 500);
  return {
    id: first(o, ['id', 'transaction_id', 'invoice_id']).slice(0, 100), name: first(o, ['supporter', 'supporter_name', 'name', 'donator_name']).slice(0, 80), message,
    amount: first(o, ['amount', 'total', 'nominal', 'amount_raw']).slice(0, 40), currency: first(o, ['currency', 'currency_code']).slice(0, 8),
    settled: first(o, ['amount_settled']).slice(0, 40), settledCurrency: first(o, ['currency_settled']).slice(0, 8), created: first(o, ['created_at', 'created', 'date']).slice(0, 40), media: media(o),
    test: /@example\.(com|org|net)$/i.test(email) || /^(ini )?hanya test notifikasi/i.test(message) || /^this is (only |just )?a test notification/i.test(message),
  };
}

export class Donations extends DurableObject {
  sql = this.ctx.storage.sql;
  known() { return this.sql.exec("SELECT 1 FROM sqlite_master WHERE name = 'donation'").toArray().length > 0; }
  open() {
    this.sql.exec('CREATE TABLE IF NOT EXISTS donation(seq INTEGER PRIMARY KEY AUTOINCREMENT, print TEXT NOT NULL UNIQUE, at INTEGER NOT NULL, body TEXT NOT NULL)');
    this.sql.exec('CREATE TABLE IF NOT EXISTS setting(name TEXT PRIMARY KEY, value TEXT NOT NULL)');
    if (!this.get('box')) this.set('box', crypto.randomUUID());
  }
  get(name) { return this.sql.exec('SELECT value FROM setting WHERE name = ?', name).toArray()[0]?.value; }
  set(name, value) { this.sql.exec('INSERT INTO setting(name, value) VALUES(?, ?) ON CONFLICT(name) DO UPDATE SET value = excluded.value', name, value); }
  tell(m) { const s = JSON.stringify(m); for (const w of this.ctx.getWebSockets()) try { w.send(s); } catch { /* it is closing */ } }
  /** So the app can say why nothing arrives. Names of fields only, never what was in them. */
  note(result, fields = []) { const last = { at: Date.now(), result, fields: fields.slice(0, 30).map(f => String(f).slice(0, 40)) }; this.set('last', JSON.stringify(last)); this.tell({ t: 'last', last }); }

  async fetch(request) {
    const mine = request.headers.get('x-liverelay-owner') === 'yes';
    if (mine && request.method === 'DELETE') { for (const w of this.ctx.getWebSockets()) w.close(4001, 'removed'); await this.ctx.storage.deleteAll(); return new Response(null, { status: 204 }); }
    if (mine && request.method === 'PUT') {
      const token = text(read(await request.text()).token, 300); if (!token) return new Response('A token is needed', { status: 400 });
      this.open(); this.set('token', await sha(token)); this.tell({ t: 'token' }); return new Response(null, { status: 204 });
    }
    if (mine && request.headers.get('Upgrade') === 'websocket') return this.listen(new URL(request.url));
    if (request.method === 'POST') return this.receive(request);
    return new Response('This address belongs into Sociabuzz, under Webhook.');
  }

  listen(url) {
    this.open(); const [client, server] = Object.values(new WebSocketPair()); this.ctx.acceptWebSocket(server);
    const box = this.get('box'); const after = url.searchParams.get('box') === box ? Number(url.searchParams.get('after')) || 0 : 0;
    server.send(JSON.stringify({ t: 'hello', now: Date.now(), box, token: !!this.get('token'), last: JSON.parse(this.get('last') ?? 'null') }));
    const all = this.sql.exec('SELECT * FROM donation WHERE seq > ? ORDER BY seq', after).toArray();
    for (let i = 0; i < all.length; i += PAGE) server.send(JSON.stringify({ t: 'donations', now: Date.now(), list: all.slice(i, i + PAGE).map(line) }));
    return new Response(null, { status: 101, webSocket: client });
  }

  async receive(request) {
    if (!this.known()) return new Response('LiveRelay does not know this address yet', { status: 404 });
    const raw = await request.text(); if (raw.length > MAX_BODY) return new Response('Too large', { status: 413 });
    const o = read(raw), want = this.get('token');
    if (!want) { this.note('no-token'); return new Response('Enter the token in LiveRelay first', { status: 401 }); }
    // The name of the header is not published either: the token may be in any of them, or in the body.
    const given = [...request.headers.values(), ...TOKEN_FIELDS.map(f => o[f])].map(v => text(v, 301).replace(/^Bearer\s+/i, '')).filter(v => v && v.length <= 300);
    const hashes = await Promise.all([...new Set(given)].map(sha));
    if (!hashes.includes(want)) { this.note('token'); return new Response('The token in LiveRelay is a different one', { status: 401 }); }
    const d = donation(o), fields = names(o).filter(f => !TOKEN_FIELDS.includes(f)); if (!/\d/.test(d.amount)) { this.note('no-amount', fields); return new Response('No amount found'); }
    const now = Date.now();
    // Sent twice is counted once. Sociabuzz gives every test the same id, and a test may be repeated.
    const print = d.test ? 'test-' + crypto.randomUUID() : await sha(JSON.stringify([d.id, d.created, d.name, d.amount, d.currency, d.message, d.id || d.created ? 0 : Math.floor(now / 600_000)]));
    const row = this.sql.exec('INSERT INTO donation(print, at, body) VALUES(?, ?, ?) ON CONFLICT(print) DO NOTHING RETURNING *', print, now, JSON.stringify(d)).toArray()[0];
    if (row) {
      this.tell({ t: 'donations', now, list: [line(row)] });
      this.sql.exec('DELETE FROM donation WHERE seq <= ?', row.seq - KEEP);
      this.sql.exec('DELETE FROM donation WHERE seq < (SELECT seq FROM donation WHERE at >= ? ORDER BY seq LIMIT 1)', now - KEEP_MS);
    }
    this.note(row ? (d.test ? 'test' : 'ok') : 'twice', fields); return new Response('OK');
  }
  webSocketMessage() {}
  webSocketClose(ws, code) { try { ws.close(code === 1005 || code === 1006 ? 1000 : code); } catch { /* already closed */ } }
}
const line = r => ({ seq: r.seq, key: r.print, at: r.at, ...JSON.parse(r.body) });
