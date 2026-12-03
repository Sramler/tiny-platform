package com.tiny.platform.infrastructure.scheduling.pbac;
import java.util.List;
import java.util.Map;
public interface SchedulingTaskQueries {
    record View(Map<String,Object> fields) {public View{fields=java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(fields));}}
    record Detail(Map<String,Object> record,String description,String params,String paramSchema,String retryPolicy) {}
    record Page(List<Map<String,Object>> content,String totalElements,int number,int size){public Page{content=List.copyOf(content);}}
    Page list(boolean platform,String typeId,String code,String name,int page,int size);
    Detail read(boolean platform,String id);
}
