import { createLocalTinyUiModule } from '@tiny-platform/ui-contracts/localModule'

export const exportUiModule = createLocalTinyUiModule('export', import.meta.glob('./pages/**/*.vue'), {
  featureFlags: ['export'],
})
