import { createServer } from 'node:http'
import { readFile } from 'node:fs/promises'
import { resolve, extname, sep } from 'node:path'

const root = resolve('output/startup-production')
const nginx = await readFile('../deploy/bff/nginx.conf.template', 'utf8')
const csp = nginx.match(/add_header Content-Security-Policy "([^"]+)"/)?.[1]
if (!csp) throw new Error('Deployment CSP not found')
const mime = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.json': 'application/json', '.svg': 'image/svg+xml', '.ico': 'image/x-icon', '.woff2': 'font/woff2' }
// Isolated static artifact harness: never proxy to a database-backed application.
const server = createServer(async (req, res) => {
  res.setHeader('Content-Security-Policy', csp)
  res.setHeader('X-Content-Type-Options', 'nosniff')
  res.setHeader('Cache-Control', 'no-store')
  try {
    const pathname = decodeURIComponent(new URL(req.url, 'http://localhost').pathname)
    if (req.method !== 'GET' && req.method !== 'HEAD') { res.writeHead(405).end(); return }
    if (!extname(pathname) && pathname !== '/' && pathname !== '/login') {
      res.writeHead(503, { 'Content-Type': 'application/json' }).end('{"message":"Static startup test: backend unavailable"}')
      return
    }
    const file = resolve(root, '.' + (pathname === '/' || pathname === '/login' ? '/index.html' : pathname))
    if (!file.startsWith(root + sep)) { res.writeHead(403).end(); return }
    const body = await readFile(file)
    res.writeHead(200, { 'Content-Type': mime[extname(file)] || 'application/octet-stream' })
    res.end(req.method === 'HEAD' ? undefined : body)
  } catch { res.writeHead(404).end() }
})
server.listen(4187, '127.0.0.1')
for (const signal of ['SIGTERM', 'SIGINT']) process.on(signal, () => server.close(() => process.exit(0)))
