import assert from 'node:assert/strict'
import { createSSRApp } from 'vue'
import { renderToString } from '@vue/server-renderer'
import Page from './dist/page.js'
import { configureNumberingUi } from './dist/host.js'

// Exercise the published JS, not a dev-transformed SFC or stubbed AntD.
configureNumberingUi({
  request: {},
  usePresentation: () => () => true,
  getCurrentUser: () => ({ activeScopeType: 'PLATFORM' }),
  getAuthorities: () => ['numbering:rule:read', 'numbering:rule:create'],
})
const app = createSSRApp(Page)
const unresolved = []
app.config.warnHandler = message => {
  if (message.includes('Failed to resolve component')) unresolved.push(message)
}
const html = await renderToString(app)
assert.deepEqual(unresolved, [])
assert.match(html, /ant-card/)
assert.match(html, /ant-table/)
assert.match(html, /平台编号模板/)
assert.doesNotMatch(html, /<a-(?:card|table|drawer)\b/)
assert.doesNotMatch(html, /editor-section-title/)
console.log('Built numbering page: real AntD card/table rendered; closed editor stays hidden.')
