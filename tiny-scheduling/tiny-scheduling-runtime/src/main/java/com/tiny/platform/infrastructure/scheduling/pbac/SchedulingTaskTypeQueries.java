package com.tiny.platform.infrastructure.scheduling.pbac;
import java.time.LocalDateTime;
import java.util.List;
public interface SchedulingTaskTypeQueries {
    record View(String id,String revision,String recordTenantId,String code,String name,String executor,Boolean enabled,String createdBy,Integer defaultTimeoutSec,Integer defaultMaxRetry,LocalDateTime createdAt,LocalDateTime updatedAt) {}
    record Detail(View record,String description,String paramSchema) {}
    record Page(List<View> content,String totalElements,int number,int size){public Page{content=List.copyOf(content);}}
    Page list(boolean platform,String code,String name,int page,int size);
    Detail read(boolean platform,String id);
}
