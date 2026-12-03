package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.*;
import liquibase.resource.ResourceAccessor;
import java.sql.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Explicit forward migration of receipt-owned reviewer sources; no role assignment or authentication changes. */
public final class PlatformGovernanceReviewerMigration implements CustomTaskChange {
    private static final PolicyReleaseCodec CODEC=new PolicyReleaseCodec();
    private static final Map<String,String> ACTIONS=Map.of(
        "platform:role:approval:list","role-assignment-request-queue",
        "platform:role:approval:approve","role-assignment-request",
        "platform:role:approval:reject","role-assignment-request",
        "platform:role:delegation:grant","role",
        "platform:role:delegation:revoke","role");
    public static Condition condition(String action) {
        return action.endsWith(":list")?PlatformGovernanceReviewConditions.independent():PlatformGovernanceReviewConditions.write();
    }
    @Override public void execute(Database database)throws CustomChangeException {
        try {
            Connection c=((JdbcConnection)database.getConnection()).getUnderlyingConnection();
            if(c.getAutoCommit())throw new IllegalStateException("Transactional migration required");
            var owners=new ArrayList<long[]>();
            try(var s=c.createStatement();var r=s.executeQuery("SELECT i.role_id,i.reviewer_id FROM pbac_role_reviewer_initialization i JOIN role r ON r.id=i.role_id WHERE r.code='ROLE_PLATFORM_GOVERNANCE_REVIEWER' AND r.builtin=TRUE AND r.role_level='PLATFORM' AND r.tenant_id IS NULL FOR UPDATE")) {
                while(r.next())owners.add(new long[]{r.getLong(1),r.getLong(2)});
            }
            if(owners.isEmpty())return;
            long epoch;try(var s=c.createStatement();var r=s.executeQuery("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE")){if(!r.next())throw new IllegalStateException("Missing active policy");epoch=r.getLong(1);}
            PolicyRelease original;String previous;
            try(var s=c.prepareStatement("SELECT document,digest FROM pbac_policy_release WHERE epoch=?")){s.setLong(1,epoch);try(var r=s.executeQuery()){if(!r.next())throw new IllegalStateException("Missing policy");byte[] bytes=r.getBytes(1);previous=r.getString(2);if(!sha(bytes).equals(previous))throw new IllegalStateException("Policy digest drift");original=CODEC.decode(bytes);}}
            var policies=new ArrayList<>(original.policies());
            for(var owner:owners) {
                long role=owner[0],reviewer=owner[1];
                for(var entry:ACTIONS.entrySet()) {
                    String action=entry.getKey(),id="initial-role-reviewer-"+reviewer+"-"+action;
                    Condition condition=condition(action);
                    var matches=policies.stream().filter(p->p.id().equals(id)).toList();
                    boolean added=action.equals("platform:role:delegation:revoke");
                    if(!added && (matches.size()!=1 || matches.getFirst().effect()!=Effect.ALLOW))throw new IllegalStateException("Reviewer baseline drift");
                    if(added && !matches.isEmpty())throw new IllegalStateException("Unexpected existing revoke policy");
                    policies.removeAll(matches);
                    policies.add(new Policy(id,new Scope(ScopeKind.PLATFORM,"platform"),action,entry.getValue(),Effect.ALLOW,condition,Set.of()));
                    long source;
                    if(added) {
                        try(var s=c.prepareStatement("INSERT INTO role_permission(role_id,permission_id,tenant_id) SELECT ?,id,NULL FROM permission WHERE permission_code=? AND tenant_id IS NULL AND enabled=TRUE",Statement.RETURN_GENERATED_KEYS)){
                            s.setLong(1,role);s.setString(2,action);if(s.executeUpdate()!=1)throw new IllegalStateException("Revoke action missing or ambiguous");try(var r=s.getGeneratedKeys()){if(!r.next())throw new IllegalStateException("Missing source key");source=r.getLong(1);}}
                        try(var s=c.prepareStatement("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,?,1)")){s.setLong(1,source);s.setString(2,new String(CODEC.encodeCondition(condition),StandardCharsets.UTF_8));s.executeUpdate();}
                    } else {
                        try(var s=c.prepareStatement("SELECT g.role_permission_id FROM pbac_grant_condition g JOIN role_permission rp ON rp.id=g.role_permission_id JOIN permission p ON p.id=rp.permission_id WHERE rp.role_id=? AND p.permission_code=? AND rp.tenant_id IS NULL FOR UPDATE")) {s.setLong(1,role);s.setString(2,action);try(var r=s.executeQuery()){if(!r.next())throw new IllegalStateException("Source absent");source=r.getLong(1);if(r.next())throw new IllegalStateException("Ambiguous source");}}
                        try(var s=c.prepareStatement("UPDATE pbac_grant_condition SET condition_document=?,revision=revision+1 WHERE role_permission_id=?")){s.setString(1,new String(CODEC.encodeCondition(condition),StandardCharsets.UTF_8));s.setLong(2,source);if(s.executeUpdate()!=1)throw new IllegalStateException("Source drift");}
                    }
                }
            }
            var candidate=new PolicyRelease(epoch+1,policies,original.platformConstraints());
            candidate.compile(FrozenOperationConfiguration.registry(),Set.of());
            byte[] document=CODEC.encode(candidate);String digest=sha(document);
            try(var s=c.prepareStatement("INSERT INTO pbac_policy_release(epoch,document,digest,actor_id) VALUES(?,?,?,'migration:441-general-governance-reviewer')")){s.setLong(1,epoch+1);s.setBytes(2,document);s.setString(3,digest);s.executeUpdate();}
            try(var s=c.prepareStatement("UPDATE pbac_policy_head SET epoch=? WHERE id=1 AND epoch=?")){s.setLong(1,epoch+1);s.setLong(2,epoch);if(s.executeUpdate()!=1)throw new IllegalStateException("Head drift");}
            for(var owner:owners)try(var s=c.prepareStatement("INSERT INTO pbac_governance_reviewer_upgrade(role_id,base_epoch,result_epoch,base_digest,result_digest) VALUES(?,?,?,?,?)")){s.setLong(1,owner[0]);s.setLong(2,epoch);s.setLong(3,epoch+1);s.setString(4,previous);s.setString(5,digest);s.executeUpdate();}
        }catch(Exception e){throw new CustomChangeException("General governance reviewer migration refused",e);}
    }
    private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    @Override public String getConfirmationMessage(){return "Reviewer sources generalized with independent approval and current PBAC fences";}
    @Override public void setUp(){}
    @Override public void setFileOpener(ResourceAccessor accessor){}
    @Override public ValidationErrors validate(Database database){return new ValidationErrors();}
}
