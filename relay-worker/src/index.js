// LiveRelay relay: joins the two sockets of one mailbox and passes frames between them.
// It stores nothing, logs nothing, and cannot read the frames (AES-256-GCM, keys never leave the two apps).
// For your own paired devices only: the TikTok connector's licence does not allow offering a relay to others.
import { DurableObject } from 'cloudflare:workers';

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
  webSocketClose(ws) { for (const w of this.others(ws)) w.close(1000, 'peer left'); }
  webSocketError(ws) { this.webSocketClose(ws); }
}

export default {
  fetch(request, env) {
    const box = new URL(request.url).pathname.match(/^\/v1\/([0-9a-f]{64})$/)?.[1];
    if (!box) return new Response('Not found', { status: 404 });
    if (request.headers.get('Upgrade') !== 'websocket') return new Response('WebSocket expected', { status: 426 });
    return env.MAILBOX.get(env.MAILBOX.idFromName(box)).fetch(request);
  },
};
