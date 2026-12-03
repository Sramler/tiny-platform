import type { TinyUiModule } from '@tiny-platform/ui-contracts'
import { createTinyUiCapability } from '@tiny-platform/ui-contracts'
import type { NumberingUiHost } from './host'
import { configureNumberingUi } from './host'
import { createNumberingRoute } from './routes'

export const numberingHostCapability = createTinyUiCapability<NumberingUiHost>('@tiny-platform/numbering-ui/host')

export const numberingUiModule: TinyUiModule = {
  id: 'numbering',
  apiVersion: '1.0.0',
  configure: (host) => configureNumberingUi(host.capabilities.require(numberingHostCapability)),
  routes: [createNumberingRoute()],
  pages: [
    {
      key: 'numbering/NumberingRuleManagement.vue',
      load: () => import('./pages/NumberingRuleManagement.vue'),
    },
  ],
}
