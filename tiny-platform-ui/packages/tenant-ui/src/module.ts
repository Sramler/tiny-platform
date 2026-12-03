import { rootRoutes, layoutRoutes } from './routes'
import { createLocalTinyUiModule } from '@tiny-platform/ui-contracts/localModule'

export const tenantUiModule = createLocalTinyUiModule(
  'tenant',
  import.meta.glob('./pages/**/*.vue'),
)

Object.assign(tenantUiModule, { rootRoutes, routes: layoutRoutes })
