/** Keep a conflicting draft editable; a conflict never triggers a retry or reload. */
export function resourceWriteError(error: unknown, fallback = '保存失败，请重新读取后重试。'): string {
  const failure = error as { response?: { status?: number; data?: { detail?: unknown } }; status?: number; detail?: unknown }
  const status = failure?.response?.status ?? failure?.status
  if (status !== 409 && status !== 400 && status !== 422) return fallback
  const detail = failure?.response?.data?.detail ?? failure?.detail
  return typeof detail === 'string' && detail.length > 0 && detail.length <= 500
    ? `${detail}；当前草稿已保留，请修改后手动保存。`
    : status === 409 ? '资源标识、界面操作标识或路径发生冲突；当前草稿已保留，请核对后手动保存。' : fallback
}
