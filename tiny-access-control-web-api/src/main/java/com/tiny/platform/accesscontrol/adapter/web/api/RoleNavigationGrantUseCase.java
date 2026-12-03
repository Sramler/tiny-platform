package com.tiny.platform.accesscontrol.adapter.web.api;

import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Node;
import java.util.*;

/** Role presentation governance contract. Implementations authorize in the mutation transaction. */
public interface RoleNavigationGrantUseCase {
    Snapshot read(long roleId);
    Snapshot change(long roleId, Command command);
    record Snapshot(String revision, String catalogRevision, List<Node> nodes, Set<String> selectedKeys, List<String> businessPermissionIds, String businessRevision, List<String> standalonePermissionIds) {
        public Snapshot(String revision,String catalogRevision,List<Node> nodes,Set<String> selectedKeys) {this(revision,catalogRevision,nodes,selectedKeys,List.of(),null);}
        public Snapshot(String revision,String catalogRevision,List<Node> nodes,Set<String> selectedKeys,List<String> businessPermissionIds,String businessRevision) {
            this(revision,catalogRevision,nodes,selectedKeys,businessPermissionIds,businessRevision,List.of());
        }
        public Snapshot { nodes = List.copyOf(nodes); selectedKeys = Set.copyOf(selectedKeys); businessPermissionIds=List.copyOf(businessPermissionIds); standalonePermissionIds=List.copyOf(standalonePermissionIds); }
    }
    record SharedScope(String nodeKey,int group,Set<Long> permissionIds,boolean replaceDifferentConditions) {
        public SharedScope(String nodeKey,int group,Set<Long> permissionIds){this(nodeKey,group,permissionIds,false);}
        public SharedScope {
            if(nodeKey==null || group<0 || permissionIds==null || permissionIds.size()<2 || permissionIds.size()>512 || permissionIds.stream().anyMatch(id->id==null||id<=0))throw new IllegalArgumentException("Explicit shared function range required");
            permissionIds=Set.copyOf(permissionIds);
        }
    }
    public record Command(UUID commandId,String expectedRevision,String catalogRevision,Set<String> addKeys,Set<String> removeKeys,
            List<com.tiny.platform.identityaccess.application.dto.role.GrantConditionBatchCommand.Addition> businessConditions, List<Long> removeBusinessPermissionIds, Set<Long> explicitBusinessPermissionIds, String expectedBusinessRevision,List<SharedScope> sharedScopes) {
        public Command(UUID commandId,String expectedRevision,String catalogRevision,Set<String> addKeys,Set<String> removeKeys,List<com.tiny.platform.identityaccess.application.dto.role.GrantConditionBatchCommand.Addition> businessConditions,List<Long> removeBusinessPermissionIds,Set<Long> explicitBusinessPermissionIds,String expectedBusinessRevision){this(commandId,expectedRevision,catalogRevision,addKeys,removeKeys,businessConditions,removeBusinessPermissionIds,explicitBusinessPermissionIds,expectedBusinessRevision,List.of());}
        public Command(UUID commandId,String expectedRevision,String catalogRevision,Set<String> addKeys,Set<String> removeKeys) {
            this(commandId,expectedRevision,catalogRevision,addKeys,removeKeys,List.of(),List.of(),Set.of(),null);
        }
        public Command(UUID commandId,String expectedRevision,String catalogRevision,Set<String> addKeys,Set<String> removeKeys,
                List<com.tiny.platform.identityaccess.application.dto.role.GrantConditionBatchCommand.Addition> businessConditions) {
            this(commandId,expectedRevision,catalogRevision,addKeys,removeKeys,businessConditions,List.of(),Set.of(),null);
        }
        public Command(UUID commandId,String expectedRevision,String catalogRevision,Set<String> addKeys,Set<String> removeKeys,
                List<com.tiny.platform.identityaccess.application.dto.role.GrantConditionBatchCommand.Addition> businessConditions,List<Long> removeBusinessPermissionIds) {
            this(commandId,expectedRevision,catalogRevision,addKeys,removeKeys,businessConditions,removeBusinessPermissionIds,Set.of(),null);
        }
        public Command {
            sharedScopes=sharedScopes==null?List.of():List.copyOf(sharedScopes);
            if(!sharedScopes.isEmpty() && (businessConditions==null || businessConditions.isEmpty()))throw new IllegalArgumentException("Shared scopes require source changes");
            if(sharedScopes.size()>512)throw new IllegalArgumentException("Shared scope budget exceeded");
            Objects.requireNonNull(commandId,"Command ID required");
            if(expectedRevision==null || !expectedRevision.matches("[0-9]{1,19}") || catalogRevision==null || !catalogRevision.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("Current navigation revisions required");
            if(addKeys==null || removeKeys==null || addKeys.size()+removeKeys.size()>10000 || addKeys.stream().anyMatch(removeKeys::contains))
                throw new IllegalArgumentException("Disjoint explicit navigation changes required");
            addKeys=Set.copyOf(addKeys);removeKeys=Set.copyOf(removeKeys);
            businessConditions=businessConditions==null?List.of():List.copyOf(businessConditions);
            removeBusinessPermissionIds=removeBusinessPermissionIds==null?List.of():List.copyOf(removeBusinessPermissionIds);
            explicitBusinessPermissionIds=explicitBusinessPermissionIds==null?Set.of():Set.copyOf(explicitBusinessPermissionIds);
            var removedBusiness=new HashSet<>(removeBusinessPermissionIds);
            if(explicitBusinessPermissionIds.size()>10000 || explicitBusinessPermissionIds.stream().anyMatch(id->id<=0 || removedBusiness.contains(id)))
                throw new IllegalArgumentException("Explicit business selections must be positive and disjoint from revocations");
            if(expectedBusinessRevision!=null && !expectedBusinessRevision.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("Current business revision required");
            if(!businessConditions.isEmpty() || !removeBusinessPermissionIds.isEmpty()) {
                if(expectedBusinessRevision==null)throw new IllegalArgumentException("Current business revision required for business changes");
                new com.tiny.platform.identityaccess.application.dto.role.GrantConditionBatchCommand(commandId,businessConditions,removeBusinessPermissionIds);
            }
        }
    }
}
