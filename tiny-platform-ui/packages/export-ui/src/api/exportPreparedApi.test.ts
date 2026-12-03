import { beforeEach, describe, expect, it, vi } from 'vitest'
const transport=vi.hoisted(()=>({post:vi.fn(),get:vi.fn()}))
vi.mock('@tiny-platform/ui-infrastructure/utils/request',()=>({default:transport}))
import { exportAsync, exportSync, exportExpected, exportApi } from './export'
const commandId='12345678-1234-1234-1234-123456789abc',previewId='12345678-1234-1234-1234-123456789def'
const principal={userId:'9007199254740993',activeScopeType:'TENANT',activeScopeId:'11'}
const intent={commandId,request:{fileName:'owned'}}
function prepare(overrides:Record<string,unknown>={}){return {previewId,commandId,mode:'ASYNC',inputHash:'a'.repeat(64),sourceHash:'b'.repeat(64),releaseEpoch:'1',expiresAt:new Date(Date.now()+60_000).toISOString(),...overrides}}
beforeEach(()=>vi.clearAllMocks())
describe('immutable export preparation API',()=>{
 it('preserves long string identifiers and commits no client request or identity',async()=>{transport.post.mockResolvedValueOnce(prepare()).mockResolvedValueOnce({taskId:previewId,subjectId:principal.userId,scopeType:'TENANT',scopeId:'11'});await exportAsync(intent,principal,()=>true);expect(transport.post.mock.calls[0][1]).toEqual({...intent,expectedActorId:principal.userId,expectedScopeType:'TENANT',expectedScopeId:'11'});expect(transport.post.mock.calls[1][1]).toEqual({previewId,commandId})})
 it.each([{releaseEpoch:'0'},{commandId:previewId},{mode:'SYNC'},{inputHash:'x'},{sourceHash:'x'},{expiresAt:'invalid'},{expiresAt:new Date(0).toISOString()},{previewId:'legacy-task'}])('rejects invalid or expired preparation without commit or renewal: %j',async invalid=>{transport.post.mockResolvedValue(prepare(invalid));await expect(exportAsync(intent,principal,()=>true)).rejects.toThrow('预确认');expect(transport.post).toHaveBeenCalledOnce()})
 it('scope change during preparation prevents commit even when transport ignores abort',async()=>{let live=true;transport.post.mockImplementation(async()=>{live=false;return prepare()});await expect(exportAsync(intent,principal,()=>live)).rejects.toThrow('身份或作用域已变化');expect(transport.post).toHaveBeenCalledOnce()})
 it('an aborted preparation never invokes transport',async()=>{const controller=new AbortController();controller.abort();await expect(exportAsync(intent,principal,()=>true,controller.signal)).rejects.toThrow();expect(transport.post).not.toHaveBeenCalled()})
 it('a late synchronous file is rejected after identity changes',async()=>{let live=true;transport.post.mockResolvedValueOnce(prepare({mode:'SYNC'})).mockImplementationOnce(async()=>{live=false;return new Blob(['stale'])});await expect(exportSync(intent,principal,()=>live)).rejects.toThrow('身份或作用域已变化')})
 it('rejects unsafe numeric identities and platform scope with tenant ID',()=>{expect(()=>exportExpected({...principal,userId:9007199254740992})).toThrow();expect(()=>exportExpected({...principal,activeScopeType:'PLATFORM'})).toThrow();expect(exportExpected({...principal,activeScopeType:'PLATFORM',activeScopeId:null})).toEqual({expectedActorId:principal.userId,expectedScopeType:'PLATFORM',expectedScopeId:null})})
 it('rejects retired non UUID query identifiers before transport',()=>{expect(()=>exportApi.getTask(false,'legacy-task')).toThrow();expect(transport.get).not.toHaveBeenCalled()})
})
