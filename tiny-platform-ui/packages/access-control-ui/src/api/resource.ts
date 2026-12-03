// 资源接口类型定义
export interface ResourceItem {
  id?: number
  /**
   * 资源记录所属租户ID，不是当前活动租户上下文。
   */
  recordTenantId?: number
  name: string
  title?: string
  url?: string
  uri?: string
  method?: string
  icon?: string
  showIcon?: boolean
  sort?: number
  component?: string
  redirect?: string
  hidden?: boolean
  keepAlive?: boolean
  /**
   * 派生字段（由 requiredPermissionId 对应权限主数据回填），不作为写链主入口。
   */
  permission?: string
  requiredPermissionId?: number
  type: number
  typeName?: string
  carrierKind?: 'menu' | 'ui_action' | 'api_endpoint'
  parentId?: number | null
  children?: ResourceItem[]
  createdAt?: string
  updatedAt?: string
  /**
   * 是否为叶子节点（用于树形表格控制展开按钮，true 表示无子节点，不显示展开按钮）
   */
  leaf?: boolean
  /**
   * 是否启用（资源状态）
   */
  enabled?: boolean
}

