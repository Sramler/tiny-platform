package com.tiny.platform.workforce.application.pbac;
import java.time.Instant;
import java.util.*;
/** Administrative account affiliation; never a personnel appointment or an authorization anchor. */
public interface OrganizationAffiliations {
    record View(String tenantId,String userId,String unitId,String revision,boolean administrativePrimary,String status,Instant joinedAt,Instant leftAt) {}
    record Command(UUID commandId,String expectedRevision,boolean administrativePrimary,String status) {
        public Command { Objects.requireNonNull(commandId);if(expectedRevision==null||!expectedRevision.matches("ABSENT|0|[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical revision required");if(!Set.of("ACTIVE","INACTIVE").contains(status))throw new IllegalArgumentException("Explicit affiliation state required");if(administrativePrimary&&!status.equals("ACTIVE"))throw new IllegalArgumentException("Inactive affiliation cannot be primary"); }
        public static Command parse(Map<String,Object> body){if(!body.keySet().equals(Set.of("commandId","expectedRevision","administrativePrimary","status")))throw new IllegalArgumentException("Exact command fields required");if(!(body.get("commandId") instanceof String id)||!(body.get("expectedRevision") instanceof String rev)||!(body.get("administrativePrimary") instanceof Boolean primary)||!(body.get("status") instanceof String state))throw new IllegalArgumentException("Command types invalid");UUID uuid=UUID.fromString(id);if(!uuid.toString().equals(id))throw new IllegalArgumentException("Canonical UUID required");return new Command(uuid,rev,primary,state);}
    }
    List<View> byUnit(long unitId);
    List<View> byUser(long userId);
    View write(long userId,long unitId,Command command);
}
