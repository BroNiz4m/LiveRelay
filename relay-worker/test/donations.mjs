// node test/donations.mjs [address]: checks the receiver for Sociabuzz against a running "wrangler dev --port 8799".
import assert from 'node:assert/strict';
import { createHash, randomBytes } from 'node:crypto';
const base = process.argv[2] ?? 'http://127.0.0.1:8799';
const person = () => { const key = randomBytes(32).toString('hex'), id = createHash('sha256').update(key).digest('hex'); return { key, url: `${base}/v1/sociabuzz/${id}` }; };
const own = p => ({ authorization: `LiveRelay ${p.key}` });
const send = (p, body, token = 'tok-1', header = 'sb-webhook-token') => fetch(p.url, { method: 'POST', headers: { 'content-type': 'application/json', ...(token ? { [header]: token } : {}) }, body: typeof body === 'string' ? body : JSON.stringify(body) });
const gift = (n, more = {}) => ({ id: `T-${n}`, amount: 10 + n, currency: 'MYR', amount_settled: 9, currency_settled: 'MYR', supporter: `Donor ${n}`, email_supporter: `donor${n}@mail.test`, message: `hello ${n}`, created_at: `2026-12-31T10:00:0${n % 10}Z`, ...more });
// Node's own WebSocket cannot send a header, so the feed is read through a raw upgrade.
import http from 'node:http';
import https from 'node:https';
const listen = (p, query = '', headers = own(p)) => new Promise((done, fail) => {
  const got = []; const r = (base.startsWith('https') ? https : http).request(p.url + query, { headers: { ...headers, connection: 'Upgrade', upgrade: 'websocket', 'sec-websocket-version': '13', 'sec-websocket-key': randomBytes(16).toString('base64') } });
  r.on('response', x => done({ status: x.statusCode })); r.on('error', fail);
  r.on('upgrade', (_, socket, head) => { let b = head; const take = d => { b = Buffer.concat([b, d]); while (b.length >= 2) { let n = b[1] & 127, at = 2; if (n === 126) { if (b.length < 4) return; n = b.readUInt16BE(2); at = 4; } else if (n === 127) { if (b.length < 10) return; n = Number(b.readBigUInt64BE(2)); at = 10; } if (b.length < at + n) return; if ((b[0] & 15) === 1) got.push(JSON.parse(b.subarray(at, at + n).toString())); b = b.subarray(at + n); } }; socket.on('data', take); socket.on('error', () => {}); take(Buffer.alloc(0)); done({ status: 101, got, close: () => socket.destroy(), list: () => got.filter(m => m.t === 'donations').flatMap(m => m.list) }); });
  r.end(); });
const until = async (f, what) => { for (let i = 0; i < 200; i++) { if (f()) return; await new Promise(r => setTimeout(r, 20)); } assert.fail(what); };

const a = person(), b = person();
assert.equal((await fetch(a.url)).status, 200); assert.equal((await send(a, gift(1))).status, 404, 'an address nobody opened keeps nothing');
for (const [m, h] of [['PUT', {}], ['PUT', own(b)], ['DELETE', own(b)], ['DELETE', {}]]) assert.equal((await fetch(a.url, { method: m, headers: h, ...(m === 'PUT' ? { body: '{"token":"x"}' } : {}) })).status, 403);
assert.equal((await listen(a, '', {})).status, 403); assert.equal((await listen(a, '', { ...own(b), 'x-liverelay-owner': 'yes' })).status, 403); assert.equal((await listen(a, '', { 'x-liverelay-owner': 'yes' })).status, 403);
const phone = await listen(a); await until(() => phone.got.length, 'hello'); assert.equal(phone.got[0].token, false);
assert.equal((await send(a, gift(1))).status, 401); await until(() => phone.got.at(-1).last?.result === 'no-token', 'says that the token is missing');
assert.equal((await fetch(a.url, { method: 'PUT', headers: own(a), body: JSON.stringify({ token: ' tok-1 ' }) })).status, 204);
for (const t of ['wrong', '', 'tok-', 'x'.repeat(5000)]) assert.equal((await send(a, gift(1), t)).status, 401); await until(() => phone.got.at(-1).last?.result === 'token', 'says that the token is wrong');
assert.equal((await send(a, gift(1))).status, 200); await until(() => phone.list().length === 1, 'arrives at once');
assert.equal((await send(a, gift(1))).status, 200); assert.equal((await send(a, gift(2), 'tok-1', 'authorization')).status, 200); assert.equal((await send(a, { ...gift(3), token: 'tok-1' }, '')).status, 200); assert.equal((await send(a, gift(4), 'Bearer tok-1', 'x-any-name')).status, 200);
assert.equal((await fetch(a.url, { method: 'POST', headers: { 'sb-webhook-token': 'tok-1', 'content-type': 'application/x-www-form-urlencoded' }, body: 'id=F1&amount=5.50&currency=MYR&supporter=Form&message=hi' })).status, 200);
await until(() => phone.list().length === 5, 'four more'); assert.deepEqual(phone.list().map(d => d.amount), ['11', '12', '13', '14', '5.50']);
assert.ok(!JSON.stringify(phone.got).includes('@mail.test'), 'the e-mail address goes nowhere'); assert.ok(!JSON.stringify(phone.got).includes('tok-1'));
const test = { id: 'same', amount: 50000, currency: 'IDR', supporter: 'Jessica', email_supporter: 'jessica@example.com', message: 'Ini hanya test notifikasi', created_at: 'x' }; await send(a, test); await send(a, test); await until(() => phone.list().length === 7, 'a test may be repeated'); assert.deepEqual(phone.list().map(d => d.test), [false, false, false, false, false, true, true]);
for (const x of ['', 'null', '[]', '{', '"x"', '{"amount":{"a":1}}', '{"amount":"abc"}', '{"data":null}']) assert.equal((await send(a, x)).status, 200, x); await until(() => phone.got.at(-1).last?.result === 'no-amount', 'says that no amount was found'); assert.equal((await send(a, 'x'.repeat(70_000))).status, 413); assert.equal(phone.list().length, 7);
assert.equal((await send(a, { data: gift(5), event: 'donation' })).status, 200); assert.equal((await send(a, gift(6, { supporter: { name: 'Nested' } }))).status, 200); await until(() => phone.list().length === 9, 'nested'); assert.equal(phone.list().at(-1).name, 'Nested');
// A voice message or a video, wherever Sociabuzz puts its address. Never an address from the message, a picture or plain http.
const m = person(); const ears = await listen(m); await fetch(m.url, { method: 'PUT', headers: own(m), body: '{"token":"tok-1"}' }); const VN = 'https://cdn.example/a/1.mp3?x=1', YT = 'https://www.youtube.com/watch?v=dQw4w9WgXcQ';
const cases = [[{ voice_url: VN }, [['voice', VN]]], [{ media: { type: 'youtube', url: YT, start: 5 } }, [['video', YT]]], [{ media_share: { youtube_id: 'dQw4w9WgXcQ' } }, [['video', YT]]], [{ vn: 'https://cdn.example/blob/77' }, [['voice', 'https://cdn.example/blob/77']]], [{ attachments: [{ file: 'https://cdn.example/v.mp4' }, { file: VN }] }, [['video', 'https://cdn.example/v.mp4'], ['voice', VN]]],
  [{ message: YT }, []], [{ message_media: YT }, []], [{ media: 'http://cdn.example/v.mp4' }, []], [{ media: 'javascript:alert(1)' }, []], [{ avatar: 'https://cdn.example/x.mp4' }, []], [{ media_image: 'https://cdn.example/x.gif' }, []], [{ link: 'https://cdn.example/page' }, []], [{ media: 'https://a:b@cdn.example/v.mp4' }, []], [{ video: null, voice: 7 }, []]];
for (const [i, [more]] of cases.entries()) assert.equal((await send(m, gift(500 + i, { created_at: 'm' + i, ...more }))).status, 200);
await until(() => ears.list().length === cases.length, 'all with media'); cases.forEach(([more, want], i) => assert.deepEqual(ears.list()[i].media.map(x => [x.kind, x.url]), want, JSON.stringify(more)));
await send(m, gift(599, { media: { type: 'youtube', url: YT } })); await until(() => ears.got.at(-1).last?.fields?.includes('media.url'), 'names of the fields inside'); assert.ok(!JSON.stringify(ears.got.at(-1)).includes('youtube.com')); await fetch(m.url, { method: 'DELETE', headers: own(m) });
// The computer comes later and gets everything; the phone comes back and gets only what is new.
const pc = await listen(a); await until(() => pc.list().length === 9, 'all of them'); const { box } = phone.got[0], last = phone.list().at(-1).seq; phone.close(); await send(a, gift(7)); await until(() => pc.list().length === 10, 'pc');
const again = await listen(a, `?after=${last}&box=${box}`); await until(() => again.list().length === 1, 'only the new one'); assert.equal(again.list()[0].name, 'Donor 7'); const lost = await listen(a, `?after=99999&box=other`); await until(() => lost.list().length === 10, 'a new store starts from the beginning');
// Many at once: none lost, none twice.
const t0 = Date.now(); await Promise.all(Array.from({ length: 200 }, (_, i) => send(a, gift(1000 + (i >> 1), { created_at: `c${i >> 1}` })))); await until(() => pc.list().length === 110, 'a rush: ' + pc.list().length); console.log(`200 at once (every one twice): 100 kept, ${Date.now() - t0} ms`); assert.equal(new Set(pc.list().map(d => d.key)).size, 110);
assert.equal((await listen(b)).status, 101); await fetch(b.url, { method: 'DELETE', headers: own(b) }); assert.equal((await fetch(a.url, { method: 'DELETE', headers: own(a) })).status, 204); assert.equal((await send(a, gift(8))).status, 404);
console.log('Donations: all checks passed'); process.exit(0);
