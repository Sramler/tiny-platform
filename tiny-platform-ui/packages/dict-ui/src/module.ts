import { rootRoutes, layoutRoutes } from './routes'
import { createLocalTinyUiModule } from '@tiny-platform/ui-contracts/localModule'

export const dictUiModule = createLocalTinyUiModule('dict', import.meta.glob('./pages/**/*.vue'), {
  featureFlags: ['dict'],
})

Object.assign(dictUiModule, { rootRoutes, routes: layoutRoutes })
