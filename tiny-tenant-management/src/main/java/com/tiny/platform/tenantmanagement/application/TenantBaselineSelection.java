package com.tiny.platform.tenantmanagement.application;
import java.util.*;
public interface TenantBaselineSelection {
    record Summary(String templateAssetId,String templateVersion,String templateKey,String templateSha256){}
    record Page(long total,int page,int size,List<Summary> items){public Page{items=List.copyOf(items);}}
    record Definition(Summary publication,Map<String,Object> payload){public Definition{payload=Collections.unmodifiableMap(new LinkedHashMap<>(payload));}}
    Page list(int page,int size);
    Definition read(String id,String version);
}
