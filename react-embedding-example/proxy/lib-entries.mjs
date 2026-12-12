import { readdirSync, readFileSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const LIB = '@flamingo-stack/openframe-frontend-core'
const IMPORT = new RegExp(`['"](${LIB.replace('/', '\\/')}(?:/[\\w./-]+)?)['"]`, 'g')

/** Whether the lib's package.json maps this entry to a JavaScript module (a stylesheet entry is never pre-bundled). */
function isModuleEntry(entry, pkg) {
  const target = pkg.exports?.[`.${entry.slice(LIB.length)}`]
  const file = typeof target === 'string' ? target : (target?.import ?? target?.default)
  return typeof file === 'string' && /\.m?js$/.test(file)
}

/** Every JavaScript entry of the lib a source file under `srcDir` imports (`import`, `import type`, `import()`), sorted. */
export function libEntriesImported(srcDir) {
  const root = resolve(srcDir instanceof URL ? fileURLToPath(srcDir) : srcDir)
  const entries = new Set()
  const walk = (dir) => {
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
      const path = join(dir, entry.name)
      if (entry.isDirectory()) walk(path)
      else if (/\.(tsx?|jsx?|mjs)$/.test(entry.name)) {
        for (const match of readFileSync(path, 'utf8').matchAll(IMPORT)) entries.add(match[1])
      }
    }
  }
  walk(root)
  const pkg = JSON.parse(readFileSync(join(root, '..', 'node_modules', LIB, 'package.json'), 'utf8'))
  return [...entries].filter((entry) => isModuleEntry(entry, pkg)).sort()
}
