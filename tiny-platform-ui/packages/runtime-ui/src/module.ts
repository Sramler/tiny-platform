import { rootRoutes, layoutRoutes } from './routes'
import { createLocalTinyUiModule } from '@tiny-platform/ui-contracts/localModule'

export const runtimeUiModule = createLocalTinyUiModule(
  'platform-runtime',
  import.meta.glob('./pages/**/*.vue'),
  {
    requires: [{ id: 'scheduling', apiMajor: 1 }, { id: 'workflow', apiMajor: 1 }],
    pageAliases: {
      'runtime/PlatformProcessModule.vue': ['platform/runtime/PlatformProcessModule.vue'],
      'runtime/PlatformSchedulingModule.vue': ['platform/runtime/PlatformSchedulingModule.vue'],
    },
  },
)

Object.assign(runtimeUiModule, { rootRoutes, routes: layoutRoutes })
