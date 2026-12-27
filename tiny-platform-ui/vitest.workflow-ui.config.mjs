// Formal Vitest entry for the workflow-ui workspace package tests.
//
// Why a separate config: the host app's vite.config.ts limits `test.include` to
// `src/**` + `packages/**`, and the workspace package has no local node_modules.
// Historically these tests needed a throwaway config + a temporary node_modules
// symlink (see docs/..._INVARIANTS_DRAFT.md §14.7); the symlink breaks vue-types
// CJS resolution in the host tests, so we resolve dependencies through aliases
// into the host app's node_modules instead. Keeping this config isolated means
// `npm run test:unit` (host) keeps exactly its original behaviour.
//
// Run with: npm run test:unit:workflow-ui
import { fileURLToPath } from 'node:url'
import { defineConfig } from 'vitest/config'

const ROOT = fileURLToPath(new URL('.', import.meta.url)) // tiny-platform-ui/
const REPO = fileURLToPath(new URL('..', import.meta.url)) // repository root
const UI_SRC = fileURLToPath(new URL('../tiny-workflow/tiny-workflow-ui/src', import.meta.url))
const HOST_MODULES = fileURLToPath(new URL('./node_modules/', import.meta.url))

// Resolve these from the host app's node_modules. Order matters for prefix
// matching; keep the more specific package names first.
const PACKAGES = [
  '@bpmn-io/properties-panel',
  'bpmn-js-properties-panel',
  'bpmn-js-i18n',
  'bpmn-js',
  'camunda-bpmn-moddle',
  'diagram-js-minimap',
  'diagram-js',
  'min-dash',
  'min-dom',
  'classnames',
]

export default defineConfig({
  root: ROOT,
  resolve: {
    preserveSymlinks: true,
    alias: [
      { find: '@tiny-platform/workflow-ui', replacement: UI_SRC },
      ...PACKAGES.map((name) => ({ find: name, replacement: HOST_MODULES + name })),
    ],
  },
  server: { fs: { allow: [REPO] } },
  test: {
    environment: 'jsdom',
    globals: true,
    include: [UI_SRC + '/**/*.test.ts'],
    css: false,
    server: {
      deps: {
        inline: [
          /@tiny-platform\/workflow-ui/,
          /bpmn-js/,
          /diagram-js/,
          /camunda-bpmn-moddle/,
          /@bpmn-io\/properties-panel/,
        ],
      },
    },
  },
})
