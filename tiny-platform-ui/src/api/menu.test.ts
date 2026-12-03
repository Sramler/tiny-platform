import { beforeEach, describe, expect, it, vi } from 'vitest'

const requestMocks = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
  put: vi.fn(),
  delete: vi.fn(),
}))
const authMocks = vi.hoisted(() => ({ fetchWithAuth: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => authMocks }))

vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({
  default: {
    get: requestMocks.get,
    post: requestMocks.post,
    put: requestMocks.put,
    delete: requestMocks.delete,
  },
}))

describe('menu API', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })
  it.each([403, 401, 500])('preserves a structured menu HTTP status %s', async (status) => {
    authMocks.fetchWithAuth.mockResolvedValue(new Response('', { status }))
    const { fetchMenuTreeSnapshot, MenuTreeHttpError } = await import('@tiny-platform/access-control-ui/api/menu')
    await expect(fetchMenuTreeSnapshot()).rejects.toMatchObject({ name: 'MenuTreeHttpError', status })
    await expect(fetchMenuTreeSnapshot()).rejects.toBeInstanceOf(MenuTreeHttpError)
  })

  it.each(['headers', 'body'])('reports the menu deadline while waiting for response %s', async (phase) => {
    const { fetchMenuTreeSnapshot } = await import('@tiny-platform/access-control-ui/api/menu')
    const controller = new AbortController()
    const timeout = vi.spyOn(AbortSignal, 'timeout').mockReturnValue(controller.signal)
    try {
      let waiting!: () => void
      const started = new Promise<void>(resolve => { waiting = resolve })
      authMocks.fetchWithAuth.mockImplementationOnce((_url, { signal }: RequestInit) => {
        const pending = () => new Promise<never>((_, reject) => {
          signal!.addEventListener('abort', () => reject(new DOMException('Aborted', 'AbortError')), { once: true })
          waiting()
        })
        if (phase === 'headers') return pending()
        const response = new Response(null, { status: 200 })
        vi.spyOn(response, 'json').mockImplementation(pending)
        return response
      })
      const result = fetchMenuTreeSnapshot()
      await started
      expect(timeout).toHaveBeenCalledWith(30_000)
      controller.abort(new DOMException('Deadline reached', 'TimeoutError'))
      await expect(result).rejects.toMatchObject({ name: 'ServiceRequestError', code: 'timeout' })
    } finally {
      timeout.mockRestore()
    }
  })

  it('keeps interruptions unrelated to the menu deadline distinct from timeouts', async () => {
    const { fetchMenuTreeSnapshot } = await import('@tiny-platform/access-control-ui/api/menu')
    const canceled = new DOMException('Canceled externally', 'AbortError')
    authMocks.fetchWithAuth.mockRejectedValueOnce(canceled)
    await expect(fetchMenuTreeSnapshot()).rejects.toBe(canceled)
  })

  it('should request menu list with params', async () => {
    requestMocks.get.mockResolvedValue([{ id: 1, name: 'sys', title: '系统' }])
    const { menuList } = await import('@tiny-platform/access-control-ui/api/menu')

    const result = await menuList({ name: 'sys', enabled: true })

    expect(requestMocks.get).toHaveBeenCalledWith('/sys/menus', { params: { name: 'sys', enabled: true } })
    expect(result).toHaveLength(1)
    expect(result[0]?.name).toBe('sys')
  })

  it('should request menu tree', async () => {
    requestMocks.get.mockResolvedValue([{ id: 1, children: [] }])
    const { menuTree } = await import('@tiny-platform/access-control-ui/api/menu')

    const result = await menuTree()

    expect(requestMocks.get).toHaveBeenCalledWith('/sys/menus/tree')
    expect(result).toHaveLength(1)
  })

  it('should request full menu tree', async () => {
    requestMocks.get.mockResolvedValue([])
    const { menuTreeAll } = await import('@tiny-platform/access-control-ui/api/menu')

    await menuTreeAll()

    expect(requestMocks.get).toHaveBeenCalledWith('/sys/menus/tree/all')
  })

  it('normalizes authorized reference identifiers and preserves a redacted reference', async () => {
    const { menuTreeAll, getMenuDetail } = await import('@tiny-platform/access-control-ui/api/menu')
    requestMocks.get.mockResolvedValueOnce([{ id: '4', contentPage: {}, reusableContent: false }])
    expect(await menuTreeAll()).toMatchObject([{ id: 4, contentPage: {} }])
    requestMocks.get.mockResolvedValueOnce({ id: '8', contentPage: { id: '4', title: '菜单管理' },
      referencedBy: [{ id: '11', title: '资源页签' }] })
    expect(await getMenuDetail(8)).toMatchObject({ id: 8, contentPage: { id: 4 }, referencedBy: [{ id: 11 }] })
  })

  it('should request menus by parent id', async () => {
    requestMocks.get.mockResolvedValue([{ id: 2, parentId: 1 }])
    const { getMenusByParentId } = await import('@tiny-platform/access-control-ui/api/menu')

    const result = await getMenusByParentId(1)

    expect(requestMocks.get).toHaveBeenCalledWith('/sys/menus/parent/1')
    expect(result).toHaveLength(1)
  })

  it('should check menu name via /sys/menus/check-name', async () => {
    requestMocks.get.mockResolvedValue({ exists: true })
    const { checkMenuNameExists } = await import('@tiny-platform/access-control-ui/api/menu')

    const result = await checkMenuNameExists('menu', 7)

    expect(requestMocks.get).toHaveBeenCalledWith('/sys/menus/check-name', {
      params: { name: 'menu', excludeId: 7 },
    })
    expect(result).toEqual({ exists: true })
  })

  it('should check menu url via /sys/menus/check-url', async () => {
    requestMocks.get.mockResolvedValue({ exists: false })
    const { checkMenuUrlExists } = await import('@tiny-platform/access-control-ui/api/menu')

    const result = await checkMenuUrlExists('/menu', 7)

    expect(requestMocks.get).toHaveBeenCalledWith('/sys/menus/check-url', {
      params: { url: '/menu', excludeId: 7 },
    })
    expect(result).toEqual({ exists: false })
  })

  it('sends explicit menu commands without cached authorization responses', async () => {
    const { createMenu, updateMenu, deleteMenu, batchDeleteMenus, updateMenuSort, getMenuRequirements, replaceMenuRequirements } = await import('@tiny-platform/access-control-ui/api/menu')
    const definition = { name: 'menu', title: 'Menu', url: '/menu', icon: '', showIcon: true, sort: 0,
      component: '', redirect: '', hidden: false, keepAlive: false, type: 1, parentId: null, enabled: true }
    const command = { definition }
    await createMenu(command)
    await updateMenu(5, command)
    await deleteMenu(5)
    await batchDeleteMenus([5, 6])
    await updateMenuSort(5, 8)
    const localErrors = { resourceWriteErrorsLocally: true }
    expect(requestMocks.post).toHaveBeenCalledWith('/sys/menus', command, localErrors)
    expect(requestMocks.put).toHaveBeenCalledWith('/sys/menus/5', command, localErrors)
    expect(requestMocks.delete).toHaveBeenCalledWith('/sys/menus/5', localErrors)
    expect(requestMocks.post).toHaveBeenCalledWith('/sys/menus/batch/delete', { ids: [5, 6] })
    expect(requestMocks.put).toHaveBeenCalledWith('/sys/menus/5/sort', { sort: 8 }, localErrors)
    expect(() => batchDeleteMenus(['not-an-id'])).toThrow()
    requestMocks.get.mockResolvedValue({revision:'3',values:[]})
    await getMenuRequirements(5)
    await replaceMenuRequirements(5, { expectedRevision:'3', values: [] })
    expect(requestMocks.put).toHaveBeenCalledWith('/sys/menus/5/requirements', { expectedRevision:'3', values: [] }, localErrors)
  })
})
