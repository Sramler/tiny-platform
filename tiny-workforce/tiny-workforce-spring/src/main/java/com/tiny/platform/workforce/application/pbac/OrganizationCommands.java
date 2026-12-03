package com.tiny.platform.workforce.application.pbac;
import java.util.*;
/** Complete organization definitions. Administrative references are not authorization anchors. */
public interface OrganizationCommands {
    record Definition(String unitType,String code,String name,String parentId,int sortOrder,String status){
        public Definition{if(unitType==null||status==null||!Set.of("ORG","DEPT").contains(unitType)||code==null||!code.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")||name==null||name.isBlank()||name.length()>128||!name.equals(name.strip())||!Set.of("ACTIVE","DISABLED").contains(status)||Math.abs((long)sortOrder)>1000000)throw new IllegalArgumentException("Complete valid organization definition required");if(parentId!=null)id(parentId);}
    }
    record Command(UUID commandId,String expectedRevision,Definition definition){public Command{Objects.requireNonNull(commandId);revision(expectedRevision);Objects.requireNonNull(definition);}}
    record Delete(UUID commandId,String expectedRevision){public Delete{Objects.requireNonNull(commandId);revision(expectedRevision);if(expectedRevision.equals("ABSENT"))throw new IllegalArgumentException("Existing definition revision required");}}
    record View(String id,String tenantId,String revision,Definition definition){}
    View read(long id);View create(Command command);View update(long id,Command command);void delete(long id,Delete command);
    static long id(String value){if(value==null||!value.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical stable ID required");return Long.parseLong(value);}
    static void revision(String value){if(value==null||!value.matches("ABSENT|[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical revision required");if(!value.equals("ABSENT"))Long.parseLong(value);}
}
