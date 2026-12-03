import { Modal } from 'ant-design-vue'
import { hasVerificationDraft, hasResourceDraft } from './operationVerificationDrafts'

// Application modal keeps focus and draft state inside the current page.
export function confirmVerificationDraftLeaveInApp(): Promise<boolean> {
  if (!hasVerificationDraft()) return Promise.resolve(true)
  return new Promise(resolve => {
    Modal.confirm({
      title: hasResourceDraft() ? '放弃未保存的资源关联或编辑？' : '离开未保存的二次验证配置？',
      content: hasResourceDraft() ? '当前草稿尚未保存，离开将放弃这些修改。' : '草稿仅在本次页面会话中保留，返回相同资源可继续。不会保存或自动提交。',
      okText: hasResourceDraft() ? '放弃并离开' : '保留草稿并离开', cancelText: '继续编辑',
      onOk: () => { resolve(true) }, onCancel: () => { resolve(false) },
    })
  })
}
