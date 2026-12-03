import { beforeEach, expect, it, vi } from 'vitest'
const request=vi.hoisted(()=>({get:vi.fn(),put:vi.fn()}))
vi.mock('@tiny-platform/ui-infrastructure/utils/request',()=>({default:request}))
import { getApiDependencies, saveApiDependencies } from './apiDependencies'
beforeEach(()=>vi.clearAllMocks())
it('normalizes IDs while preserving server scope, execution mapping and validation issue',async()=>{
 const link={apiEndpointId:'71',purpose:'AUXILIARY_READ',authorizationRelation:'CURRENT_ACTION',businessAction:'fixture:update',managed:false,dependencyUsage:'REQUIRED',validationStatus:'INVALID',issue:'实际动作不一致',actualAction:'fixture:read',executionPoint:'Fixture.read'}
 request.get.mockResolvedValue({revision:'9',declared:true,scope:'TENANT',links:[link],endpoints:[{id:'71',kind:'API_ENDPOINT',tenantId:null,name:'fixture',title:'Fixture',enabled:true}],optionalGestureEndpointIds:[]})
 const result=await getApiDependencies('UI_ACTION',8)
 expect(request.get).toHaveBeenCalledWith('/sys/ui-actions/8/api-dependencies')
 expect(result).toMatchObject({scope:'TENANT',links:[{...link,apiEndpointId:71}]})
 expect(result.endpoints[0]?.id).toBe(71)
})
it('sends explicit relationship semantics with CAS and keeps rejection local',async()=>{
 const command={expectedRevision:'9',declared:true,links:[{apiEndpointId:71,purpose:'AUXILIARY_READ' as const,authorizationRelation:'CURRENT_ACTION' as const,businessAction:'fixture:update'}]}
 await saveApiDependencies('MENU',8,command)
 expect(request.put).toHaveBeenCalledWith('/sys/menus/8/api-dependencies',command,{resourceWriteErrorsLocally:true})
 expect(request.put.mock.calls[0]![1]).not.toHaveProperty('apiEndpointIds')
})
