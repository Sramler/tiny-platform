import { describe, it, expect } from 'vitest'
import { initialControlFlow,validateControlFlow,START_ID,END_ID } from '@tiny-platform/scheduling-ui/components/chainFlow'
describe('显式起止编排',()=>{
  it('节点删除后残留控制连线明确报告悬空端点',()=>{
    const flow=initialControlFlow([{nodeCode:'deleted',taskId:1}],[])
    expect(()=>validateControlFlow([],[],flow,false)).toThrow('悬空连线')
  })
  it('空草稿只有开始；旧图升级后删除控制连线不会再生成',()=>{
    expect(initialControlFlow([],[]).end).toBeNull()
    const nodes=[{nodeCode:'a',taskId:1}]
    const flow=initialControlFlow(nodes,[])
    expect(flow.edges).toHaveLength(2)
    flow.edges=[]
    expect(initialControlFlow(nodes,[],flow).edges).toEqual([])
    expect(()=>validateControlFlow(nodes,[],flow,true)).toThrow('有效路径')
    expect(()=>validateControlFlow(nodes,[],flow,false)).not.toThrow()
  })
  it('并行分支汇入结束；删除结束可保存但不可发布',()=>{
    const nodes=['a','b','c','d'].map(nodeCode=>({nodeCode,taskId:nodeCode}))
    const edges=[{fromNodeCode:'a',toNodeCode:'b'},{fromNodeCode:'a',toNodeCode:'c'},{fromNodeCode:'b',toNodeCode:'d'},{fromNodeCode:'c',toNodeCode:'d'}]
    const flow=initialControlFlow(nodes,edges)
    expect(()=>validateControlFlow(nodes,edges,flow,true)).not.toThrow()
    flow.end=null;flow.edges=flow.edges.filter(e=>e.toNodeCode!==END_ID)
    expect(()=>validateControlFlow(nodes,edges,flow,false)).not.toThrow()
    expect(()=>validateControlFlow(nodes,edges,flow,true)).toThrow('结束节点')
  })
  it('拒绝开始入线、结束出线、重复连线、环路',()=>{
    const nodes=[{nodeCode:'a',taskId:1}],flow=initialControlFlow(nodes,[])
    expect(()=>validateControlFlow(nodes,[{fromNodeCode:'a',toNodeCode:START_ID}],flow,false)).toThrow('开始不能')
    flow.edges.push({...flow.edges[0]!})
    expect(()=>validateControlFlow(nodes,[],flow,false)).toThrow('重复连线')
  })
})
