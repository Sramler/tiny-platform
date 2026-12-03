import { fileURLToPath, URL } from 'node:url'
import { execFileSync } from 'node:child_process'

import { defineConfig } from 'vitest/config'
import { loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'
import vueDevTools from 'vite-plugin-vue-devtools'
import { visualizer } from 'rollup-plugin-visualizer'
import Components from 'unplugin-vue-components/vite'
import { AntDesignVueResolver } from 'unplugin-vue-components/resolvers'
import { DEV_BACKEND_PROXY_PATHS, resolveDevBackendProxyBypass } from './src/config/devBackendProxy.js'
import { workspaceSourceCache } from './src/config/workspaceSourceCache.ts'
import { feelAnalyzerSourcemap } from './src/config/feelAnalyzerSourcemap.ts'

const schedulingCoverageOnly = process.env.VITEST_SCHEDULING_COVERAGE === '1'
const analyzeBundle = process.env.VITE_BUNDLE_ANALYZE === '1'
const devBackendTarget = process.env.VITE_DEV_BACKEND_TARGET || 'http://localhost:9000'

const virtualTinyUiBuiltinsId = 'virtual:tiny-ui-builtins'
const resolvedVirtualTinyUiBuiltinsId = `\0${virtualTinyUiBuiltinsId}`

const coreTinyUiModules = [
  ['numberingUiModule', '@tiny-platform/numbering-ui/module'],
  ['schedulingUiModule', '@tiny-platform/scheduling-ui/module'],
  ['workflowUiModule', '@tiny-platform/workflow-ui/module'],
  ['identityUiModule', '@tiny-platform/identity-ui/module'],
  ['tenantUiModule', '@tiny-platform/tenant-ui/module'],
  ['accessControlUiModule', '@tiny-platform/access-control-ui/module'],
  ['runtimeUiModule', '@tiny-platform/runtime-ui/module'],
] as const

const optionalTinyUiModules = [
  ['dict', 'dictUiModule', '@tiny-platform/dict-ui/module'],
  ['audit', 'auditUiModule', '@tiny-platform/audit-ui/module'],
  ['export', 'exportUiModule', '@tiny-platform/export-ui/module'],
  ['idempotent', 'idempotentUiModule', '@tiny-platform/idempotent-ui/module'],
] as const

const workspaceTinyUiPackages = [
  ...coreTinyUiModules.map(([, packageName]) => packageName.replace(/\/module$/, '')),
  ...optionalTinyUiModules.map(([, , packageName]) => packageName.replace(/\/module$/, '')),
  '@tiny-platform/ui-contracts',
  '@tiny-platform/ui-infrastructure',
  '@tiny-platform/ui-kit',
] as const

function tinyUiBuiltinManifest(configuredModuleIds?: string) {
  const selectedIds = configuredModuleIds
    ? new Set(configuredModuleIds.split(',').map((id) => id.trim()).filter(Boolean))
    : null
  const modules = [
    ...coreTinyUiModules.map(([exportName, packageName]) => ({ exportName, packageName })),
    ...optionalTinyUiModules
      .filter(([id]) => !selectedIds || selectedIds.has(id))
      .map(([, exportName, packageName]) => ({ exportName, packageName })),
  ]

  return {
    name: 'tiny-ui-builtin-manifest',
    resolveId(id: string) {
      return id === virtualTinyUiBuiltinsId ? resolvedVirtualTinyUiBuiltinsId : undefined
    },
    load(id: string) {
      if (id !== resolvedVirtualTinyUiBuiltinsId) return undefined
      const imports = modules
        .map(({ exportName, packageName }) => `import { ${exportName} } from '${packageName}'`)
        .join('\n')
      return `${imports}\nexport const builtinTinyUiModules = [${modules.map(({ exportName }) => exportName).join(', ')}]`
    },
  }
}

const benignResizeObserverErrorGuard = {
  name: 'tiny-benign-resize-observer-error-guard',
  apply: 'serve' as const,
  enforce: 'pre' as const,
  transformIndexHtml: {
    order: 'pre' as const,
    handler() {
      return [
        {
          tag: 'script',
          injectTo: 'head-prepend' as const,
          children: `window.addEventListener('error',function(event){if(event.message==='ResizeObserver loop completed with undelivered notifications.'||event.message==='ResizeObserver loop limit exceeded'){event.preventDefault();event.stopImmediatePropagation()}},true);`,
        },
      ]
    },
  },
}

/**
 * 将 node_modules 按稳定边界拆块，降低入口 index chunk 体积；顺序需避免误匹配（如 ant-design-vue 含 vue 字样）。
 * 见 docs/TINY_PLATFORM_BUILD_TECH_DEBT_LEDGER.md §1（主包策略）。
 */
function manualChunks(id: string): string | undefined {
  // Workspace UI modules are first-party lazy boundaries, not vendor code.
  if (id.includes('node_modules/@tiny-platform/')) return undefined
  if (!id.includes('node_modules')) return undefined
  if (id.includes('ant-design-vue')) return 'vendor-antd'
  if (id.includes('@ant-design/icons-vue')) return 'vendor-antd-icons'
  if (id.includes('axios')) return 'vendor-axios'
  if (
    id.includes('bpmn-js') ||
    id.includes('diagram-js') ||
    id.includes('camunda-bpmn') ||
    id.includes('bpmn-io') ||
    id.includes('properties-panel')
  ) {
    return 'vendor-bpmn'
  }
  if (id.includes('vue-router')) return 'vendor-vue-router'
  if (id.includes('pinia')) return 'vendor-pinia'
  if (id.includes('@vue/') || /node_modules[/\\]vue[/\\]/.test(id)) return 'vendor-vue'
  return 'vendor-other'
}

// https://vite.dev/config/
export default defineConfig(({ mode, command }) => {
  // Numbering exports compiled JS in production. Rebuild before resolving the
  // host graph, including direct `vite build` and alternate build modes.
  // A failed module build must stop delivery instead of reusing an old dist.
  if (command === 'build') {
    execFileSync(process.platform === 'win32' ? 'npm.cmd' : 'npm', ['run', 'build'], {
      cwd: fileURLToPath(new URL('../tiny-numbering/tiny-numbering-ui/', import.meta.url)),
      stdio: 'inherit',
      timeout: 180_000,
    })
  }
  const env = loadEnv(mode, process.cwd(), 'VITE_')
  return {
  plugins: [
    feelAnalyzerSourcemap(),
    workspaceSourceCache(),
    {
      name: 'watch-local-workspace-source',
      apply: 'serve',
      configureServer(server: import('vite').ViteDevServer) {
        // preserveSymlinks keeps peer resolution correct, but node_modules paths
        // are excluded from watching. Watch the actual workspace source instead.
        const sources = [
          './packages/',
          '../tiny-scheduling/tiny-scheduling-ui/src/',
          '../tiny-workflow/tiny-workflow-ui/src/',
          '../tiny-numbering/tiny-numbering-ui/src/',
          '../tiny-ui-contracts/src/',
        ].map((relative) => fileURLToPath(new URL(relative, import.meta.url)))
        const onChange = (file: string) => {
          if (!sources.some((source) => file.startsWith(source))) return
          server.moduleGraph.invalidateAll()
          server.ws.send({ type: 'full-reload' })
        }
        server.watcher.add(sources)
        server.watcher.on('change', onChange)
        server.watcher.on('add', onChange)
        server.watcher.on('unlink', onChange)
        server.httpServer?.once('close', () => {
          server.watcher.off('change', onChange)
          server.watcher.off('add', onChange)
          server.watcher.off('unlink', onChange)
        })
      },
    },
    tinyUiBuiltinManifest(env.VITE_TINY_UI_MODULES || process.env.VITE_TINY_UI_MODULES),
    benignResizeObserverErrorGuard,
    vue(),
    /**
     * 策略 B（唯一主策略）：模板中 a-* / AntD 组件按需解析，**禁止** `app.use(整包 Antd)`。
     * `importStyle: false`：全局已引入 `ant-design-vue/dist/reset.css`。
     * `resolveIcons: true`：模板内 `<XxxOutlined />` 从 `@ant-design/icons-vue` 按名解析。
     */
    Components({
      dts: 'src/components.d.ts',
      // npm workspaces are resolved through node_modules/@tiny-platform symlinks.
      // Scan first-party Vue SFCs while continuing to exclude third-party node_modules.
      exclude: [/[\\/]node_modules[\\/](?!@tiny-platform[\\/])/, /[\\/]\.git[\\/]/],
      resolvers: [
        AntDesignVueResolver({
          importStyle: false,
          resolveIcons: true,
        }),
      ],
    }),
    vueDevTools(),
    analyzeBundle &&
      visualizer({
        filename: 'dist/bundle-stats.html',
        gzipSize: true,
        open: false,
        template: 'treemap',
      }),
  ].filter(Boolean),
  server: {
    proxy: Object.fromEntries(
      DEV_BACKEND_PROXY_PATHS.map((path) => [
        path,
        {
          target: devBackendTarget,
          changeOrigin: true,
          bypass(req) {
            // 仅已知 SPA 深链的 GET/HEAD 文档导航回退 index；API、写请求和下载仍代理后端。
            return resolveDevBackendProxyBypass(req.url, req.method, req.headers)
          },
        },
      ]),
    ),
  },
  build: {
    /** 管理端主入口 chunk 目标随拆包策略变化；消除默认 500kB 噪声，不等于已完成业务分包（见 docs 构建卫生台账）。 */
    chunkSizeWarningLimit: 3072,
    rollupOptions: {
      input: {
        index: fileURLToPath(new URL('./index.html', import.meta.url)),
      },
      output: {
        manualChunks,
      },
    },
  },
  resolve: {
    // 本地 file: UI 包保留 node_modules 入口路径，使其 peerDependencies 从宿主解析。
    preserveSymlinks: true,
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  optimizeDeps: {
    /**
     * Vite 8 的 dev optimizer 会在冷启动后继续发现依赖并重写 node_modules/.vite/deps。
     * bpmn-js / diagram-js 依赖树较深且会生成多个共享 chunk，HMR 重优化时容易让浏览器请求到已被替换的旧 chunk。
     * 这里让 BPMN 建模相关包保持源码 ESM 加载，避免 dev 环境出现 “deps/*.js does not exist” 的预构建缓存错位。
     */
    exclude: [
      // 一方 workspace UI 模块必须保留给 Vite 源码转换；预打包会把模块中的
      // import.meta.glob 留在 .vite/deps，导致其相对 deps 目录解析为空页面表。
      ...workspaceTinyUiPackages,
      '@bpmn-io/properties-panel',
      'bpmn-js',
      'bpmn-js/lib/Modeler',
      'bpmn-js/lib/Viewer',
      'bpmn-js-i18n',
      'bpmn-js-i18n/translations/zn.js',
      'bpmn-js-properties-panel',
      'camunda-bpmn-moddle',
      'camunda-bpmn-moddle/resources/camunda.json',
      'diagram-js',
      'diagram-js-minimap',
    ],
    /**
     * Ant Design Vue 的按需组件会在启动后补充发现入口；提前 include 可减少二次优化和整页 reload。
     */
    include: [
      // 调度模块保持源码加载，但其 CommonJS Ajv 依赖必须预构建为 ESM。
      'ajv',
      'ant-design-vue/es',
      'ant-design-vue/es/date-picker/dayjs',
      'ant-design-vue/es/time-picker/dayjs',
      'classnames',
      'dayjs',
      // vuedraggable 4.1.0 的 package.json.module 仍指向 UMD；必须由 dev optimizer
      // 转成 ESM，模块页直接加载原文件时不存在 default export。
      'vuedraggable',
      'sortablejs',
    ],
  },
  test: {
    environment: 'jsdom',
    globals: true,
    setupFiles: ['./src/test/setup-vitest.ts'],
    css: false,
    include: ['src/**/*.test.ts', 'packages/**/*.test.ts'],
    /** Vitest 4 + Vue SFC cold transforms can exceed the 5s default when several heavy AntDV pages run together. */
    testTimeout: 10_000,
    restoreMocks: true,
    clearMocks: true,
    server: {
      deps: {
        inline: [
          '@tiny-platform/workflow-ui',
          'bpmn-js',
          'diagram-js',
          'bpmn-js-properties-panel',
          '@bpmn-io/properties-panel',
        ],
      },
    },
    ...(schedulingCoverageOnly
      ? {
          coverage: {
            include: ['../tiny-scheduling/tiny-scheduling-ui/src/**/*.{ts,vue}'],
            exclude: ['**/*.test.ts'],
          },
        }
      : {}),
  },
  }
})
