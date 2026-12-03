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

/** Forward account-credential migration, executed in the Liquibase transaction before web admission. */
public final class AccountPasswordMigration implements CustomTaskChange {
    private static final PolicyReleaseCodec CODEC=new PolicyReleaseCodec();
    public static Condition accountRealm(Condition c) {
        if(c instanceof Equal e && e.attribute().equals((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"credentialRealm"))) && e.expected() instanceof Text t) {
            if(t.value().equals("PLATFORM")||t.value().matches("TENANT:[1-9][0-9]*"))return new Equal(e.attribute(),new Text("GLOBAL"));
            return c;
        }
        if(c instanceof All a)return new All(a.conditions().stream().map(AccountPasswordMigration::accountRealm).distinct().toList());
        if(c instanceof Any a)return new Any(a.conditions().stream().map(AccountPasswordMigration::accountRealm).distinct().toList());
        if(c instanceof Not n){Condition converted=accountRealm(n.condition());if(!converted.equals(n.condition()))throw new IllegalStateException("Negated scoped credential requires explicit review");return c;}
        return c;
    }
    @Override public void execute(Database database)throws CustomChangeException {
        try {
            Connection c=((JdbcConnection)database.getConnection()).getUnderlyingConnection();
            if(c.getAutoCommit())throw new IllegalStateException("Transactional migration required");
            check(c,"SELECT COUNT(*) FROM (SELECT user_id FROM user_auth_credential WHERE authentication_type='PASSWORD' GROUP BY user_id HAVING COUNT(*)>1) x",0);
            check(c,"SELECT COUNT(*) FROM user_auth_credential c WHERE authentication_type='PASSWORD' AND (authentication_provider<>'LOCAL' OR NOT EXISTS(SELECT 1 FROM user_auth_scope_policy p WHERE p.credential_id=c.id AND p.is_method_enabled=TRUE) OR EXISTS(SELECT 1 FROM user_auth_scope_policy p WHERE p.credential_id=c.id AND p.is_method_enabled=FALSE))",0);
            try(var s=c.prepareStatement("INSERT INTO account_password_migration_receipt(credential_id,user_id,previous_realm,previous_generation,material_sha256) SELECT id,user_id,realm_key,credential_generation,SHA2(authentication_configuration,256) FROM user_auth_credential WHERE authentication_type='PASSWORD'")){s.executeUpdate();}
            try(var s=c.prepareStatement("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE");var r=s.executeQuery()) {
                // Epoch zero is the schema's unpublished head, not a dangling release.
                if(r.next() && r.getLong(1)!=0)migratePolicy(c,r.getLong(1));
            }
            try(var s=c.prepareStatement("SELECT g.role_permission_id,g.condition_document FROM pbac_grant_condition g JOIN role_permission rp ON rp.id=g.role_permission_id JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code LIKE '%self:%' OR p.permission_code IN ('platform:user:create','system:user:provision','system:user:credential:read','system:user:credential:replace') FOR UPDATE");var r=s.executeQuery()){
                while(r.next()){
                    Condition before=CODEC.decodeCondition(r.getString(2).getBytes(StandardCharsets.UTF_8)),after=accountRealm(before);
                    if(!before.equals(after))try(var w=c.prepareStatement("UPDATE pbac_grant_condition SET condition_document=?,revision=revision+1 WHERE role_permission_id=?")){w.setString(1,new String(CODEC.encodeCondition(after),StandardCharsets.UTF_8));w.setLong(2,r.getLong(1));w.executeUpdate();}
                }
            }
            try(var s=c.createStatement()){
                s.executeUpdate("UPDATE user_token_security_state t JOIN user_auth_credential c ON c.user_id=t.user_id SET t.token_version=t.token_version+1,t.token_not_before=UTC_TIMESTAMP(6),t.reason='ACCOUNT_PASSWORD_MIGRATION' WHERE c.authentication_type='PASSWORD' AND c.realm_key<>'GLOBAL'");
                s.executeUpdate("UPDATE user_auth_credential SET realm_type='GLOBAL',realm_scope_id=NULL,credential_generation=credential_generation+1,updated_at=CURRENT_TIMESTAMP WHERE authentication_type='PASSWORD' AND realm_key<>'GLOBAL'");
                s.executeUpdate("DELETE p FROM user_auth_scope_policy p JOIN user_auth_credential c ON c.id=p.credential_id WHERE c.authentication_type='PASSWORD'");
            }
            check(c,"SELECT COUNT(*) FROM account_password_migration_receipt r JOIN user_auth_credential c ON c.id=r.credential_id WHERE r.material_sha256<>SHA2(c.authentication_configuration,256)",0);
        }catch(Exception failure){throw new CustomChangeException("Account password migration refused; credential contents suppressed",failure);}
    }
    private static void migratePolicy(Connection c,long epoch)throws Exception {
        PolicyRelease original;String digest;
        try(var s=c.prepareStatement("SELECT document,digest FROM pbac_policy_release WHERE epoch=?")){s.setLong(1,epoch);try(var r=s.executeQuery()){if(!r.next())throw new IllegalStateException("Policy absent");byte[] data=r.getBytes(1);digest=r.getString(2);if(!digest.equals(sha(data)))throw new IllegalStateException("Policy digest mismatch");original=CODEC.decode(data);}}
        var policies=original.policies().stream().map(p->p.resourceType().equals(("native-identity"))?new Policy(p.id(),p.scope(),p.action(),p.resourceType(),p.effect(),accountRealm(p.condition()),p.obligations()):p).toList();
        if(policies.equals(original.policies()))return;
        var candidate=new PolicyRelease(epoch+1,policies,original.platformConstraints());
        candidate.compile(FrozenOperationConfiguration.registry(),Set.of());
        byte[] document=CODEC.encode(candidate);
        try(var s=c.prepareStatement("INSERT INTO pbac_policy_release(epoch,document,digest,actor_id) VALUES(?,?,?,'migration:437-account-password')")){s.setLong(1,epoch+1);s.setBytes(2,document);s.setString(3,sha(document));s.executeUpdate();}
        try(var s=c.prepareStatement("UPDATE pbac_policy_head SET epoch=? WHERE id=1 AND epoch=?")){s.setLong(1,epoch+1);s.setLong(2,epoch);if(s.executeUpdate()!=1)throw new IllegalStateException("Policy head drift");}
    }
    private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    private static void check(Connection c,String sql,long expected)throws Exception{try(var s=c.createStatement();var r=s.executeQuery(sql)){if(!r.next()||r.getLong(1)!=expected)throw new IllegalStateException("Account password precondition or preservation check failed");}}
    @Override public String getConfirmationMessage(){return "Account passwords unified; configuration hashes preserved";}
    @Override public void setUp(){}
    @Override public void setFileOpener(ResourceAccessor accessor){}
    @Override public ValidationErrors validate(Database database){return new ValidationErrors();}
}
