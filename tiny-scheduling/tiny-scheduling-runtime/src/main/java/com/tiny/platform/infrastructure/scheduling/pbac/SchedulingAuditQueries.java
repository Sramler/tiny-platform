package com.tiny.platform.infrastructure.scheduling.pbac;
import java.time.LocalDateTime;
import java.util.List;
public interface SchedulingAuditQueries {
    record View(String id,String recordTenantId,String objectType,String objectId,String action,String performedBy,LocalDateTime createdAt) {}
    record Detail(View record,String detail) {}
    record Page(List<View> content,String totalElements,int number,int size){public Page{content=List.copyOf(content);}}
    Page list(boolean platform,String objectType,String action,int page,int size);
    Detail read(boolean platform,String id);
}
