package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import java.sql.*;
import java.security.MessageDigest;
import java.util.*;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.*;
import liquibase.resource.ResourceAccessor;

/** Forward conversion of the reviewed legacy subject ceiling; current role sources remain mandatory. */
public final class RoleBasedPresentationPolicyMigration implements CustomTaskChange {
    private static final PolicyReleaseCodec CODEC=new PolicyReleaseCodec();
    private static final Map<String,String> ACTIONS=Map.of("platform:user:read","platform-user",
        "platform:tenant:list","platform-tenant","platform:tenant:view","platform-tenant",
        "platform:tenant:user:list","platform-tenant-user","platform:tenant:user:view","platform-tenant-user");
    static Policy convert(Policy policy) {
        if(!ACTIONS.containsKey(policy.action()) || policy.effect()!=Effect.ALLOW
                || !policy.id().startsWith("human-finite-source-"))return policy;
        if(!new Scope(ScopeKind.PLATFORM,"platform").equals(policy.scope())
                || !ACTIONS.get(policy.action()).equals(policy.resourceType())
                || !(policy.condition() instanceof All all) || all.conditions().size()!=2
                || !(all.conditions().getFirst() instanceof Any subjects) || subjects.conditions().isEmpty()
                || subjects.conditions().stream().anyMatch(c->!(c instanceof Equal e)
                    || !new Attribute(Namespace.SUBJECT,"id").equals(e.attribute())
                    || !(e.expected() instanceof Text text) || !text.value().matches("[1-9][0-9]*")))
            throw new IllegalStateException("Legacy presentation policy shape changed; explicit review required");
        return new Policy(policy.id(),policy.scope(),policy.action(),policy.resourceType(),policy.effect(),all.conditions().get(1),policy.obligations());
    }
    @Override public void execute(Database database)throws CustomChangeException {
        try {
            Connection c=((JdbcConnection)database.getConnection()).getUnderlyingConnection();
            if(c.getAutoCommit())throw new IllegalStateException("Transactional migration required");
            long epoch;
            try(var s=c.createStatement();var r=s.executeQuery("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE")) {
                if(!r.next())throw new IllegalStateException("Missing policy head");epoch=r.getLong(1);
            }
            if(epoch==0)return; // Fresh installations have no converted legacy release.
            PolicyRelease original;String previous;
            try(var s=c.prepareStatement("SELECT document,digest FROM pbac_policy_release WHERE epoch=?")) {
                s.setLong(1,epoch);try(var r=s.executeQuery()) {
                    if(!r.next())throw new IllegalStateException("Missing release");byte[] bytes=r.getBytes(1);previous=r.getString(2);
                    if(!sha(bytes).equals(previous))throw new IllegalStateException("Policy digest drift");original=CODEC.decode(bytes);
                }
            }
            var policies=new ArrayList<Policy>();var changed=new HashSet<String>();
            for(var policy:original.policies()) {
                Policy next=convert(policy);policies.add(next);
                if(next!=policy && !changed.add(policy.action()))throw new IllegalStateException("Ambiguous legacy policy");
            }
            if(changed.isEmpty())return;
            if(!changed.equals(ACTIONS.keySet()))throw new IllegalStateException("Incomplete reviewed presentation policy baseline");
            var candidate=new PolicyRelease(epoch+1,policies,original.platformConstraints());
            candidate.compile(FrozenOperationConfiguration.registry(),Set.of());
            byte[] document=CODEC.encode(candidate);String digest=sha(document);
            try(var s=c.prepareStatement("INSERT INTO pbac_policy_release(epoch,document,digest,actor_id) VALUES(?,?,?,'migration:444-role-navigation')")) {
                s.setLong(1,epoch+1);s.setBytes(2,document);s.setString(3,digest);s.executeUpdate();
            }
            try(var s=c.prepareStatement("UPDATE pbac_policy_head SET epoch=? WHERE id=1 AND epoch=?")) {
                s.setLong(1,epoch+1);s.setLong(2,epoch);if(s.executeUpdate()!=1)throw new IllegalStateException("Policy head changed");
            }
            try(var s=c.prepareStatement("INSERT INTO pbac_navigation_policy_upgrade(id,base_epoch,result_epoch,base_digest,result_digest,changed_actions) VALUES(1,?,?,?,?,?)")) {
                s.setLong(1,epoch);s.setLong(2,epoch+1);s.setString(3,previous);s.setString(4,digest);s.setString(5,String.join(",",new TreeSet<>(changed)));s.executeUpdate();
            }
        }catch(Exception e){throw new CustomChangeException("Role navigation policy migration refused",e);}
    }
    private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    @Override public String getConfirmationMessage(){return "Five presentation business policies use current role sources; resource conditions and denies preserved";}
    @Override public void setUp(){}
    @Override public void setFileOpener(ResourceAccessor accessor){}
    @Override public ValidationErrors validate(Database database){return new ValidationErrors();}
}
