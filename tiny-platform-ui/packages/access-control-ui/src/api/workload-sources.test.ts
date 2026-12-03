import { beforeEach, expect, it, vi } from 'vitest'
const request=vi.hoisted(()=>({get:vi.fn(),post:vi.fn()}))
vi.mock('@tiny-platform/ui-infrastructure/utils/request',()=>({default:request}))
import { workloadSourcesApi } from './workload-sources'
beforeEach(()=>{vi.clearAllMocks();request.get.mockResolvedValue({items:[{principalId:'demo-generator',headRevision:0,currentSource:null,allowedActions:[],conditionalActions:['propose']}],actions:[]})})
it('sends explicit platform scope without a fabricated tenant ID and keeps first-source candidates conditional',async()=>{
 const result=await workloadSourcesApi.workloads({targetScopeType:'PLATFORM'});expect(request.get).toHaveBeenCalledWith('/platform/workload-sources/workloads',{params:{targetScopeType:'PLATFORM'}});expect(result.items[0]).toMatchObject({headRevision:0,sourceId:null,allowedActions:[],conditionalActions:['propose']});
})
it('binds tenant catalogue reads to the selected tenant',async()=>{
 await workloadSourcesApi.workloads({targetScopeType:'TENANT',targetScopeId:42});expect(request.get).toHaveBeenCalledWith('/platform/workload-sources/workloads',{params:{targetScopeType:'TENANT',targetScopeId:42}});
})

it('flattens the backend currentSource into the existing table fields without dropping revision or status',async()=>{
 request.get.mockResolvedValueOnce({items:[{principalId:'demo-generator',headRevision:3,currentSource:{sourceId:'current',generation:2,revision:7,status:'ACTIVE',startsAt:'2026-01-01T00:00:00Z',endsAt:'2026-12-01T00:00:00Z'},allowedActions:['revoke'],conditionalActions:[]}],actions:[]});
 const result=await workloadSourcesApi.workloads({targetScopeType:'PLATFORM'});expect(result.items[0]).toMatchObject({principalId:'demo-generator',headRevision:3,sourceId:'current',generation:2,revision:7,status:'ACTIVE',endsAt:'2026-12-01T00:00:00Z',allowedActions:['revoke']});
})
