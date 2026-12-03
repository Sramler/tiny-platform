import { rootRoutes, layoutRoutes } from './routes'
import { createLocalTinyUiModule } from '@tiny-platform/ui-contracts/localModule'

export const accessControlUiModule = createLocalTinyUiModule(
  'access-control',
  import.meta.glob('./pages/**/*.vue'),
)

Object.assign(accessControlUiModule, { rootRoutes, routes: layoutRoutes })
