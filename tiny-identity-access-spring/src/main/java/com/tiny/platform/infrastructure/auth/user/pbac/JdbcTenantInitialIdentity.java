package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.identityaccess.application.port.TenantInitialIdentity;
import java.sql.Statement;
import java.util.Map;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** No legacy credential/profile bridge or role replacement; all inserts share the onboarding commit. */
@Component
public final class JdbcTenantInitialIdentity implements TenantInitialIdentity {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    public JdbcTenantInitialIdentity(DataSource source,ObjectMapper mapper){jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.mapper=mapper;}
    @Override public Result initialize(Command command,Authority authority){
        Objects.requireNonNull(command);Objects.requireNonNull(authority);
        if(!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),TransactionDefinition.ISOLATION_REPEATABLE_READ))
            throw new IllegalStateException("Native initial identity requires owning repeatable-read transaction");
        if(command.tenantId()<=0 || command.initialRoleId()<=0 || command.issuerId()<=0
            || command.username()==null || !command.username().matches("[A-Za-z0-9_.@-]{3,50}")
            || command.encodedCredential()==null || command.encodedCredential().length()>512
            || !command.encodedCredential().matches("(?:\\{bcrypt\\})?\\$2[aby]\\$(?:1[0-9]|2[0-9]|3[01])\\$[./A-Za-z0-9]{53}"))
            throw new IllegalArgumentException("Explicit new identity and salted native credential required");
        optional(command.nickname(),100);optional(command.email(),100);optional(command.phone(),20);
        var tenants=jdbc.queryForList("SELECT id FROM tenant WHERE id=? AND lifecycle_status='ACTIVE' AND deleted_at IS NULL FOR UPDATE",command.tenantId());
        var roles=jdbc.queryForList("SELECT id FROM role WHERE id=? AND tenant_id=? AND enabled=TRUE FOR SHARE",command.initialRoleId(),command.tenantId());
        if(tenants.size()!=1 || roles.size()!=1 || !jdbc.queryForList("SELECT id FROM tenant_user WHERE tenant_id=? FOR UPDATE",command.tenantId()).isEmpty())
            throw new AccessDeniedException("Empty new tenant and exact native initial role required");
        if(!jdbc.queryForList("SELECT id FROM `user` WHERE username=? OR user_code=? FOR UPDATE",command.username(),command.username()).isEmpty())
            throw new AccessDeniedException("Initial identity already exists");
        authority.validate();
        long user=insert("INSERT INTO `user`(user_code,username,enabled,account_non_expired,account_non_locked,credentials_non_expired,failed_login_count) VALUES(?,?,TRUE,TRUE,TRUE,TRUE,0)",
            command.username(),command.username());
        jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,tenant_id,display_name,email,phone,revision) VALUES(?,'TENANT',?,?,?,?,1)",
            user,command.tenantId(),command.nickname(),command.email(),command.phone());
        jdbc.update("INSERT INTO tenant_user(tenant_id,user_id,status,is_default,joined_at,last_activated_at) VALUES(?,?,'ACTIVE',TRUE,UTC_TIMESTAMP(),UTC_TIMESTAMP(6))",command.tenantId(),user);
        long assignment=insert("INSERT INTO role_assignment(principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,granted_by,granted_at) VALUES('USER',?,?,?,'TENANT',?,'ACTIVE',UTC_TIMESTAMP(),?,UTC_TIMESTAMP(6))",
            user,command.initialRoleId(),command.tenantId(),command.tenantId(),command.issuerId());
        long credential=insert("INSERT INTO user_auth_credential(user_id,authentication_provider,authentication_type,authentication_configuration,realm_type,realm_scope_id,credential_generation) VALUES(?,'LOCAL','PASSWORD',?,'GLOBAL',NULL,1)",user,mapper.writeValueAsString(Map.of("password",command.encodedCredential())));
        TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly){authority.validate();}
        });
        return new Result(user,assignment);
    }
    private long insert(String sql,Object...arguments){
        var keys=new GeneratedKeyHolder();
        if(jdbc.update(connection->{var statement=connection.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS);for(int i=0;i<arguments.length;i++)statement.setObject(i+1,arguments[i]);return statement;},keys)!=1
            || keys.getKey()==null)throw new IllegalStateException("Native identity persistence failed");
        return keys.getKey().longValue();
    }
    private static void optional(String value,int limit){if(value!=null && (value.length()>limit || !value.equals(value.strip())))throw new IllegalArgumentException("Bounded identity field required");}
}
