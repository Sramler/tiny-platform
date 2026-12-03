export type UserListParams = {
  current?: number
  pageSize?: number
  username?: string
  displayName?: string
  sorterField?: string
  sorterOrder?: 'ascend' | 'descend'
}

const sortFields = new Set(['id', 'username', 'userCode', 'displayName'])

export function scopedUserSort(sorter?: { field?: unknown; order?: unknown } | { field?: unknown; order?: unknown }[]): Pick<UserListParams, 'sorterField' | 'sorterOrder'> {
  if (!sorter || Array.isArray(sorter) || typeof sorter.field !== 'string' || !sortFields.has(sorter.field)) return {}
  if (sorter.order !== 'ascend' && sorter.order !== 'descend') return {}
  return { sorterField: sorter.field, sorterOrder: sorter.order }
}

export function scopedUserListParams(params: UserListParams) {
  return {
    page: (params.current || 1) - 1,
    size: params.pageSize || 10,
    username: params.username,
    displayName: params.displayName,
    ...(params.sorterField && params.sorterOrder
      ? { sort: `${params.sorterField},${params.sorterOrder === 'ascend' ? 'asc' : 'desc'}` } : {}),
  }
}
