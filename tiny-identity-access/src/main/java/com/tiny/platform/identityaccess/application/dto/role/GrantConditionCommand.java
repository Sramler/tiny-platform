package com.tiny.platform.identityaccess.application.dto.role;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.nio.charset.StandardCharsets;

/** Full native predicate and durable intent; absent source is explicit, never a default ALL. */
public record GrantConditionCommand(UUID commandId,String expectedRevision,String conditionDocument,String grantLimitsDocument,String fieldRulesDocument) {
    public GrantConditionCommand(UUID commandId,String expectedRevision,String conditionDocument,String grantLimitsDocument){this(commandId,expectedRevision,conditionDocument,grantLimitsDocument,null);}
    public GrantConditionCommand(UUID commandId,String expectedRevision,String conditionDocument){this(commandId,expectedRevision,conditionDocument,null);}
    public GrantConditionCommand {
        if(commandId==null || expectedRevision==null || !("ABSENT".equals(expectedRevision)||expectedRevision.matches("0|[1-9][0-9]{0,18}"))
            || conditionDocument==null || conditionDocument.isBlank() || conditionDocument.getBytes(StandardCharsets.UTF_8).length>65536)
            throw new IllegalArgumentException("Complete native source-condition command required");
        if(grantLimitsDocument!=null&&(grantLimitsDocument.isBlank()||grantLimitsDocument.getBytes(StandardCharsets.UTF_8).length>65536))throw new IllegalArgumentException("Bounded explicit grant limit document required");
        if(fieldRulesDocument!=null&&(fieldRulesDocument.isBlank()||fieldRulesDocument.getBytes(StandardCharsets.UTF_8).length>65536))throw new IllegalArgumentException("Bounded explicit field rules required");
        if(!"ABSENT".equals(expectedRevision)) Long.parseLong(expectedRevision);
    }
    static UUID canonicalCommandId(String text) {
        UUID value=UUID.fromString(text);
        if(!value.toString().equals(text)) throw new IllegalArgumentException("Canonical command UUID required");
        return value;
    }
    public static GrantConditionCommand from(Map<String,Object> raw) {
        if(raw==null || (!raw.keySet().containsAll(Set.of("commandId","expectedRevision","conditionDocument"))||!Set.of("commandId","expectedRevision","conditionDocument","grantLimitsDocument","fieldRulesDocument").containsAll(raw.keySet()))
            || !(raw.get("commandId") instanceof String id) || !(raw.get("expectedRevision") instanceof String revision)
            || !(raw.get("conditionDocument") instanceof String document)) throw new IllegalArgumentException("Exact typed source-condition fields required");
        if(raw.containsKey("grantLimitsDocument")&&!(raw.get("grantLimitsDocument") instanceof String))throw new IllegalArgumentException("Explicit grant limit document string required");
        if(raw.containsKey("fieldRulesDocument")&&!(raw.get("fieldRulesDocument") instanceof String))throw new IllegalArgumentException("Explicit field rule document required");
        return new GrantConditionCommand(canonicalCommandId(id),revision,document,(String)raw.get("grantLimitsDocument"),(String)raw.get("fieldRulesDocument"));
    }
}
