import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  build: {
    lib: {
      entry: {
        index: 'src/index.ts',
        page: 'src/pages/NumberingRuleManagement.vue',
        host: 'src/host.ts',
        module: 'src/module.ts',
      },
      formats: ['es'],
    },
    cssCodeSplit: false,
    rollupOptions: {
      external: ['@tiny-platform/ui-contracts', 'ant-design-vue', 'vue', 'vue-router'],
      output: {
        entryFileNames: '[name].js',
        assetFileNames: asset => asset.name?.endsWith('.css') ? 'numbering-ui.css' : 'assets/[name][extname]',
      },
    },
  },
})
