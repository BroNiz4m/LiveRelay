// Creates the key that signs update descriptions. Run once: node tools/make-update-key.mjs <folder outside this repository>
// Keep update-key.pem private and backed up: without it no installed copy will ever accept another update.
import { generateKeyPairSync } from 'node:crypto'
import { existsSync, mkdirSync, writeFileSync, realpathSync } from 'node:fs'
import { join, resolve, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'
const dir = process.argv[2]; if (!dir) throw 'Give a folder outside this repository'
mkdirSync(dir, { recursive: true }); const repo = realpathSync(resolve(dirname(fileURLToPath(import.meta.url)), '..')).toLowerCase()
if (realpathSync(dir).toLowerCase().startsWith(repo)) throw 'Choose a folder outside the repository, so that the key can never be committed'
const file = join(dir, 'update-key.pem'); if (existsSync(file)) throw file + ' already exists and was not touched'
const { publicKey, privateKey } = generateKeyPairSync('ec', { namedCurve: 'P-256' })
writeFileSync(file, privateKey.export({ type: 'pkcs8', format: 'pem' }), { mode: 0o600 })
console.log('Private key: ' + file + '\nPut this line into gradle.properties:\nliverelay.updateKey=' + publicKey.export({ type: 'spki', format: 'der' }).toString('base64'))
