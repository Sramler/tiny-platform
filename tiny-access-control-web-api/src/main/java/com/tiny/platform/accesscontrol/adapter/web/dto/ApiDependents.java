package com.tiny.platform.accesscontrol.adapter.web.dto;

import java.util.List;

/** Only current PBAC-readable explicit dependency owners, never a count of hidden carriers. */
public record ApiDependents(List<Owner> owners,boolean restricted) {
    public ApiDependents {owners=List.copyOf(owners);}
    public record Owner(String kind,long id,String title,String name,String presentationKind,
            Long parentMenuId,Long parentUiActionId,String pageTitle,String tabTitle,boolean enabled,String dependencyUsage) {}
}
