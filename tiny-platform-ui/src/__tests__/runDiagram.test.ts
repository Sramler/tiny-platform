import {describe,it,expect} from 'vitest'
import {latestNodeRecords,runtimeEdges,instanceElapsed} from '../../../tiny-scheduling/tiny-scheduling-ui/src/components/runDiagram'

describe('read-only run evidence',()=>{
  it('uses latest instance even if responses are unordered',()=>{
    expect(latestNodeRecords([{id:'9007199254740994',nodeCode:'a',status:'SUCCESS'},{id:'9007199254740993',nodeCode:'a',status:'FAILED'}])[0].status).toBe('SUCCESS')
  })
  it('highlights only the selected gateway route and leaves unknown evidence pending',()=>{
    const edges=[{fromNodeCode:'g',toNodeCode:'a'},{fromNodeCode:'g',toNodeCode:'b'}]
    expect(runtimeEdges(edges,[{id:1,nodeCode:'g',nodeType:'GATEWAY',status:'SUCCESS',result:'{"selectedTarget":"b"}'}])).toEqual({'g->a':'SKIPPED','g->b':'ACTIVE'})
    expect(runtimeEdges(edges,[{id:1,nodeCode:'g',nodeType:'GATEWAY',status:'SUCCESS',result:'bad'}])['g->a']).toBe('PENDING')
  })
  it('labels instance duration without inventing execution duration',()=>{
    expect(instanceElapsed({status:'SUCCESS',createdAt:'2026-09-13T12:00:00Z',updatedAt:'2026-09-13T12:00:02Z'})).toBe('2.0s')
    expect(instanceElapsed({status:'SUCCESS'})).toBe('—')
  })
})
