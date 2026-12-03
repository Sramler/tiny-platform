import { rootRoutes, layoutRoutes } from './routes'
import { createLocalTinyUiModule } from '@tiny-platform/ui-contracts/localModule'

export const identityUiModule = createLocalTinyUiModule(
  'identity',
  import.meta.glob('./pages/**/*.vue'),
)

Object.assign(identityUiModule, { rootRoutes, routes: layoutRoutes })
