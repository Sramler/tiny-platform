import type { GrantConditionAttribute } from '../../api/role'
export type ConditionNode = { kind: string; [key: string]: any }
export const conditionKinds = [ ['constant','固定范围'], ['equal','属性等于值'], ['same','两个属性相等'], ['compare','整数比较'], ['compareAttributes','两个整数属性比较'], ['all','同时满足'], ['any','满足任一'], ['not','不满足'] ].map(([value,label])=>({value,label}))
export function emptyCondition(kind: string): ConditionNode {
  if (kind === 'constant') return {kind,value:false}
  if (kind === 'all' || kind === 'any') return {kind,conditions:[emptyCondition('equal')]}
  if (kind === 'not') return {kind,condition:emptyCondition('equal')}
  if (kind === 'same' || kind === 'compareAttributes') return {kind,left:null,right:null,...(kind==='compareAttributes'?{operator:'LTE'}:{})}
  return {kind,attribute:null,expected:{kind:kind==='compare'?'integer':'text',value:''},...(kind==='compare'?{operator:'LTE'}:{})}
}
export function conditionError(node: unknown, attributes: GrantConditionAttribute[]): string {
  let count=0
  const attribute=(a:any)=>attributes.find(x=>a && Object.keys(a).length===2 && x.namespace===a.namespace && x.name===a.name)
  const integer=(v:any)=>typeof v==='string' && /^(0|-?[1-9][0-9]*)$/.test(v) && v.length<=20 && BigInt(v)>=-9223372036854775808n && BigInt(v)<=9223372036854775807n
  const visit=(n:any,depth:number):boolean=>{
    if(++count>256 || depth>16 || !n || typeof n!=='object' || Array.isArray(n))return false
    const keys=(expected:string[])=>Object.keys(n).sort().join()===['kind',...expected].sort().join()
    if(n.kind==='constant')return keys(['value'])&&typeof n.value==='boolean'
    if(n.kind==='all'||n.kind==='any')return keys(['conditions'])&&Array.isArray(n.conditions)&&n.conditions.length>0&&n.conditions.every((v:any)=>visit(v,depth+1))
    if(n.kind==='not')return keys(['condition'])&&visit(n.condition,depth+1)
    if(n.kind==='same'||n.kind==='compareAttributes'){
      const a=attribute(n.left),b=attribute(n.right)
      return !!a&&!!b&&a.type===b.type&&keys(n.kind==='same'?['left','right']:['left','right','operator'])&&(n.kind==='same'||a.type==='INTEGER'&&['LT','LTE','GT','GTE'].includes(n.operator))
    }
    if(n.kind==='equal'||n.kind==='compare'){
      const a=attribute(n.attribute),v=n.expected
      return !!a&&keys(n.kind==='equal'?['attribute','expected']:['attribute','expected','operator'])&&!!v&&Object.keys(v).sort().join()==='kind,value'&&(n.kind==='equal'||a.type==='INTEGER'&&['LT','LTE','GT','GTE'].includes(n.operator))&&(a.type==='TEXT'?v.kind==='text'&&typeof v.value==='string'&&v.value.trim().length>0&&v.value===v.value.trim():a.type==='FLAG'?v.kind==='flag'&&typeof v.value==='boolean':v.kind==='integer'&&integer(v.value))
    }
    return false
  }
  return visit(node,0)?'':'请完善条件：属性须有效且类型匹配；整数须为完整的64位整数；条件组不能为空。'
}
