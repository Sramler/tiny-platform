import { existsSync, readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import type { Plugin } from 'vite'

/** Skip only the incomplete sourcemap shipped by feel-analyzer (observed in 0.5.0). */
export function feelAnalyzerSourcemap(): Plugin {
  return {
    name: 'feel-analyzer-sourcemap',
    enforce: 'pre',
    load(id) {
      const file = id.split('?')[0]!
      if (!file.replaceAll('\\', '/').endsWith('/node_modules/@bpmn-io/feel-analyzer/dist/index.js')) return
      const mapFile = `${file}.map`
      if (!existsSync(mapFile)) return
      const map = JSON.parse(readFileSync(mapFile, 'utf8')) as {
        sources: string[]
        sourcesContent?: (string | null)[]
        sourceRoot?: string
      }
      const missingSource = map.sources.some((source, index) =>
        map.sourcesContent?.[index] == null &&
        !existsSync(resolve(dirname(mapFile), map.sourceRoot || '', source)),
      )
      // Automatically preserve the upstream map once its sources are shipped or embedded.
      if (!missingSource) return
      return {
        code: readFileSync(file, 'utf8').replace(/^\/\/# sourceMappingURL=index\.js\.map\s*$/m, ''),
        map: null,
      }
    },
  }
}
