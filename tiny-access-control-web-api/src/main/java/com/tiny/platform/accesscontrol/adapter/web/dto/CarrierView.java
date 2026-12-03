package com.tiny.platform.accesscontrol.adapter.web.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tiny.platform.accesscontrol.domain.model.CarrierKind;

/**
 * Leaf definition with optional read-only, independently authorized function reference labels.
 */
public record CarrierView(long id,CarrierKind kind,Long tenantId,String name,String title,String actionKey,String pagePath,String presentationKind,
        Long parentMenuId,Long parentUiActionId,Integer sort,String uri,String method,boolean enabled,Long createdBy,HttpResourceView httpResource,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean functionReference,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean functionReferenceFixed,
        @JsonInclude(JsonInclude.Include.NON_NULL) ReferenceTarget referenceTarget) {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ReferenceTarget(long id, String name, String title, String pageTitle) {}
    public CarrierView(long id,CarrierKind kind,Long tenantId,String name,String title,String actionKey,String pagePath,String presentationKind,
            Long parentMenuId,Long parentUiActionId,Integer sort,String uri,String method,boolean enabled,Long createdBy) {
        this(id,kind,tenantId,name,title,actionKey,pagePath,presentationKind,parentMenuId,parentUiActionId,sort,uri,method,enabled,createdBy,null);
    }
    public CarrierView(long id,CarrierKind kind,Long tenantId,String name,String title,String actionKey,String pagePath,String presentationKind,
            Long parentMenuId,Long parentUiActionId,Integer sort,String uri,String method,boolean enabled,Long createdBy,HttpResourceView httpResource) {
        this(id,kind,tenantId,name,title,actionKey,pagePath,presentationKind,parentMenuId,parentUiActionId,sort,uri,method,enabled,createdBy,httpResource,null,null,null);
    }
    public CarrierView withHttpResource(HttpResourceView attributes) {
        return new CarrierView(id,kind,tenantId,name,title,actionKey,pagePath,presentationKind,parentMenuId,parentUiActionId,sort,uri,method,enabled,createdBy,attributes,functionReference,functionReferenceFixed,referenceTarget);
    }
    public CarrierView withFunctionReference(boolean isReference, boolean fixed, ReferenceTarget target) {
        return new CarrierView(id,kind,tenantId,name,title,actionKey,pagePath,presentationKind,parentMenuId,parentUiActionId,sort,uri,method,enabled,createdBy,httpResource,isReference,fixed,target);
    }
}
