import { readFileSync, readdirSync, statSync } from 'node:fs'
import { join, relative } from 'node:path'

const root = new URL('../', import.meta.url).pathname
const packagesRoot = join(root, 'packages')
const sourceExtensions = /\.(?:ts|vue)$/
const importPattern = /(?:from\s+|import\()['"]([^'"\n]+)['"]/g

function files(dir) {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name)
    return statSync(path).isDirectory() ? files(path) : [path]
  })
}

function packageName(specifier) {
  if (specifier.startsWith('@')) return specifier.split('/').slice(0, 2).join('/')
  return specifier.split('/')[0]
}

const errors = []
for (const directory of readdirSync(packagesRoot)) {
  const packageDir = join(packagesRoot, directory)
  if (!statSync(packageDir).isDirectory()) continue
  const manifest = JSON.parse(readFileSync(join(packageDir, 'package.json'), 'utf8'))
  const declared = new Set([
    ...Object.keys(manifest.dependencies ?? {}),
    ...Object.keys(manifest.peerDependencies ?? {}),
  ])
  for (const file of files(join(packageDir, 'src'))) {
    if (!sourceExtensions.test(file) || file.endsWith('.test.ts')) continue
    const source = readFileSync(file, 'utf8')
    for (const match of source.matchAll(importPattern)) {
      const specifier = match[1]
      if (!specifier || specifier.startsWith('.') || specifier.startsWith('node:')) continue
      const dependency = packageName(specifier)
      if (dependency === manifest.name || declared.has(dependency)) continue
      errors.push(`${relative(root, file)} imports undeclared dependency ${dependency}`)
    }
  }
}

if (errors.length) {
  console.error(errors.join('\n'))
  process.exit(1)
}
console.log('[ui-package-dependencies] PASS')
