// node test/invite.mjs [address]: checks the page behind an invite link against a running "wrangler dev --port 8799".
import assert from 'node:assert/strict';
import vm from 'node:vm';
const base = process.argv[2] ?? 'http://127.0.0.1:8799';
const r = await fetch(`${base}/i`), html = await r.text(); assert.equal(r.status, 200);
const csp = r.headers.get('content-security-policy'), nonce = csp.match(/script-src 'nonce-([^']+)'/)[1];
assert.match(csp, /default-src 'none'/); assert.ok(!/unsafe|https?:|\*/.test(csp), csp); assert.equal(r.headers.get('referrer-policy'), 'no-referrer'); assert.equal(r.headers.get('cache-control'), 'no-store');
assert.equal(html.match(/<script/g).length, 1); assert.ok(html.includes(`<script nonce="${nonce}">`)); assert.ok(!html.includes('src=')); assert.notEqual((await fetch(`${base}/i`)).headers.get('content-security-policy'), csp, 'a new nonce every time');
assert.equal((await fetch(`${base}/i`, { method: 'POST', body: 'x' })).status, 405); for (const p of ['/', '/i/', '/ix', '/v1/i']) assert.equal((await fetch(base + p)).status, 404, p);

// The script of the page, with a pretend browser.
const js = html.match(/<script[^>]*>([\s\S]*)<\/script>/)[1];
function open(hash, ua = 'Mozilla/5.0 (Linux; Android 14)', search = '') { const el = {}; const at = i => el[i] ??= { hidden: true, textContent: '', before() {} };
  vm.runInNewContext(js, { document: { getElementById: at }, location: { hash: '#' + hash, origin: base, search }, navigator: { userAgent: ua }, atob, DataView, Uint8Array, URLSearchParams, Date, encodeURIComponent }); return el; }
const code = minutes => { const relay = Buffer.from('https://relay.example.dev'), t = Buffer.alloc(5); t.writeInt32BE(minutes); t[4] = relay.length; return 'LRI1' + Buffer.concat([Buffer.alloc(48, 7), t, relay, Buffer.alloc(4)]).toString('base64url'); };
const soon = Math.floor(Date.now() / 60000) + 600; const good = code(soon), p = open(good);
assert.equal(p.t.textContent, 'Pair this phone'); assert.equal(p.open.hidden, false); assert.ok(p.open.href.startsWith(`intent://invite/${good}#Intent;scheme=liverelay;package=app.liverelay;`)); assert.ok(p.open.href.includes(encodeURIComponent(`${base}/i?app#${good}`))); assert.equal(p.steps?.hidden ?? true, true); assert.equal(open(good, undefined, '?app').steps.hidden, false);
assert.equal(open(good, 'Mozilla/5.0 (Windows NT 10.0)').open?.hidden ?? true, true); assert.match(open(good, 'iPhone').p.textContent, /Android phone/);
assert.match(open(code(soon - 6000)).t.textContent, /expired/); for (const bad of ['', 'LRI1', 'x', good + ';end', '"><script>', 'LRI1' + 'a'.repeat(900)]) assert.match(open(bad).t.textContent, /not complete/, bad);
console.log('invite page: all checks passed');
