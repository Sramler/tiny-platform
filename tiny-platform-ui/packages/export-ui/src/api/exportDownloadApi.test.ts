import { beforeEach, expect, it, vi } from 'vitest'
const mocks=vi.hoisted(()=>({get:vi.fn()}))
vi.mock('@tiny-platform/ui-infrastructure/utils/request',()=>({default:{get:mocks.get}}))
import { exportDownload } from './export'
const id='00000000-0000-4000-8000-000000000007',principal={id:'7',activeScopeType:'TENANT',activeScopeId:'21'}
beforeEach(()=>vi.clearAllMocks())
it('downloads only canonical native output with original abort signal',async()=>{const blob=new Blob(['owned']),c=new AbortController();mocks.get.mockResolvedValue(blob);expect(await exportDownload(id,principal,()=>true,c.signal)).toBe(blob);expect(mocks.get).toHaveBeenCalledWith(`/export/task/${id}/download`,{responseType:'blob',timeout:300000,signal:c.signal,nativeExportDownloadErrorsLocally:true})})
it('rejects invalid task and inconsistent scope before transport',async()=>{await expect(exportDownload('../x',principal,()=>true)).rejects.toThrow('任务标识');await expect(exportDownload(id,{...principal,activeScopeType:'PLATFORM'},()=>true)).rejects.toThrow('平台作用域');expect(mocks.get).not.toHaveBeenCalled()})
it('drops late blob when original context changes',async()=>{let live=true;mocks.get.mockImplementation(async()=>{live=false;return new Blob(['late'])});await expect(exportDownload(id,principal,()=>live)).rejects.toThrow('身份或作用域已变化')})
it('never retries policy denial or aborted output',async()=>{mocks.get.mockRejectedValue(new Error('current source denied'));await expect(exportDownload(id,principal,()=>true)).rejects.toThrow('current source denied');const c=new AbortController();c.abort();await expect(exportDownload(id,principal,()=>true,c.signal)).rejects.toThrow('身份或作用域已变化');expect(mocks.get).toHaveBeenCalledTimes(1)})
