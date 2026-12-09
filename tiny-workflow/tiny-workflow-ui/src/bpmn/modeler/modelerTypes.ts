export interface TinyBpmnSelectionContext {
  elementId?: string
  elementType?: string
  businessObjectId?: string
  businessObjectName?: string
  rawElement?: unknown
}

export interface TinyBpmnImportOptions {
  fitViewport?: boolean
  markClean?: boolean
}

export interface TinyBpmnSaveOptions {
  format?: boolean
}

export interface TinyBpmnModelerHandle {
  importXml(xml: string, options?: TinyBpmnImportOptions): Promise<void>
  saveXml(options?: TinyBpmnSaveOptions): Promise<string>
  saveSvg(): Promise<string>
  destroy(): void
  fitViewport(): void
  markClean(): void
  isDirty(): boolean
  getRawModeler(): unknown
}

/** 属性面板「候选组」下拉的一项，value 必须是 platform-role:<角色ID>。 */
export interface ApprovalRoleOption {
  label: string
  value: string
}

/** 属性面板「搜索人员」结果的一项，value 必须是平台用户的纯数字 ID。 */
export interface ApprovalUserOption {
  label: string
  value: string
}

export interface CreateTinyBpmnModelerOptions {
  container: HTMLElement
  propertiesPanel?: HTMLElement
  enableMinimap?: boolean
  onDirtyChange?: (dirty: boolean) => void
  onSelectionChange?: (context: TinyBpmnSelectionContext) => void
  /**
   * 异步拉取当前范围下已启用角色，供「候选组」下拉使用。
   * 不传或失败时下拉只有「不指定」，「处理用户」仍可用。
   */
  loadApprovalRoles?: () => Promise<ApprovalRoleOption[]>
  /**
   * 按关键词远程搜索当前范围下的平台用户，供「处理用户」旁的搜索 entry 使用。
   * GET /platform/users/reference-options 要求非空 keyword、最多返回 20 条，
   * 所以是搜索选择器而非全量下拉。不传或失败时搜索框给出降级提示，
   * 「处理用户」仍可直接填数字 ID。
   */
  searchApprovalUsers?: (keyword: string) => Promise<ApprovalUserOption[]>
}

export type BpmnModelerService = {
  on?: (eventName: string, callback: (event?: unknown) => void) => void
  off?: (eventName: string, callback: (event?: unknown) => void) => void
  zoom?: (value: string | number) => void
}

export type BpmnModelerLike = {
  importXML: (xml: string) => Promise<unknown>
  saveXML: (options?: TinyBpmnSaveOptions) => Promise<{ xml?: string }>
  saveSVG: () => Promise<{ svg?: string }>
  destroy: () => void
  get?: (serviceName: string) => BpmnModelerService | undefined
}
