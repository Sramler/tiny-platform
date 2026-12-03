package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentEffects;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.sql.ResultSet;
import java.lang.reflect.Proxy;
import java.security.MessageDigest;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;

class JdbcRoleAssignmentEffectsTest {
    private static final Scope SCOPE=new Scope(ScopeKind.PLATFORM,"platform");
    private static final String ACTION="access:user:read";
    private final PolicyRelease release=new PolicyRelease(14,List.of(),List.of());
    private final OperationRegistry registry=new OperationRegistry(List.of(new OperationRegistry.Operation(ACTION,"user",Set.of("user.read"),new AttributeSchema(Map.of(new Attribute(Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT,new Attribute(Namespace.RESOURCE,"owner"),AttributeSchema.Type.TEXT)))));
    @BeforeEach void begin(){TransactionSynchronizationManager.setActualTransactionActive(true);}
    @AfterEach void end(){TransactionSynchronizationManager.clear();}
    @Test void digestIsStableButSourceRevisionDriftInvalidatesConfirmation(){var jdbc=new FakeJdbc();var first=JdbcRoleAssignmentEffects.assess(jdbc,registry,release,8,SCOPE,List.of(1L));assertTrue(first.canConfirm());assertEquals(RoleAssignmentEffects.Status.AVAILABLE,first.entries().getFirst().status());assertEquals(first.digest(),JdbcRoleAssignmentEffects.assess(jdbc,registry,release,8,SCOPE,List.of(1L)).digest());jdbc.revision=2;var next=JdbcRoleAssignmentEffects.assess(jdbc,registry,release,8,SCOPE,List.of(1L));assertNotEquals(first.digest(),next.digest());assertThrows(RoleAssignmentEffects.ReviewRequired.class,()->RoleAssignmentEffects.requireConfirmed(next,first.digest()));}
    @Test void oneBlockedRecipientCannotHideBehindAnother(){var report=JdbcRoleAssignmentEffects.assessBatch(new FakeJdbc(),registry,release,SCOPE,Map.of(8L,List.of(1L),9L,List.of(1L)));assertFalse(report.canConfirm());assertThrows(RoleAssignmentEffects.ReviewRequired.class,()->RoleAssignmentEffects.requireConfirmed(report,report.digest()));}
    @Test void cyclicInheritanceIsRejected(){var jdbc=new FakeJdbc();jdbc.cycle=true;assertThrows(IllegalStateException.class,()->JdbcRoleAssignmentEffects.assess(jdbc,registry,release,8,SCOPE,List.of(1L)));}
    @Test void missingProfileAndDeletedUserAreRejected(){var jdbc=new FakeJdbc();jdbc.profile=false;assertThrows(IllegalStateException.class,()->JdbcRoleAssignmentEffects.assess(jdbc,registry,release,8,SCOPE,List.of(1L)));jdbc.profile=true;jdbc.deleted=true;assertThrows(IllegalStateException.class,()->JdbcRoleAssignmentEffects.assess(jdbc,registry,release,8,SCOPE,List.of(1L)));}
    @Test void noBusinessBindingsAreNotReportedAsUsable(){var jdbc=new FakeJdbc();jdbc.binding=false;assertFalse(JdbcRoleAssignmentEffects.assess(jdbc,registry,release,8,SCOPE,List.of(1L)).canConfirm());}
    @Test void emptyRequestedRoleCannotHideBehindUsableRole(){var report=JdbcRoleAssignmentEffects.assess(new FakeJdbc(),registry,release,8,SCOPE,List.of(1L,2L));assertFalse(report.canConfirm());assertThrows(RoleAssignmentEffects.ReviewRequired.class,()->RoleAssignmentEffects.requireConfirmed(report,report.digest()));}
    @Test void activeProofWithoutRuntimeOperationIsUnregisteredRatherThanUnactivated(){var report=JdbcRoleAssignmentEffects.assess(new FakeJdbc(),new OperationRegistry(List.of()),release,8,SCOPE,List.of(1L));assertEquals(RoleAssignmentEffects.Status.UNREGISTERED,report.entries().getFirst().status());assertFalse(report.canConfirm());}
    @Test void cumulativeEvidenceIsBoundedEvenWhenEachQueryIsWithinLimit(){var jdbc=new FakeJdbc();jdbc.bindingCopies=9000;assertThrows(IllegalStateException.class,()->JdbcRoleAssignmentEffects.assessBatch(jdbc,registry,release,SCOPE,Map.of(8L,List.of(1L),9L,List.of(1L))));}
    @Test void unknownAndMistypedSourceFactsAreInvalidNotConditional(){for(Condition condition:List.of(new Equal(new Attribute(Namespace.RESOURCE,"missing"),new Text("x")),new Equal(new Attribute(Namespace.RESOURCE,"owner"),new Flag(true)))){var jdbc=new FakeJdbc();jdbc.sourceCondition=condition;var report=JdbcRoleAssignmentEffects.assess(jdbc,registry,release,8,SCOPE,List.of(1L));assertEquals(RoleAssignmentEffects.Status.INVALID_SOURCE,report.entries().getFirst().status());assertFalse(report.canConfirm());}}
    @Test void legacyRestrictionSchemaIsValidatedButMissingKnownObjectRemainsConditional(){var jdbc=new FakeJdbc();jdbc.restrictionCondition=new Equal(new Attribute(Namespace.RESOURCE,"unknown"),new Text("x"));assertEquals(RoleAssignmentEffects.Status.INVALID_SOURCE,JdbcRoleAssignmentEffects.assess(jdbc,registry,release,8,SCOPE,List.of(1L)).entries().getFirst().status());jdbc.restrictionCondition=new Equal(new Attribute(Namespace.RESOURCE,"owner"),new Text("8"));assertEquals(RoleAssignmentEffects.Status.CONDITIONAL,JdbcRoleAssignmentEffects.assess(jdbc,registry,release,8,SCOPE,List.of(1L)).entries().getFirst().status());}
    @Test void changingOrRemovingExpiryInvalidatesTheAcknowledgedReport() {
        var jdbc=new FakeJdbc();var end=java.time.Instant.parse("2026-11-10T00:30:00Z");
        var first=JdbcRoleAssignmentEffects.assess(jdbc,registry,release,8,SCOPE,List.of(1L),end);
        assertEquals(end,first.requestedEndTime());
        assertEquals(first.digest(),JdbcRoleAssignmentEffects.assess(jdbc,registry,release,8,SCOPE,List.of(1L),end).digest());
        for(var changed:List.of(JdbcRoleAssignmentEffects.assess(jdbc,registry,release,8,SCOPE,List.of(1L),end.plusSeconds(1)),
                JdbcRoleAssignmentEffects.assess(jdbc,registry,release,8,SCOPE,List.of(1L)))) {
            assertNotEquals(first.digest(),changed.digest());
            assertThrows(RoleAssignmentEffects.ReviewRequired.class,()->RoleAssignmentEffects.requireConfirmed(changed,first.digest()));
        }
    }
    private static final class FakeJdbc extends JdbcTemplate {
        Condition sourceCondition=new Constant(true);Condition restrictionCondition=new Equal(new Attribute(Namespace.SUBJECT,"id"),new Text("8"));
        int revision=1,bindingCopies=1;boolean cycle=false,profile=true,deleted=false,binding=true;
        @Override public List<Map<String,Object>> queryForList(String sql,Object... args) {
            if(sql.contains("FROM pbac_policy_head"))return List.of(Map.of("epoch",14L));
            if(sql.contains("FROM role WHERE")){assertTrue(sql.contains("id=?"));return List.of(Map.of("id",(Long)args[0],"enabled",true,"role_level","PLATFORM"));}
            if(sql.contains("FROM role_hierarchy")){assertTrue(sql.contains("child_role_id=?"));return cycle?List.of(Map.of("id",3L,"child_role_id",1L,"parent_role_id",1L)):List.of();}
            if(sql.contains("FROM `user`")){var row=new HashMap<String,Object>(Map.of("id",(Long)args[0],"enabled",true,"account_non_expired",true,"account_non_locked",true,"credentials_non_expired",true));if(deleted)row.put("deleted_at","deleted");return List.of(row);}
            if(sql.contains("FROM platform_user_profile"))return profile?List.of(Map.of("user_id",(Long)args[0],"status","ACTIVE")):List.of();
            if(sql.contains("FROM role_permission rp"))return binding && ((Long)args[0])==1L?Collections.nCopies(bindingCopies,Map.of("id",10L,"permission_code",ACTION,"permission_enabled",true)):List.of();
            if(sql.contains("FROM pbac_grant_condition"))return List.of(Map.of("revision",revision));
            return List.of();
        }
        @Override @SuppressWarnings("unchecked") public <T> T query(String sql,ResultSetExtractor<T> extractor,Object... args) {
            var codec=new PolicyReleaseCodec();var condition=sourceCondition;
            var proof=new SourceAuthorization("review",SCOPE,ACTION,"user",List.of(new Policy("subject",SCOPE,ACTION,"user",Effect.ALLOW,restrictionCondition,Set.of())));
            String conditionJson=new String(codec.encodeCondition(condition),StandardCharsets.UTF_8),proofJson=new String(codec.encodeSourceAuthorization(proof),StandardCharsets.UTF_8);
            var row=new HashMap<String,Object>();
            row.put("role_permission_id",10L);row.put("condition_document",conditionJson);row.put("authorization_document",proofJson);
            for(String column:List.of("revision","condition_revision"))row.put(column,(long)revision);
            for(String column:List.of("binding_generation","current_binding_generation","condition_generation","current_condition_generation"))row.put(column,1L);
            row.put("scope_kind","PLATFORM");row.put("scope_id","platform");row.put("action",ACTION);row.put("permission_code",ACTION);row.put("resource_type","user");row.put("receipt_id","review");
            try {
                row.put("condition_sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(conditionJson.getBytes(StandardCharsets.UTF_8))));
                row.put("authorization_sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(proofJson.getBytes(StandardCharsets.UTF_8))));
                var first=new boolean[]{true};
                var result=(ResultSet)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{ResultSet.class},(proxy,method,parameters)->switch(method.getName()) {
                    case "next" -> {boolean next=first[0];first[0]=false;yield next;}
                    case "getString" -> (String)row.get(parameters[0]);
                    case "getLong" -> ((Number)row.get(parameters[0])).longValue();
                    case "getObject" -> row.get(parameters[0]);
                    default -> throw new UnsupportedOperationException(method.getName());
                });
                return extractor.extractData(result);
            }catch(Exception failure){throw new IllegalStateException(failure);}

        }
    }
}
