import type { Plugin } from 'vite'

/** Linked first-party source changes independently of Vite's dependency hash. */
export function workspaceSourceCache(): Plugin {
  return {
    name: 'workspace-source-cache',
    apply: 'serve',
    configureServer(server) {
      server.middlewares.use((req, res, next) => {
        if (/^\/node_modules\/@tiny-platform\/[^/]+\/src\//.test(req.url || '')) {
          const setHeader = res.setHeader
          // Vite sets immutable for any ?v= URL, even excluded workspace packages.
          // Override only this response, leaving optimized third-party deps alone.
          res.setHeader = function (name, value) {
            return setHeader.call(this, name, name.toLowerCase() === 'cache-control' ? 'no-cache' : value)
          }
        }
        next()
      })
    },
  }
}
