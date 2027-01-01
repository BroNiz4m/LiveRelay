// Draws the app icon (the brush stroke R of ui/.../Icons.kt, silver and obsidian) as PNG at several sizes and packs an .ico. No dependencies.
const fs=require('fs'),z=require('zlib');const out=process.argv[2];
// The mark as a chain of short lines, in a square of 100 × 100.
const curve=(p,q)=>Array.from({length:25},(_,i)=>{const t=i/24,m=1-t;return [0,1].map(k=>m*m*m*p[k]+3*m*m*t*q[k]+3*m*t*t*q[k+2]+t*t*t*q[k+4])});
const stroke=(from,...cs)=>{let p=from,out=[];for(const c of cs){out.push(...curve(p,c));p=c.slice(4)}return out};
const MARK=[stroke([16,77],[26,77,31,68,33.5,56],[36,43,37,16.5,59,16.5],[70,16.5,76,22,76,31],[76,44,60,53,40,53.5]),stroke([41,54.5],[47,64,56,78,83,77])];
const away=(x,y)=>{let d=1e9;for(const l of MARK)for(let i=1;i<l.length;i++){const [ax,ay]=l[i-1],[bx,by]=l[i],vx=bx-ax,vy=by-ay,t=Math.max(0,Math.min(1,((x-ax)*vx+(y-ay)*vy)/(vx*vx+vy*vy||1)));d=Math.min(d,Math.hypot(x-ax-t*vx,y-ay-t*vy))}return d};
const mix=(p,q,t)=>p.map((v,i)=>v+(q[i]-v)*t);
function render(n,dark=false){
const [A,B,D,ink]=dark?[[89,94,102],[44,48,55],[16,18,23],[244,246,249]]:[[255,255,255],[230,234,239],[173,180,191],[28,31,37]];
const S=4,b=Buffer.alloc(n*n*4);const inR=(x,y,x0,y0,x1,y1,r)=>{if(x<x0||x>x1||y<y0||y>y1)return false;const cx=Math.min(Math.max(x,x0+r),x1-r),cy=Math.min(Math.max(y,y0+r),y1-r);return (x-cx)**2+(y-cy)**2<=r*r+1e-9};
// Small icons get a larger and thicker mark, or it would be a blur.
const k0=n<=24?.86:n<=48?.78:.7,w=n<=24?8.8:n<=48?8:7.5;
for(let y=0;y<n;y++)for(let x=0;x<n;x++){let a=[0,0,0,0];for(let i=0;i<S;i++)for(let j=0;j<S;j++){const u=(x+(i+.5)/S)/n*100,v=(y+(j+.5)/S)/n*100;let c=null;if(inR(u,v,2,2,98,98,22)){const t=Math.max(0,Math.min(1,(u+v-20)/160));c=t<.55?mix(A,B,t/.55):mix(B,D,(t-.55)/.45);
const edge=!inR(u,v,4,4,96,96,20);
if(edge)c=mix(c,t<.5?[255,255,255]:[128,135,146],.75);
else c=mix(c,[255,255,255],.16*Math.exp(-(((v-64+u*.42)/13)**2)));
if(away((u-50)/k0+49.5,(v-50)/k0+47)<=w)c=ink}
if(c){a[0]+=c[0];a[1]+=c[1];a[2]+=c[2];a[3]+=1}}const k=(y*n+x)*4;if(a[3]){b[k]=a[0]/a[3];b[k+1]=a[1]/a[3];b[k+2]=a[2]/a[3];b[k+3]=a[3]/(S*S)*255}}
const T=[...Array(256)].map((_,i)=>{let c=i;for(let k=0;k<8;k++)c=c&1?0xEDB88320^(c>>>1):c>>>1;return c>>>0});const crc=u=>{let c=~0;for(const x of u)c=T[(c^x)&255]^(c>>>8);return(~c)>>>0};const ch=(t,d)=>{const h=Buffer.alloc(8+d.length+4);h.writeUInt32BE(d.length);h.write(t,4);d.copy(h,8);h.writeUInt32BE(crc(h.subarray(4,8+d.length)),8+d.length);return h};
const I=Buffer.alloc(13);I.writeUInt32BE(n);I.writeUInt32BE(n,4);I[8]=8;I[9]=6;const raw=Buffer.alloc(n*(n*4+1));for(let y=0;y<n;y++)b.copy(raw,y*(n*4+1)+1,y*n*4,(y+1)*n*4);return Buffer.concat([Buffer.from([137,80,78,71,13,10,26,10]),ch('IHDR',I),ch('IDAT',z.deflateSync(raw,{level:9})),ch('IEND',Buffer.alloc(0))])}
const sizes=[16,24,32,48,64,128,256],p=sizes.map(s=>render(s));const h=Buffer.alloc(6+16*sizes.length);h.writeUInt16LE(1,2);h.writeUInt16LE(sizes.length,4);let o=h.length;sizes.forEach((s,i)=>{const e=6+16*i;h[e]=h[e+1]=s%256;h.writeUInt16LE(1,e+4);h.writeUInt16LE(32,e+6);h.writeUInt32LE(p[i].length,e+8);h.writeUInt32LE(o,e+12);o+=p[i].length});
fs.writeFileSync(out+'/icon.ico',Buffer.concat([h,...p]));fs.mkdirSync(out+'/src/main/resources',{recursive:true});fs.writeFileSync(out+'/src/main/resources/icon.png',render(128));
fs.writeFileSync(out+'/src/main/resources/icon-dark.png',render(128,true));
