import { rootRoutes, layoutRoutes } from './routes'
import { createLocalTinyUiModule } from '@tiny-platform/ui-contracts/localModule'

export const idempotentUiModule = createLocalTinyUiModule(
  'idempotent',
  import.meta.glob('./pages/**/*.vue'),
  { featureFlags: ['idempotent'], requires: [{ id: 'tenant', apiMajor: 1 }] },
)

Object.assign(idempotentUiModule, { rootRoutes, routes: layoutRoutes })
