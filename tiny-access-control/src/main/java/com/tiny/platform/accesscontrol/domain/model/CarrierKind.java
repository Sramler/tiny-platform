package com.tiny.platform.accesscontrol.domain.model;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;

/** Persisted leaf-carrier namespace; directory/page IDs are a different namespace. */
public enum CarrierKind {
    UI_ACTION("ui-action"), API_ENDPOINT("api-endpoint");
    private final String key;
    CarrierKind(String key) { this.key = key; }
    public String key() { return key; }
    public String point(String verb) { return key + "." + verb; }
    public String resource(boolean requirements) { return key + (requirements ? "-requirement" : ""); }
    public String action(OperationRegistry registry, String verb) { return registry.requireExecutionPoint(point(verb)).action(); }
    public String requirementAction(OperationRegistry registry, String verb) { return registry.requireExecutionPoint(point("requirements." + verb)).action(); }
}
