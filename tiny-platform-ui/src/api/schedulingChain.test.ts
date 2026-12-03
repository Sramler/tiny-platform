import {beforeEach,describe,expect,it,vi} from 'vitest'
import {configureSchedulingUi} from '@tiny-platform/scheduling-ui/host'
import {chainList,getChain,createChain,updateChain,deleteChain} from '@tiny-platform/scheduling-ui/api'
const get=vi.fn(),post=vi.fn(),put=vi.fn(),remove=vi.fn()
let user:Record<string,unknown>,tenant:string|null
const command={commandId:'00000000-0000-4000-8000-000000000001',definition:{code:'chain',name:'Chain',description:null,enabled:false,cronExpression:null,cronTimezone:'UTC',fixedRateSeconds:null,executionStrategy:'NEW' as const,misfireStrategy:'DO_NOTHING' as const,failureScheduleStrategy:'CONTINUE' as const,chainParams:'{}',parameterStrategy:'MERGE' as const,batchDateOffset:0,executionAuthorityUntil:null}}
beforeEach(()=>{
  vi.clearAllMocks();tenant=null;user={id:'7',activeScopeType:'PLATFORM',activeScopeId:null,activeTenantId:null,permissionsVersion:'1',authorities:[]}
  configureSchedulingUi({request:{get,post,put,delete:remove},getCurrentUser:()=>user,getAuthorities:()=>user.authorities as string[],getActiveTenantId:()=>tenant,resolveActiveTenantQueryValue:()=>tenant,withActiveTenantQuery:q=>q,isPlatformRuntimePath:()=>false,buildPlatformSchedulingPath:(_,path)=>path,buildPlatformSchedulingQuery:q=>q,activeScopeChangedEvent:'active-scope-changed',extractError:(_,fallback)=>fallback})
})
describe('chain root native command and query contract',()=>{
  it('uses native platform queries and lossless root IDs',async()=>{
    get.mockResolvedValueOnce({content:[{id:'9007199254740993',revision:'0'}],totalElements:'1'}).mockResolvedValueOnce({record:{id:'9007199254740993',revision:'0'},description:'private',chainParams:'{}'})
    expect((await chainList({current:1,pageSize:10})).records[0].id).toBe('9007199254740993')
    expect(get).toHaveBeenCalledWith('/platform/scheduling/chains',{params:{page:0,size:10}})
    expect(await getChain('9007199254740993')).toEqual({id:'9007199254740993',revision:'0',description:'private',chainParams:'{}'})
  })
  it('sends complete tenant commands with stable UUID and string revision',async()=>{
    tenant='21';user={...user,activeScopeType:'TENANT',activeScopeId:'21',activeTenantId:'21'}
    await createChain(command);await updateChain('9007199254740993',{...command,expectedRevision:'9007199254740995'});await deleteChain('9007199254740993',{commandId:command.commandId,expectedRevision:'9007199254740995'})
    expect(post).toHaveBeenCalledWith('/sys/scheduling/chains',command)
    expect(put).toHaveBeenCalledWith('/sys/scheduling/chains/9007199254740993',{...command,expectedRevision:'9007199254740995'})
    expect(remove).toHaveBeenCalledWith('/sys/scheduling/chains/9007199254740993',{data:{commandId:command.commandId,expectedRevision:'9007199254740995'}})
  })
  it.each(['permissionsVersion','id','authorities'])('rejects a late detail or mutation after %s changes',async key=>{
    let finishRead!:(value:unknown)=>void,finishWrite!:(value:unknown)=>void
    get.mockImplementation(()=>new Promise(resolve=>{finishRead=resolve}));post.mockImplementation(()=>new Promise(resolve=>{finishWrite=resolve}))
    const detail=getChain('1'),write=createChain(command)
    user[key]=key==='authorities'?['revoked:projection']: '2'
    finishRead({record:{id:'1'},description:'private',chainParams:'{}'});finishWrite({id:'1',revision:'0'})
    await expect(detail).rejects.toThrow('上下文已变化');await expect(write).rejects.toThrow('上下文已变化')
  })
  it('rejects mixed scopes and unsafe IDs before transmitting commands',async()=>{
    for(const id of [Number.MAX_SAFE_INTEGER+1,'01','9223372036854775808','1/2'])await expect(getChain(id)).rejects.toThrow()
    user.activeScopeId='21';await expect(createChain(command)).rejects.toThrow()
    expect(get).not.toHaveBeenCalled();expect(post).not.toHaveBeenCalled()
  })
  it('discards lists when tenant runtime changes',async()=>{
    let finish!:(value:unknown)=>void
    get.mockImplementation(()=>new Promise(resolve=>{finish=resolve}));const pending=chainList({current:1,pageSize:10});tenant='21';finish({content:[],totalElements:'0'});await expect(pending).rejects.toThrow()
  })
})
