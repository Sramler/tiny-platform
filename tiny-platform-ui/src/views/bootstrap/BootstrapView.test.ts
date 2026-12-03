import { mount, flushPromises } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'
import { nextTick, ref } from 'vue'
import { beginBootRun, markBootError, markBootRedirecting, setBootStage } from '@/bootstrap/bootState'

const mocks = vi.hoisted(() => ({ run: vi.fn(), cancel: vi.fn(), replace: vi.fn(), logout: vi.fn() }))
vi.mock('vue-router', () => ({ useRoute: () => ({ query: { redirect: '/dashboard' } }), useRouter: () => ({ replace: mocks.replace }) }))
vi.mock('@/bootstrap/appBootstrap', () => ({ runAppBootstrap: mocks.run, cancelAppBootstrap: mocks.cancel }))
const user = ref<{ activeScopeType: string } | null>(null)
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ logout: mocks.logout, useAuth: () => ({ user }) }))
vi.mock('@/layouts/TenantInvitationDialog.vue', () => ({
  default: { props: ['open'], template: '<div v-if="open">邀请编号</div>' },
}))
import BootstrapView from './BootstrapView.vue'

beforeEach(() => {
  vi.clearAllMocks()
  mocks.run.mockResolvedValue({ status: 'permission_error' })
  mocks.logout.mockResolvedValue(undefined)
  beginBootRun('/dashboard')
  markBootError({ code: 'menu_forbidden', message: '当前账号无法读取菜单', detail: '请联系管理员核对授权' })
})

it('announces the security check once and stops animating on handoff to the security page', async () => {
  let finish!: () => void
  mocks.run.mockImplementationOnce(() => new Promise<void>(resolve => { finish = resolve }))
  setBootStage('checking_security', '正在检查安全设置')
  const page = mount(BootstrapView)
  await nextTick()
  expect(page.get('[role="status"]').text()).toBe('正在检查安全设置')
  expect(page.find('.bootstrap-orbit').exists()).toBe(true)
  expect(page.text()).not.toContain('启动批次')
  markBootRedirecting('请完成两步验证')
  await nextTick()
  expect(page.get('h1').text()).toBe('请完成两步验证')
  expect(page.find('.bootstrap-orbit').exists()).toBe(false)
  finish()
  await flushPromises()
  page.unmount()
})
it('offers invitation acceptance to an authenticated tenant user with an empty menu', async () => {
  markBootError({ code: 'empty_menu', message: '当前账号没有可用菜单' })
  user.value = { activeScopeType: 'TENANT' }
  const page = mount(BootstrapView)
  await page.findAll('button').find(button => button.text() === '接受租户邀请')!.trigger('click')
  expect(page.text()).toContain('邀请编号')
  user.value = { activeScopeType: 'PLATFORM' }
  await flushPromises()
  expect(page.text()).not.toContain('接受租户邀请')
  page.unmount()
  user.value = null
})
it('offers a real authorization recheck and logs out before switching accounts', async () => {
  const page = mount(BootstrapView); await flushPromises()
  const buttons = page.findAll('button')
  expect(buttons[0]!.text()).toBe('重新检查授权'); expect(buttons[1]!.text()).toBe('切换账号')
  await buttons[0]!.trigger('click'); await flushPromises(); expect(mocks.run).toHaveBeenCalledTimes(2)
  await buttons[1]!.trigger('click'); await flushPromises(); expect(mocks.logout).toHaveBeenCalledTimes(1)
  expect(mocks.replace).not.toHaveBeenCalled(); page.unmount()
})
it('does not claim account switching succeeded when logout fails', async () => {
  mocks.logout.mockRejectedValue(new Error('network'))
  const page = mount(BootstrapView); await flushPromises()
  await page.findAll('button')[1]!.trigger('click'); await flushPromises()
  expect(page.get('[role="alert"]').text()).toContain('退出当前账号失败')
  expect(mocks.replace).not.toHaveBeenCalled(); page.unmount()
})
it('retains ordinary startup failure retry and login behavior', async () => {
  markBootError({ code: 'menu_error', message: '菜单读取失败' })
  const page = mount(BootstrapView); await flushPromises()
  expect(page.findAll('button')[0]!.text()).toBe('重新尝试')
  await page.findAll('button')[1]!.trigger('click'); await flushPromises()
  expect(mocks.replace).toHaveBeenCalledWith({ path: '/login', query: { redirect: '/dashboard' } })
  expect(mocks.logout).not.toHaveBeenCalled(); page.unmount()
})
it('treats an empty menu as a signed-in account without business access', async () => {
  markBootError({ code: 'empty_menu', message: '当前账号没有可用菜单' })
  const page = mount(BootstrapView); await flushPromises()
  expect(page.get('h1').text()).toBe('当前没有可用的业务入口')
  expect(page.text()).not.toContain('empty_menu')
  const [recheck, switchAccount] = page.findAll('button')
  expect(recheck!.text()).toBe('重新检查授权')
  await switchAccount!.trigger('click'); await flushPromises()
  expect(mocks.logout).toHaveBeenCalledTimes(1)
  expect(mocks.replace).not.toHaveBeenCalled()
  page.unmount()
})
