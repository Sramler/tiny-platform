package com.tiny.platform.infrastructure.scheduling.pbac;
import java.util.*;
public interface SchedulingChainVersionQueries {
    record View(Map<String,Object> fields){public View{fields=Collections.unmodifiableMap(new LinkedHashMap<>(fields));}}
    record Detail(Map<String,Object> record,String definition,String viewport,String viewportRevision,List<Map<String,Object>> nodes,List<Map<String,Object>> edges){public Detail{record=Collections.unmodifiableMap(new LinkedHashMap<>(record));nodes=nodes.stream().map(row->Collections.unmodifiableMap(new LinkedHashMap<>(row))).toList();edges=edges.stream().map(row->Collections.unmodifiableMap(new LinkedHashMap<>(row))).toList();}}
    record Page(List<Map<String,Object>> content,String totalElements,int number,int size){public Page{content=content.stream().map(row->Collections.unmodifiableMap(new LinkedHashMap<>(row))).toList();}}
    Page list(boolean platform,String chainId,int page,int size);
    Detail read(boolean platform,String chainId,String versionId);
}
