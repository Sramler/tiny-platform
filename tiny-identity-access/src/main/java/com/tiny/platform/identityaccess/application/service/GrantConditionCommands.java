package com.tiny.platform.identityaccess.application.service;
import com.tiny.platform.identityaccess.application.dto.role.GrantConditionCommand;
import com.tiny.platform.identityaccess.application.dto.role.GrantConditionBatchCommand;
import java.util.List;
public interface GrantConditionCommands {
    record AttributeView(String namespace,String name,String type) {}
    record View(String roleId,String permissionId,String revision,String conditionDocument,List<AttributeView> attributes,String grantLimitsDocument,String resourceType,String fieldRulesDocument,java.util.Set<String> readableFields,java.util.Set<String> writableFields,java.util.Map<String,String> fieldLabels,boolean grantLimitsRequired) {
        public View(String roleId,String permissionId,String revision,String conditionDocument,List<AttributeView> attributes,String grantLimitsDocument,String resourceType,String fieldRulesDocument,java.util.Set<String> readableFields,java.util.Set<String> writableFields,java.util.Map<String,String> fieldLabels){this(roleId,permissionId,revision,conditionDocument,attributes,grantLimitsDocument,resourceType,fieldRulesDocument,readableFields,writableFields,fieldLabels,false);}
        public View(String roleId,String permissionId,String revision,String conditionDocument,List<AttributeView> attributes,String grantLimitsDocument,String resourceType,String fieldRulesDocument,java.util.Set<String> readableFields,java.util.Set<String> writableFields){this(roleId,permissionId,revision,conditionDocument,attributes,grantLimitsDocument,resourceType,fieldRulesDocument,readableFields,writableFields,java.util.Map.of());}
        public View(String roleId,String permissionId,String revision,String conditionDocument,List<AttributeView> attributes,String grantLimitsDocument,String resourceType){this(roleId,permissionId,revision,conditionDocument,attributes,grantLimitsDocument,resourceType,null,java.util.Set.of(),java.util.Set.of());}
        public View(String roleId,String permissionId,String revision,String conditionDocument,List<AttributeView> attributes){this(roleId,permissionId,revision,conditionDocument,attributes,null,null);}
    }
    record BatchResult(List<View> grants,List<String> removedPermissionIds) {}
    /** Read-only containment proof of existing source predicates within the current issuer's policy bounds. */
    default void verifyExistingNavigationGrants(long roleId, java.util.List<Long> permissionIds) {
        throw new UnsupportedOperationException("Navigation source proof not configured");
    }
    BatchResult writeBatch(long roleId,GrantConditionBatchCommand command);
    /** Compose with explicit navigation changes in one writable repeatable-read transaction. */
    default BatchResult writeBatchInTransaction(long roleId,GrantConditionBatchCommand command) {
        throw new UnsupportedOperationException("Atomic navigation composition not configured");
    }
    View read(long roleId,long permissionId);
    View write(long roleId,long permissionId,GrantConditionCommand command);
}
