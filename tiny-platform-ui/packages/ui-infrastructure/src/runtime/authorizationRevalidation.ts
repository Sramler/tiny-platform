export const AUTHORIZATION_RECHECK_EVENT = 'tiny-platform:authorization-recheck'
const POLL_INTERVAL_MS = 15_000
const SESSION_RECHECK_TIMEOUT_MS = 20_000

/** A hint only: the server remains the authority and no business command is replayed. */
export function requestAuthorizationRecheck(projections = false): void {
  window.dispatchEvent(new CustomEvent(AUTHORIZATION_RECHECK_EVENT, { detail: { projections } }))
}

/** Revalidate visible authenticated sessions; never replay a business request or trust a broadcast as authority. */
export function startAuthorizationRevalidation(options: {
  snapshot: () => string | null
  refresh: (signal: AbortSignal) => Promise<unknown>
  changed: () => void | Promise<void>
  unavailable: (reason: 'timeout' | 'connection') => void
}): () => void {
  let stopped = false
  let pending = false
  let projectionHint = false
  let queued = false
  let controller: AbortController | undefined
  const check = async () => {
    const before = options.snapshot()
    if (stopped || document.hidden || !navigator.onLine || before === null) return
    if (pending) return
    const reloadProjections = projectionHint
    projectionHint = false
    pending = true
    controller = new AbortController()
    const request = controller
    const canceled = new Promise<void>(resolve => {
      request.signal.addEventListener('abort', () => resolve(), { once: true })
    })
    const timeout = setTimeout(() => {
      request.abort()
      // A late read of the previous account or scope cannot invalidate the current one.
      if (!stopped && options.snapshot() === before) options.unavailable('timeout')
    }, SESSION_RECHECK_TIMEOUT_MS)
    let verified = false
    try {
      await Promise.race([options.refresh(request.signal), canceled])
      clearTimeout(timeout)
      if (stopped || request.signal.aborted) return
      verified = true
      if (reloadProjections || before !== options.snapshot()) await options.changed()
    } catch {
      if (!stopped && !request.signal.aborted && (verified || options.snapshot() === before)) options.unavailable('connection')
    } finally {
      clearTimeout(timeout)
      controller = undefined
      pending = false
      if (queued && !stopped) { queued = false; void check() }
    }
  }
  const wake = () => { void check() }
  const hint = (event: Event) => {
    projectionHint ||= (event as CustomEvent<{ projections?: boolean }>).detail?.projections === true
    // A server change may postdate the in-flight read. A timer tick does not.
    if (pending) { queued = true; return }
    wake()
  }
  const interval = setInterval(wake, POLL_INTERVAL_MS)
  window.addEventListener('focus', wake)
  window.addEventListener('online', wake)
  window.addEventListener(AUTHORIZATION_RECHECK_EVENT, hint)
  document.addEventListener('visibilitychange', wake)
  return () => {
    stopped = true; controller?.abort(); clearInterval(interval)
    window.removeEventListener('focus', wake)
    window.removeEventListener('online', wake)
    window.removeEventListener(AUTHORIZATION_RECHECK_EVENT, hint)
    document.removeEventListener('visibilitychange', wake)
  }
}
