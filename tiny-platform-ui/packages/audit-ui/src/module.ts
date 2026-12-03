import { rootRoutes, layoutRoutes } from './routes'
import { createLocalTinyUiModule } from '@tiny-platform/ui-contracts/localModule'

export const auditUiModule = createLocalTinyUiModule('audit', import.meta.glob('./pages/**/*.vue'), {
  featureFlags: ['audit'],
  requires: [{ id: 'platform-runtime', apiMajor: 1 }],
})

Object.assign(auditUiModule, { rootRoutes, routes: layoutRoutes })
