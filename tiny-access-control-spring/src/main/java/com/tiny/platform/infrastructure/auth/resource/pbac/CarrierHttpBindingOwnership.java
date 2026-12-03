package com.tiny.platform.infrastructure.auth.resource.pbac;
/** Trusted code-owned HTTP ownership check. No DB carrier or requirement may create a runtime binding.
 * Must reject authentication protocols, unknown/ambiguous routes and wrong scope; never grant business authorization. */
@FunctionalInterface
public interface CarrierHttpBindingOwnership {
    default com.tiny.platform.accesscontrol.adapter.web.dto.HttpResourceView describe(String method,String uriTemplate,String scopeType) {
        return com.tiny.platform.accesscontrol.adapter.web.dto.HttpResourceView.unavailable("UNREGISTERED");
    }
    void requireBusinessBinding(String method,String uriTemplate,String scopeType);
}
