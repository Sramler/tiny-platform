import { requestAuthorizationRecheck } from './authorizationRevalidation'

/** One stream per App identity/scope. Event contents never grant permissions. */
export function startAuthorizationEvents(projectionsReady: () => boolean = () => true): () => void {
  if (typeof EventSource === 'undefined') return () => {}
  const stream = new EventSource('/self/authorization/events')
  // During bootstrap its own authoritative reads own route registration and redirect.
  const recheck = () => { if (projectionsReady()) requestAuthorizationRecheck(true) }
  stream.addEventListener('recheck', recheck)
  // EventSource reconnects itself. Existing polling remains active during disconnects.
  return () => { stream.removeEventListener('recheck', recheck); stream.close() }
}
