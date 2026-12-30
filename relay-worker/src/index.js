// LiveRelay relay, three things on one free account:
// 1. It joins the two sockets of one mailbox and passes frames between them. It stores nothing, logs nothing, and
//    cannot read the frames (AES-256-GCM, keys never leave the two apps).
// 2. It receives the donations Sociabuzz reports for the streamer and hands them to the streamer's apps (donations.js).
// 3. It shows the page behind an invite link, without ever learning the code in it (invite.js).
// For your own paired devices only: the TikTok connector's licence does not allow offering a relay to others.
import { DurableObject } from 'cloudflare:workers';
import { sha } from './donations.js';
import { invite } from './invite.js';
export { Donations } from './donations.js';

const MAX_FRAME = 1024 * 1024;

export class Mailbox extends DurableObject {
  fetch() {
    const [client, server] = Object.values(new WebSocketPair());
    const present = this.ctx.getWebSockets().filter(w => w.readyState === 1);
    // A phone that changed networks comes back while its old socket still looks alive: start the pair over.
    if (present.length >= 2) { for (const w of present) w.close(4000, 'replaced'); present.length = 0; }
    this.ctx.acceptWebSocket(server);
    if (present.length === 1) for (const w of [present[0], server]) w.send('ready');
    return new Response(null, { status: 101, webSocket: client });
  }
  others(ws) { return this.ctx.getWebSockets().filter(w => w !== ws && w.readyState === 1); }
  webSocketMessage(ws, data) {
    if (typeof data === 'string') return;
    if (data.byteLength > MAX_FRAME) return ws.close(1009, 'too large');
    for (const w of this.others(ws)) w.send(data);
  }
  webSocketClose(ws) {
    for (const w of this.others(ws)) w.close(1000, 'peer left');
    try { ws.close(1000, 'bye'); } catch { /* it is closed already */ }
  }
  webSocketError(ws) { this.webSocketClose(ws); }
}

export default {
  async fetch(request, env) {
    const path = new URL(request.url).pathname;
    if (path === '/i') return invite(request);
    const donations = path.match(/^\/v1\/sociabuzz\/([0-9a-f]{64})$/)?.[1];
    if (donations) {
      if (Number(request.headers.get('content-length')) > 65_536) return new Response('Too large', { status: 413 });
      // The key is the only thing whose SHA-256 is the address: whoever has it owns this address.
      const key = request.headers.get('authorization')?.match(/^LiveRelay ([0-9a-f]{64})$/)?.[1];
      const mine = !!key && await sha(key) === donations;
      if (!mine && (key || request.method === 'PUT' || request.method === 'DELETE' || request.headers.get('Upgrade'))) return new Response('Not yours', { status: 403 });
      const r = new Request(request); r.headers.delete('x-liverelay-owner'); if (mine) r.headers.set('x-liverelay-owner', 'yes');
      return env.DONATIONS.get(env.DONATIONS.idFromName(donations)).fetch(r);
    }
    const box = path.match(/^\/v1\/([0-9a-f]{64})$/)?.[1];
    if (!box) return new Response('Not found', { status: 404 });
    if (request.headers.get('Upgrade') !== 'websocket') return new Response('WebSocket expected', { status: 426 });
    return env.MAILBOX.get(env.MAILBOX.idFromName(box)).fetch(request);
  },
};
