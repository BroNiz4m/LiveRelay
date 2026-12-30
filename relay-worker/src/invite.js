// The page behind an invite link: https://<relay>/i#LRI1…
// The code stands after the #, which a browser never sends, so neither this worker nor its logs ever see it. The page
// itself is the same for everybody. All it does is hand the code to the app on the phone.
const APP = 'https://github.com/BroNiz4m/LiveRelay/releases/latest';

const style = `
:root{color-scheme:light}*{box-sizing:border-box}
body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;padding:20px;background:#f3f7ff;color:#0a1738;font:16px/1.5 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
main{width:100%;max-width:400px;background:#fff;border:1px solid #d6e3fc;border-radius:22px;padding:26px 22px}
h1{font-size:22px;line-height:1.3;margin:0 0 6px}p{margin:0 0 14px;color:#4b5d7b}
a.b,button{display:block;width:100%;padding:14px;border-radius:14px;border:0;font-family:inherit;font-size:16px;font-weight:600;line-height:1.3;text-align:center;text-decoration:none;cursor:pointer;margin:0 0 10px}
.go{background:#1056ee;color:#fff}.soft{background:#e6efff;color:#064bda}
ol{margin:0 0 14px;padding-left:20px;color:#4b5d7b}li{margin:4px 0}.s{font-size:14px;margin:6px 0 0}[hidden]{display:none!important}`;

const script = `
const $=i=>document.getElementById(i),code=location.hash.slice(1),show=(...l)=>l.forEach(i=>$(i).hidden=false),say=(i,t)=>{$(i).textContent=t};
let end=0;
if(/^LRI1[A-Za-z0-9_-]{60,700}$/.test(code))try{
  const b=Uint8Array.from(atob(code.slice(4).replace(/-/g,'+').replace(/_/g,'/')),c=>c.charCodeAt(0));
  end=new DataView(b.buffer).getInt32(48)*60000;
}catch{}
const android=/Android/i.test(navigator.userAgent),missing=new URLSearchParams(location.search).has('app');
if(!end){say('t','This link is not complete');say('p','Ask for it once more and open all of it.')}
else if(Date.now()>=end){say('t','This invitation has expired');say('p','Ask for a new link.')}
else{
  say('t','Pair this phone');
  if(!android){say('p','Open this link on the Android phone that goes LIVE.');show('copy')}
  else{
    say('p','Open LiveRelay and press Pair.');
    $('open').href='intent://invite/'+code+'#Intent;scheme=liverelay;package=app.liverelay;S.browser_fallback_url='+encodeURIComponent(location.origin+'/i?app#'+code)+';end';
    if(missing){say('t','LiveRelay is not on this phone yet');show('steps');$('p').hidden=true;$('open').before($('get'));$('get').className='b go';$('open').className='b soft';show('open','get')}
    else{show('open','copy','get');say('h','Nothing happens? Copy the link and paste it in LiveRelay under Settings, Pairing.');show('h')}
  }
  say('u','Works once, until '+new Date(end).toLocaleString([],{weekday:'short',hour:'2-digit',minute:'2-digit'})+'.');show('u');
}
$('copy').onclick=async()=>{const link=location.origin+'/i#'+code;try{await navigator.clipboard.writeText(link)}catch{const a=document.createElement('textarea');a.value=link;document.body.append(a);a.select();document.execCommand('copy');a.remove()}say('copy','Copied')};`;

const page = nonce => `<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="robots" content="noindex"><title>LiveRelay pairing</title><style nonce="${nonce}">${style}</style></head><body><main>
<h1 id="t">LiveRelay pairing</h1><p id="p">This page needs JavaScript. You can also copy the link and paste it in LiveRelay under Settings, Pairing.</p>
<ol id="steps" hidden><li>Get the newest LiveRelay and install it. An older one has to be updated.</li><li>Come back here, or open the link again, and press Open LiveRelay.</li></ol>
<a id="open" class="b go" hidden>Open LiveRelay</a><button id="copy" class="soft" hidden>Copy the link</button><a id="get" class="b soft" href="${APP}" hidden>Get LiveRelay</a>
<p id="h" class="s" hidden></p><p id="u" class="s" hidden></p></main><script nonce="${nonce}">${script}</script></body></html>`;

export function invite(request) {
  if (request.method !== 'GET' && request.method !== 'HEAD') return new Response('Not allowed', { status: 405, headers: { allow: 'GET, HEAD' } });
  const nonce = btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(16))));
  return new Response(request.method === 'HEAD' ? null : page(nonce), { headers: {
    'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store', 'referrer-policy': 'no-referrer', 'x-content-type-options': 'nosniff', 'x-robots-tag': 'noindex',
    'content-security-policy': `default-src 'none'; style-src 'nonce-${nonce}'; script-src 'nonce-${nonce}'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'`,
  } });
}
