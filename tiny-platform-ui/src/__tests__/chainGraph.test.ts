import {describe,it,expect} from 'vitest'
import {canConnect,layoutGraph,chainBoundaries} from '../../../tiny-scheduling/tiny-scheduling-ui/src/components/chainGraph'
describe('任务链拓扑与布局',()=>{
  const nodes=['a','b','c','d'],edges=[{fromNodeCode:'a',toNodeCode:'b'},{fromNodeCode:'a',toNodeCode:'c'},{fromNodeCode:'b',toNodeCode:'d'},{fromNodeCode:'c',toNodeCode:'d'}]
  it('拒绝自连接、重复、环和不存在节点',()=>{
    expect(canConnect(nodes,edges,'a','a')).toBe(false)
    expect(canConnect(nodes,edges,'a','b')).toBe(false)
    expect(canConnect(nodes,edges,'d','a')).toBe(false)
    expect(canConnect(nodes,edges,'a','missing')).toBe(false)
    expect(canConnect(nodes,edges,'b','c')).toBe(true)
  })
  it('并行分叉和归并布局只改变坐标',()=>{
    const before=JSON.stringify(edges),p=layoutGraph(nodes,edges)
    expect(p.b!.x).toBe(p.c!.x);expect(p.b!.y).not.toBe(p.c!.y)
    expect(p.a!.x).toBeLessThan(p.b!.x);expect(p.d!.x).toBeGreaterThan(p.b!.x)
    expect(JSON.stringify(edges)).toBe(before)
  })
  it('有环布局拒绝，不产生部分布局',()=>expect(()=>layoutGraph(nodes,[...edges,{fromNodeCode:'d',toNodeCode:'a'}])).toThrow())
  it('开始连接所有入口，结束汇集所有出口，不改变执行图',()=>{
    const tasks=nodes.map(nodeCode=>({nodeCode,taskId:nodeCode}))
    expect(chainBoundaries(tasks,edges)).toEqual({entries:['a'],exits:['d']})
    expect(chainBoundaries(tasks,[{fromNodeCode:'a',toNodeCode:'b'}])).toEqual({entries:['a','c','d'],exits:['b','c','d']})
    expect(chainBoundaries([],[])).toEqual({entries:[],exits:[]})
    expect(()=>chainBoundaries(tasks,[{fromNodeCode:'missing',toNodeCode:'a'}])).toThrow('无效依赖')
  })
})
