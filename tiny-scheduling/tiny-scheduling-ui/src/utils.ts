export function throttle<T extends (...args: any[]) => any>(fn: T, wait = 300): T {
  let last = 0
  return function (this: unknown, ...args: Parameters<T>) {
    const now = Date.now()
    if (now - last < wait) return
    last = now
    return fn.apply(this, args)
  } as T
}

export function extractErrorFromAxios(error: unknown, fallback = '操作失败'): string {
  const candidate = error as { response?: { data?: { detail?: string; message?: string } }; message?: string }
  return candidate?.response?.data?.detail || candidate?.response?.data?.message || candidate?.message || fallback
}
