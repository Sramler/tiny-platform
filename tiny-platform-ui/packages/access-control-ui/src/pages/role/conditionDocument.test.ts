import {describe,it,expect} from 'vitest'
import {conditionError,emptyCondition} from './conditionDocument'
const attrs:any[]=[{namespace:'RESOURCE',name:'owner',type:'TEXT'},{namespace:'SUBJECT',name:'id',type:'TEXT'},{namespace:'RESOURCE',name:'count',type:'INTEGER'},{namespace:'RESOURCE',name:'enabled',type:'FLAG'}]
const owner={namespace:'RESOURCE',name:'owner'},count={namespace:'RESOURCE',name:'count'}
describe('typed authorization conditions',()=>{
 it('preserves mixed conjunction, disjunction and negation',()=>{expect(conditionError({kind:'all',conditions:[{kind:'same',left:owner,right:{namespace:'SUBJECT',name:'id'}},{kind:'not',condition:{kind:'any',conditions:[{kind:'equal',attribute:count,expected:{kind:'integer',value:'0'}}]}}]},attrs)).toBe('')})
 it('does not coerce unsafe numeric values',()=>{for(const value of ['9223372036854775808','-9223372036854775809','01','1.2',9007199254740992])expect(conditionError({kind:'equal',attribute:count,expected:{kind:'integer',value}},attrs)).not.toBe('');expect(conditionError({kind:'compare',attribute:count,operator:'LTE',expected:{kind:'integer',value:'9223372036854775807'}},attrs)).toBe('')})
 it('rejects unknown attributes and cross-type comparison',()=>{expect(conditionError({kind:'same',left:owner,right:count},attrs)).not.toBe('');expect(conditionError({kind:'equal',attribute:{namespace:'RESOURCE',name:'unknown'},expected:{kind:'text',value:'x'}},attrs)).not.toBe('')})
 it('does not silently remove unknown condition properties',()=>{expect(conditionError({kind:'constant',value:true,extra:'restriction'},attrs)).not.toBe('')})
 it('requires explicit valid empty-state completion',()=>{expect(conditionError(emptyCondition('equal'),attrs)).not.toBe('');expect(conditionError({kind:'all',conditions:[]},attrs)).not.toBe('')})
})
