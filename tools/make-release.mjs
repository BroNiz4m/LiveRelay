// Prepares a release folder. It uploads nothing.
// node tools/make-release.mjs --version 1.0.1 --base <download url> --key <update-key.pem> --out <folder> [--apk f] [--msi f] [--severity normal|critical] [--min-peer 1.0.0] [--notes "text"]
import { createHash, createPrivateKey, createPublicKey, sign, verify } from 'node:crypto'
import { copyFileSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
const a = {}; for (let i = 2; i < process.argv.length; i += 2) a[process.argv[i].replace(/^--/, '')] = process.argv[i + 1]
for (const k of ['version', 'base', 'key', 'out']) if (!a[k]) throw 'Missing --' + k
if (!/^\d+\.\d+\.\d+$/.test(a.version)) throw 'The version must look like 1.2.3'
if (!a.apk && !a.msi) throw 'Give --apk, --msi or both'
mkdirSync(a.out, { recursive: true }); const base = a.base.replace(/\/?$/, '/')
const asset = (file, ext) => { if (!file) return undefined; const b = readFileSync(file), name = `LiveRelay-${a.version}.${ext}`; copyFileSync(file, join(a.out, name)); return { url: base + name, sha256: createHash('sha256').update(b).digest('hex'), size: b.length } }
const body = Buffer.from(JSON.stringify({ version: a.version, android: asset(a.apk, 'apk'), desktop: asset(a.msi, 'msi'), severity: a.severity ?? 'normal', minCompatiblePeer: a['min-peer'] ?? '1.0.0', notes: a.notes ?? '', publishedAt: new Date().toISOString() }, null, 2))
const key = createPrivateKey(readFileSync(a.key)); const s = sign('sha256', body, key); if (!verify('sha256', body, createPublicKey(key), s)) throw 'The signature could not be checked'
writeFileSync(join(a.out, 'latest.json'), body); writeFileSync(join(a.out, 'latest.json.sig'), s.toString('base64'))
console.log(`Ready in ${a.out}: ${a.version}. Upload every file in this folder to one GitHub release, after you have approved it.`)
