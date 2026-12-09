import { spawnSync } from 'node:child_process'
import { readdirSync } from 'node:fs'
import { fileURLToPath } from 'node:url'

const checks = new URL('./', import.meta.url)
const files = readdirSync(checks, { withFileTypes: true })
  .filter(entry => entry.isFile() && /^verify-.+\.mjs$/.test(entry.name))
  .map(entry => entry.name)
  .sort()

if (!files.length) throw new Error('No verify-*.mjs scripts found')

for (const file of files) {
  console.log(`\n=== ${file} ===`)
  const result = spawnSync(process.execPath, [fileURLToPath(new URL(file, checks))], { stdio: 'inherit' })
  if (result.error) throw result.error
  if (result.status !== 0) process.exitCode = 1
}
