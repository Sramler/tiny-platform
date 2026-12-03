export const USER_LIST = 'system:user:list'
export const MENU_LIST = 'system:menu:list'
export const TENANT_LIST = 'platform:tenant:list'
export const PLATFORM_ROLE_APPROVAL_LIST = 'platform:role:approval:list'
export const PLATFORM_ROLE_APPROVAL_SUBMIT = 'platform:role:approval:submit'
export const PLATFORM_ROLE_APPROVAL_APPROVE = 'platform:role:approval:approve'
export const PLATFORM_ROLE_APPROVAL_REJECT = 'platform:role:approval:reject'
export const PLATFORM_ROLE_APPROVAL_CANCEL = 'platform:role:approval:cancel'
/** Display/action identifiers only; server PBAC projections and final PEP own authorization. */

// ─── 用户管理 ───

// ─── 平台用户管理 ───

// ─── 平台角色赋权审批───

// ─── 角色管理 ───

// ─── 菜单管理 ───

// ─── 资源管理 ───

// ─── 租户管理 ───
export const TENANT_CREATE = 'system:tenant:create'
export const TENANT_FREEZE = 'platform:tenant:freeze'
export const TENANT_UNFREEZE = 'platform:tenant:unfreeze'
export const TENANT_DECOMMISSION = 'platform:tenant:decommission'
export const TENANT_DELETE = 'platform:tenant:delete'

// ─── 字典管理（租户级） ───

// ─── 字典管理（平台级） ───

// ─── 数据导出 ───

// ─── 幂等治理 ───
export const IDEMPOTENT_METRICS_READ = 'platform:idempotent:metrics:read'

// ─── 编号中心 ───
export const NUMBERING_RULE_READ = 'numbering:rule:read'
export const NUMBERING_RULE_CREATE = 'numbering:rule:create'
export const NUMBERING_RULE_UPDATE = 'numbering:rule:edit'
export const NUMBERING_RULE_PREVIEW = 'numbering:rule:preview'
export const NUMBERING_RULE_PUBLISH = 'numbering:rule:publish'
export const NUMBERING_RULE_DELETE = 'numbering:rule:delete'
export const NUMBERING_RULE_RETIRE = 'numbering:rule:retire'
export const NUMBERING_ALLOCATION_LIST = 'numbering:allocation:list'
export const NUMBERING_ALLOCATION_HISTORY_READ = 'numbering:allocation:history:read'
export const NUMBERING_ALLOCATION_EXPORT = 'numbering:allocation:export'
export const NUMBERING_SEQUENCE_READ = 'numbering:sequence:read'

// ─── 调度中心 ───

// ─── 工作流 ───
export const WORKFLOW_CONSOLE_VIEW = 'workflow:console:view'

// ─── RBAC3 约束控制面 ───
export const ROLE_POLICY_LIST = 'access:role:list'
export const PLATFORM_ROLE_CATALOG_READ = 'platform:role:catalog:read'
export const ROLE_CONSTRAINT_VIEW = 'access:role-constraint:read'
export const ROLE_CONSTRAINT_EDIT = 'access:role-constraint:update'
export const ROLE_CONSTRAINT_VIOLATION_VIEW = 'access:role-constraint:violations:read'

// ─── 数据范围管理 ───

// ─── 授权审计 ───

// ─── 认证审计 ───

// ─── 组织/部门管理 ───

// ═══════════════════════════════════════════════════════════════
// 按模块聚合的权限数组（供 Vue 组件中 hasAnyAuthority 使用）
// ═══════════════════════════════════════════════════════════════

export const USER_MANAGEMENT_READ_AUTHORITIES = [USER_LIST]


/** 至少持有一项即可进入平台赋权审批页（与菜单 OR 组一致） */
export const PLATFORM_ROLE_APPROVAL_PAGE_AUTHORITIES = [
  PLATFORM_ROLE_APPROVAL_LIST,
  PLATFORM_ROLE_APPROVAL_SUBMIT,
  PLATFORM_ROLE_APPROVAL_APPROVE,
  PLATFORM_ROLE_APPROVAL_REJECT,
  PLATFORM_ROLE_APPROVAL_CANCEL,
]


// 迁移兼容：少量控制面页面仍允许管理员角色码作为只读兜底（后续按治理计划收口）。

export const MENU_MANAGEMENT_READ_AUTHORITIES = [MENU_LIST]


export const TENANT_MANAGEMENT_READ_AUTHORITIES = [TENANT_LIST]




export const PLATFORM_TOKEN_INSPECT = 'platform:token:inspect'
