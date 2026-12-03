import request from '@tiny-platform/ui-infrastructure/utils/request'
import { resourceId } from './resourceId'

export interface PermissionOptionItem {
  id: number
  permissionCode: string
  permissionName: string
}

export function getPermissionOptions(keyword?: string, limit = 50): Promise<PermissionOptionItem[]> {
  return request.get<PermissionOptionItem[]>('/sys/permissions/options', {
    params: { keyword, limit },
  }).then(rows => rows.map(row => ({ ...row, id: resourceId(row.id) })))
}

export interface PermissionListItem {
  id: number
  permissionCode: string
  permissionName: string
  moduleCode?: string
  enabled: boolean
  updatedAt?: string
}

export function getPermissionList(params?: {
  keyword?: string
  moduleCode?: string
  enabled?: boolean
}) {
  return request.get<PermissionListItem[]>('/sys/permissions', { params }).then(rows => rows.map(row => ({ ...row, id: resourceId(row.id) })))
}

