package com.tiny.platform.workforce.application.pbac;
import java.time.LocalDateTime;
import java.util.List;
/** Read port for organization master data; it does not expose personnel-derived authorization. */
public interface OrganizationQueries {
    record View(String id,String tenantId,String parentId,String unitType,String code,String name,Integer sortOrder,String status,LocalDateTime createdAt,String createdBy,LocalDateTime updatedAt,List<View> children){public View{children=List.copyOf(children);}}
    List<View> list();
    List<View> tree();
    View read(long id);
}
