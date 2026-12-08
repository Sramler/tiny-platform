import type { SessionPrincipal } from '@tiny-platform/ui-infrastructure/auth/auth'
import { onBeforeUnmount, onDeactivated, ref, watch, type Ref } from 'vue'
import { message } from 'ant-design-vue'
import { downloadExportFile } from './downloadExportFile'
import { exportAuto, type ExportPrincipal } from '@tiny-platform/export-ui/api/export'
import { extractErrorFromAxios, extractErrorMessage } from '@tiny-platform/ui-infrastructure/utils/problemParser'

async function exportFailureMessage(error: unknown): Promise<string> {
  const response = (error as { response?: { status?: number; data?: unknown } } | null)?.response
  const data = response?.data
  const fallback = response?.status === 429
    ? extractErrorMessage(data, '导出服务暂时繁忙，请稍后重试。')
    : extractErrorFromAxios(error, '导出失败')
  // Axios also returns error bodies as blobs when the expected response is a file.
  if (data instanceof Blob && data.type.split(';')[0] === 'application/problem+json' && data.size <= 65_536) {
    try {
      return extractErrorMessage(JSON.parse(await data.text()), fallback)
    } catch {
      return fallback
    }
  }
  return fallback
}

type ExportSessionPrincipal = ExportPrincipal & Pick<SessionPrincipal,
  'activeTenantId' | 'permissionsVersion' | 'authorities' | 'roles' | 'authenticationMethods'>

function authorizationSnapshot(principal: ExportSessionPrincipal | null | undefined) {
  if (!principal) return null
  return JSON.stringify([
    (principal.userId ?? principal.id)?.toString(),
    principal.activeTenantId?.toString(),
    principal.activeScopeType,
    principal.activeScopeId?.toString(),
    principal.permissionsVersion,
    principal.authorities && [...new Set(principal.authorities)].sort(),
    principal.roles && [...new Set(principal.roles)].sort(),
    principal.authenticationMethods && [...new Set(principal.authenticationMethods)].sort(),
  ])
}

/** Keep a pending export and its result bound to the page identity and visible action. */
export function useExportAction(
  user: Readonly<Ref<ExportSessionPrincipal | null | undefined>>,
  available: () => boolean,
  checking: () => boolean = () => false,
) {
  const submitting = ref(false)
  let controller: AbortController | undefined
  let disposed = false

  function cancel() {
    controller?.abort()
    controller = undefined
    submitting.value = false
  }
  const currentAuthorization = () => authorizationSnapshot(user.value)
  watch(currentAuthorization, cancel, { flush: 'sync' })
  watch(() => !available() && !checking(), denied => {
    if (denied) cancel()
  }, { flush: 'post' })
  onDeactivated(cancel)
  onBeforeUnmount(() => { disposed = true; cancel() })

  function waitForProjection(signal: AbortSignal): Promise<void> {
    return new Promise(resolve => {
      const finish = () => {
        stop()
        signal.removeEventListener('abort', finish)
        resolve()
      }
      const stop = watch(checking, pending => {
        if (!pending) finish()
      }, { flush: 'post' })
      signal.addEventListener('abort', finish, { once: true })
    })
  }

  async function submit(
    buildRequest: () => Record<string, unknown>,
    downloadName: string,
    onTask: (taskId: string, isCurrent: () => boolean) => void,
  ) {
    if (disposed || submitting.value || checking() || !available()) return
    const current = new AbortController()
    const principal = user.value
    const authorization = currentAuthorization()
    controller = current
    const isCurrent = () => controller === current && !current.signal.aborted
      && currentAuthorization() === authorization && (available() || checking())
    const canPresent = () => isCurrent() && available() && !checking()
    submitting.value = true
    try {
      const intent = { commandId: crypto.randomUUID(), request: buildRequest() }
      const result = await exportAuto(intent, principal, isCurrent, current.signal)
      // The UI projection can temporarily hide a button during same-context revalidation.
      if (isCurrent() && checking()) await waitForProjection(current.signal)
      if (!canPresent()) return
      if (result.mode === 'ASYNC') {
        onTask(result.task.taskId, canPresent)
        return
      }
      downloadExportFile(result.file, downloadName)
      message.success('文件已开始下载')
    } catch (error) {
      const detail = await exportFailureMessage(error)
      if (isCurrent() && checking()) await waitForProjection(current.signal)
      if (canPresent()) message.error(detail)
    } finally {
      if (controller === current) submitting.value = false
    }
  }
  return { submitting, submit }
}
