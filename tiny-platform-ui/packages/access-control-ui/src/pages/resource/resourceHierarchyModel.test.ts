import {describe,it,expect} from 'vitest'
import {resourceHierarchy,filterResourceHierarchy} from './resourceHierarchy'
import type {CarrierItem} from '../../api/carrier'
const action=(id:number,parentUiActionId:number|null,presentationKind:'TAB'|'UI_ACTION'='UI_ACTION'):CarrierItem=>({id,kind:'UI_ACTION',tenantId:null,name:`action-${id}`,title:`资源${id}`,enabled:true,parentMenuId:1,parentUiActionId,presentationKind,pagePath:'/users',actionKey:`action-${id}`})
describe('explicit resource hierarchy',()=>{
 it('places tabs under their owning page and buttons under tabs with independent carrier IDs',()=>{const nodes=resourceHierarchy([{id:1,title:'用户治理',name:'users',type:1,url:'/users',enabled:true}],[action(1,null,'TAB'),action(2,1)])
 expect(nodes[0]?.key).toBe('MENU:1');expect(nodes[0]?.children?.[0]?.key).toBe('UI_ACTION:1');expect(nodes[0]?.children?.[0]?.resourceType).toBe('页签');expect(nodes[0]?.children?.[0]?.children?.[0]?.resourceType).toBe('按钮')})
 it('does not infer page ownership from a shared path or hide invalid parent chains',()=>{const nodes=resourceHierarchy([{id:1,title:'用户治理',name:'users',type:1,url:'/users'}],[{...action(2,99),parentMenuId:null},action(3,4),action(4,3)])
 expect(nodes).toHaveLength(4);expect(nodes.slice(1).every(node=>node.issue)).toBe(true);expect(nodes[0]?.children).toBeUndefined()})
 it('keeps ancestors when searching for a nested action',()=>{const nodes=resourceHierarchy([{id:1,title:'用户治理',name:'users',type:1,url:'/users'}],[action(2,null,'TAB'),action(3,2)]);const filtered=filterResourceHierarchy(nodes,'资源3');expect(filtered[0]?.children?.[0]?.children?.[0]?.id).toBe(3);expect(filterResourceHierarchy(nodes,'用户治理')[0]?.children?.[0]?.children?.[0]?.id).toBe(3)})
})
