import { describe,it,expect,vi } from 'vitest'
const { get,put } = vi.hoisted(()=>({get:vi.fn(),put:vi.fn()}))
vi.mock('@tiny-platform/ui-infrastructure/utils/request',()=>({default:{get,put}}))
import {listUnitAffiliations,listAccountAffiliations,writeOrganizationAffiliation} from './org'
describe('native administrative affiliations',()=>{
 it('preserves independent stable account/unit namespaces and explicit command fields',()=>{
 const command={commandId:'f8c356b9-47d4-42a3-a6a3-45aff9b6d856',expectedRevision:'2',administrativePrimary:false,status:'INACTIVE' as const,tenantId:'injected'}
 writeOrganizationAffiliation('9007199254740993','9007199254740995',command)
 expect(put).toHaveBeenCalledWith('/sys/organization-affiliations/user/9007199254740995/unit/9007199254740993',{commandId:command.commandId,expectedRevision:'2',administrativePrimary:false,status:'INACTIVE'})
 listAccountAffiliations('9007199254740995');expect(get).toHaveBeenCalledWith('/sys/organization-affiliations/user/9007199254740995')
 })
 it('rejects unsafe numeric and noncanonical identity coercion',()=>{
 expect(()=>listUnitAffiliations('01')).toThrow();expect(()=>listAccountAffiliations(9007199254740993 as unknown as string)).toThrow();expect(()=>listUnitAffiliations('9223372036854775808')).toThrow()
 })
})
