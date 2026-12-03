import type { ConfigProviderProps } from 'ant-design-vue'

const primary = {
  colorPrimary: 'var(--color-link)',
  colorPrimaryHover: 'var(--color-link-hover)',
  colorPrimaryActive: 'var(--color-link-active)',
}

export const appTheme: ConfigProviderProps['theme'] = {
  token: {
    colorLink: 'var(--color-link)',
    colorLinkHover: 'var(--color-link-hover)',
    colorLinkActive: 'var(--color-link-active)',
    colorTextPlaceholder: '#707070',
  },
  components: {
    Button: {
      ...primary,
      colorError: 'var(--color-danger-text)',
      colorErrorHover: '#820014',
      colorErrorActive: '#5c0011',
    },
    Tabs: primary,
    Empty: {
      // Ant renders compact empty-state messages with this component token.
      colorTextDisabled: 'var(--color-text-secondary)',
    },
    Tag: {
      colorSuccess: 'var(--color-success-text)',
      colorInfo: 'var(--color-link-hover)',
      colorWarning: 'var(--color-warning-text)',
      colorError: 'var(--color-danger-text)',
      // Named tags use palette shade 7 for text, independently of semantic tags.
      'green-7': 'var(--color-success-text)',
      'orange-7': '#ad4e00',
      'gold-7': 'var(--color-warning-text)',
      'yellow-7': '#876800',
      'lime-7': '#3f6600',
      'cyan-7': '#006d75',
      'volcano-7': '#ad2102',
    },
  },
}
