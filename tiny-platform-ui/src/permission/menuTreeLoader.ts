import { fetchMenuTreeSnapshot, type MenuItem } from '@tiny-platform/access-control-ui/api/menu'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { watch } from 'vue'
import {
  readMenuTreeCacheEntry,
  readMenuTreeCacheIndex,
  resolveMenuTreeRuntimeContext,
  writeMenuTreeCache,
  type MenuTreeRuntimeContext,
} from './menuTreeCache'

export interface VerifiedMenuTreeResult {
  menus: MenuItem[]
  source: 'network' | 'verified_cache'
  etag?: string
}

export async function loadVerifiedMenuTree(): Promise<VerifiedMenuTreeResult> {
  const { user } = useAuth()
  const context = resolveMenuTreeRuntimeContext(user.value)
  const identity = () => {
    const current = user.value
    const verified = resolveMenuTreeRuntimeContext(current)
    return verified ? JSON.stringify([verified, runtimeAuthorities(current).sort()]) : current
  }
  const started = identity()
  let changed = false
  // Remember a logout or a real scope change even if the actor switches back before the response.
  const stop = watch(identity, () => { changed = true }, { flush: 'sync' })
  try {
    return await readMenuTree(context, () => {
      if (changed || identity() !== started) throw new Error('菜单请求期间身份或作用域已变化')
    })
  } finally {
    stop()
  }
}

async function readMenuTree(context: MenuTreeRuntimeContext | null, assertCurrentContext: () => void): Promise<VerifiedMenuTreeResult> {
  const index = context ? readMenuTreeCacheIndex(context) : null
  const snapshot = await fetchMenuTreeSnapshot({ ifNoneMatch: index?.etag })
  assertCurrentContext()

  if (snapshot.status === 'not_modified') {
    const cacheIndex = index
    const cachedMenus = cacheIndex ? readMenuTreeCacheEntry(cacheIndex) : null
    if (cachedMenus) {
      return {
        menus: cachedMenus,
        source: 'verified_cache',
        etag: snapshot.etag || cacheIndex?.etag,
      }
    }
    const refetch = await fetchMenuTreeSnapshot()
    assertCurrentContext()
    if (refetch.status === 'ok') {
      if (context) {
        writeMenuTreeCache(context, refetch)
      }
      return {
        menus: refetch.menus,
        source: 'network',
        etag: refetch.etag,
      }
    }
  }

  if (snapshot.status === 'ok') {
    if (context) {
      writeMenuTreeCache(context, snapshot)
    }
    return {
      menus: snapshot.menus,
      source: 'network',
      etag: snapshot.etag,
    }
  }

  throw new Error('菜单缓存校验失败')
}
