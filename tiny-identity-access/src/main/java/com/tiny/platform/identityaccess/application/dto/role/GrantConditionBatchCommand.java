package com.tiny.platform.identityaccess.application.dto.role;
import java.util.*;
import java.nio.charset.StandardCharsets;

/** Atomic explicit grants with conditions and explicit revocations; no visible-set replacement. */
public record GrantConditionBatchCommand(UUID commandId,List<Addition> additions,List<Long> removePermissionIds) {
    public record Addition(long permissionId,String expectedRevision,String conditionDocument,String grantLimitsDocument,String fieldRulesDocument) {
        public Addition(long permissionId,String expectedRevision,String conditionDocument,String grantLimitsDocument){this(permissionId,expectedRevision,conditionDocument,grantLimitsDocument,null);}
        public Addition(long permissionId,String expectedRevision,String conditionDocument){this(permissionId,expectedRevision,conditionDocument,null);}
        public Addition {
            if(permissionId<=0) throw new IllegalArgumentException("Positive permission required");
            new GrantConditionCommand(new UUID(0,1),expectedRevision,conditionDocument,grantLimitsDocument,fieldRulesDocument);
        }
    }
    public GrantConditionBatchCommand {
        Objects.requireNonNull(commandId);additions=List.copyOf(additions);removePermissionIds=List.copyOf(removePermissionIds);
        var removedSet=new HashSet<>(removePermissionIds);
        if(additions.size()+removePermissionIds.size()<1 || additions.size()+removePermissionIds.size()>100
            || additions.stream().map(Addition::permissionId).distinct().count()!=additions.size()
            || removePermissionIds.stream().anyMatch(id->id==null || id<=0)
            || removePermissionIds.stream().distinct().count()!=removePermissionIds.size()
            || additions.stream().anyMatch(a->removedSet.contains(a.permissionId()))) throw new IllegalArgumentException("Require bounded disjoint explicit source changes");
        if(additions.stream().mapToInt(a->a.conditionDocument().getBytes(StandardCharsets.UTF_8).length+(a.grantLimitsDocument()==null?0:a.grantLimitsDocument().getBytes(StandardCharsets.UTF_8).length)+(a.fieldRulesDocument()==null?0:a.fieldRulesDocument().getBytes(StandardCharsets.UTF_8).length)).sum()>1048576) throw new IllegalArgumentException("Source predicate batch exceeds budget");
        additions=additions.stream().sorted(Comparator.comparingLong(Addition::permissionId)).toList();removePermissionIds=removePermissionIds.stream().sorted().toList();
    }
    public static GrantConditionBatchCommand from(Map<String,Object> raw) {
        if(raw==null || !raw.keySet().equals(Set.of("commandId","additions","removePermissionIds")) || !(raw.get("commandId") instanceof String command)
            || !(raw.get("additions") instanceof List<?> adds) || !(raw.get("removePermissionIds") instanceof List<?> removals)) throw new IllegalArgumentException("Exact atomic source-condition batch fields required");
        var additions=new ArrayList<Addition>();
        for(var item:adds) {
            if(!(item instanceof Map<?,?> entry) || (!entry.keySet().containsAll(Set.of("permissionId","expectedRevision","conditionDocument"))||!Set.of("permissionId","expectedRevision","conditionDocument","grantLimitsDocument","fieldRulesDocument").containsAll(entry.keySet()))
                || !(entry.get("expectedRevision") instanceof String revision) || !(entry.get("conditionDocument") instanceof String document)) throw new IllegalArgumentException("Complete native grant addition required");
            if(entry.containsKey("grantLimitsDocument")&&!(entry.get("grantLimitsDocument") instanceof String))throw new IllegalArgumentException("Explicit grant limit document required");
            if(entry.containsKey("fieldRulesDocument")&&!(entry.get("fieldRulesDocument") instanceof String))throw new IllegalArgumentException("Explicit field rule document required");
            additions.add(new Addition(id(entry.get("permissionId")),revision,document,(String)entry.get("grantLimitsDocument"),(String)entry.get("fieldRulesDocument")));
        }
        return new GrantConditionBatchCommand(GrantConditionCommand.canonicalCommandId(command),additions,removals.stream().map(GrantConditionBatchCommand::id).toList());
    }
    private static long id(Object value) {
        if(!(value instanceof String text) || !text.matches("[1-9][0-9]{0,18}")) throw new IllegalArgumentException("Canonical string permission ID required");
        return Long.parseLong(text);
    }
}
