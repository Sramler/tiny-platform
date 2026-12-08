package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import java.time.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;
import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.*;

class JdbcWorkloadSourceStoreTest {
    private final Instant start=Instant.parse("2026-11-10T00:00:00Z"),end=start.plusSeconds(60);
    private Proof proof(String id,long generation,String digest,Instant until,String receipt) {
        return new Proof(id,"scheduling-worker",generation,"0".repeat(64),digest,start,until,receipt);
    }
    private Proof base(){return proof("00000000-0000-4000-8000-000000000001",1,"1".repeat(64),end,"00000000-0000-4000-8000-000000000002");}
    private List<Grant> grants(){return List.of(new Grant(0,"PLATFORM",null,"test:task:execute","TASK","{\"kind\":\"constant\",\"value\":true}"));}
    @Test void originalSourceIdentityAndCredentialArePartOfDefinition() {
        var p=base();var grants=grants();var hash=JdbcWorkloadSourceStore.definitionSha256(p,grants);
        assertNotEquals(hash,JdbcWorkloadSourceStore.definitionSha256(proof("00000000-0000-4000-8000-000000000003",1,p.credentialDigest(),end,p.approvalReceiptId()),grants));
        assertNotEquals(hash,JdbcWorkloadSourceStore.definitionSha256(proof(p.sourceId(),2,p.credentialDigest(),end,p.approvalReceiptId()),grants));
        assertNotEquals(hash,JdbcWorkloadSourceStore.definitionSha256(proof(p.sourceId(),1,"2".repeat(64),end,p.approvalReceiptId()),grants));
        assertNotEquals(hash,JdbcWorkloadSourceStore.definitionSha256(proof(p.sourceId(),1,p.credentialDigest(),end.plusSeconds(1),p.approvalReceiptId()),grants));
        assertNotEquals(hash,JdbcWorkloadSourceStore.definitionSha256(proof(p.sourceId(),1,p.credentialDigest(),end,"00000000-0000-4000-8000-000000000004"),grants));
    }
    @Test void emptyDuplicateOrCrossScopeGrantsAreRejected() {
        assertThrows(AccessDeniedException.class,()->JdbcWorkloadSourceStore.definitionSha256(base(),List.of()));
        assertThrows(AccessDeniedException.class,()->JdbcWorkloadSourceStore.definitionSha256(base(),List.of(grants().getFirst(),grants().getFirst())));
        assertThrows(AccessDeniedException.class,()->JdbcWorkloadSourceStore.definitionSha256(base(),List.of(new Grant(0,"PLATFORM",1L,"test:task:execute","TASK","{\"kind\":\"constant\",\"value\":true}"))));
        assertThrows(AccessDeniedException.class,()->JdbcWorkloadSourceStore.definitionSha256(base(),List.of(new Grant(0,"TENANT",null,"test:task:execute","TASK","{\"kind\":\"constant\",\"value\":true}"))));
    }
    @Test void closedOrUnrepresentableTimeAndInvalidIdentityAreRejected() {
        var p=base();assertThrows(AccessDeniedException.class,()->JdbcWorkloadSourceStore.definitionSha256(proof(p.sourceId(),1,p.credentialDigest(),start,p.approvalReceiptId()),grants()));
        assertThrows(AccessDeniedException.class,()->JdbcWorkloadSourceStore.definitionSha256(proof(p.sourceId(),1,p.credentialDigest(),end.plusNanos(1),p.approvalReceiptId()),grants()));
        assertThrows(AccessDeniedException.class,()->JdbcWorkloadSourceStore.definitionSha256(proof("not-id",1,p.credentialDigest(),end,p.approvalReceiptId()),grants()));
    }
    @Test void outsideTransactionNeverReadsOrFallsBackToLegacyGrants() {
        DataSource source=(DataSource)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{DataSource.class},(p,m,a)->{throw new AssertionError("No SQL outside transaction: "+m.getName());});
        var store=new JdbcWorkloadSourceStore(source,ZoneOffset.UTC);
        assertThrows(IllegalStateException.class,()->store.readCurrent("scheduling-worker",start));
        assertThrows(IllegalStateException.class,()->store.verify(base(),start));
    }

    private final class FakeJdbc extends org.springframework.jdbc.core.JdbcTemplate {
        Proof proof=base(); String status="ACTIVE",headId=proof.sourceId();long headGeneration=1;
        boolean validApproval=true;
        List<Grant> definitions=grants();final List<String> sql=new ArrayList<>();
        FakeJdbc(){proof=new Proof(proof.sourceId(),proof.principalId(),proof.generation(),JdbcWorkloadSourceStore.definitionSha256(proof,definitions),proof.credentialDigest(),proof.startsAt(),proof.endsAt(),proof.approvalReceiptId());}
        @Override public List<Map<String,Object>> queryForList(String statement,Object... arguments){
            sql.add(statement);assertTrue(statement.endsWith("FOR SHARE"));
            if(statement.contains("FROM pbac_workload_source_head"))return List.of(Map.of("current_source_id",headId,"current_generation",headGeneration));
            if(statement.contains("FROM pbac_workload_source WHERE")){
                var row=new HashMap<String,Object>();row.put("source_id",proof.sourceId());row.put("principal_id",proof.principalId());row.put("generation",proof.generation());
                row.put("credential_digest",proof.credentialDigest());row.put("starts_at",LocalDateTime.ofInstant(proof.startsAt(),ZoneOffset.UTC));row.put("ends_at",proof.endsAt()==null?null:LocalDateTime.ofInstant(proof.endsAt(),ZoneOffset.UTC));
                row.put("status",status);row.put("revision",status.equals("ACTIVE")?1L:2L);row.put("approval_receipt_id",proof.approvalReceiptId());row.put("definition_sha256",proof.definitionSha256());return List.of(row);
            }
            if(statement.contains("FROM pbac_workload_source_approval_receipt"))return validApproval?List.of(Map.of("source_id",proof.sourceId(),"definition_sha256",proof.definitionSha256(),"proposer_id",1481L,"approver_id",3289L)):List.of();
            throw new AssertionError("Unexpected SQL "+statement);
        }
        @Override @SuppressWarnings("unchecked") public <T> List<T> query(String statement,org.springframework.jdbc.core.RowMapper<T> mapper,Object... arguments){
            sql.add(statement);assertTrue(statement.contains("ORDER BY ordinal LIMIT 129 FOR SHARE"));return (List<T>)definitions;
        }
    }
    @org.junit.jupiter.api.AfterEach void clearTransaction(){org.springframework.transaction.support.TransactionSynchronizationManager.clear();}
    private JdbcWorkloadSourceStore store(FakeJdbc jdbc){org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);return new JdbcWorkloadSourceStore(jdbc,ZoneOffset.UTC);}
    @Test void currentSourceReadsExactHeadThenImmutableSourceAndGrantSet(){
        var jdbc=new FakeJdbc();var actual=store(jdbc).readCurrent("scheduling-worker",start.plusSeconds(1));
        assertEquals(jdbc.proof,actual.proof());assertEquals(4,jdbc.sql.size());
        assertTrue(jdbc.sql.stream().noneMatch(sql->sql.contains("pbac_workload_grant ")||sql.contains("pbac_workload_principal")));
    }
    @Test void replacingHeadCannotRestoreAnOldDelegationEvenWithSameActionAndCredential(){
        var jdbc=new FakeJdbc();var original=jdbc.proof;jdbc.headId="00000000-0000-4000-8000-000000000005";jdbc.headGeneration=2;
        assertThrows(AccessDeniedException.class,()->store(jdbc).verify(original,start.plusSeconds(1)));assertEquals(1,jdbc.sql.size());
    }
    @Test void revokedAndExactExpiryAndNotYetEffectiveSourcesAreDenied(){
        for(var observed:List.of(start.minusNanos(1),end)){
            var jdbc=new FakeJdbc();assertThrows(AccessDeniedException.class,()->store(jdbc).verify(jdbc.proof,observed));
        }
        var jdbc=new FakeJdbc();jdbc.status="REVOKED";assertThrows(AccessDeniedException.class,()->store(jdbc).verify(jdbc.proof,start.plusSeconds(1)));
    }
    @Test void standingPlatformGenerationStillRequiresCurrentIndependentApproval() {
        var jdbc = new FakeJdbc();
        var prior = jdbc.proof;
        var proof = new Proof(prior.sourceId(),"demo-generator",1,prior.definitionSha256(),prior.credentialDigest(),start,null,prior.approvalReceiptId());
        var generate = new Grant(0,"PLATFORM",null,"platform:demo:usage:generate","dataset",grants().getFirst().conditionDocument());
        jdbc.definitions = List.of(generate);
        var sha = JdbcWorkloadSourceStore.definitionSha256(proof,jdbc.definitions);
        jdbc.proof = new Proof(proof.sourceId(),proof.principalId(),1,sha,proof.credentialDigest(),start,null,proof.approvalReceiptId());
        var store = store(jdbc);
        assertEquals(jdbc.proof,store.verify(jdbc.proof,end.plusSeconds(1)).proof());
        assertThrows(AccessDeniedException.class,()->store.verify(jdbc.proof,start.minusNanos(1)));
        assertThrows(AccessDeniedException.class,()->JdbcWorkloadSourceStore.definitionSha256(proof,grants()));
        jdbc.validApproval = false;
        assertThrows(AccessDeniedException.class,()->store.verify(jdbc.proof,end.plusSeconds(1)));
        jdbc.validApproval = true;
        jdbc.status = "REVOKED";
        assertThrows(AccessDeniedException.class,()->store.verify(jdbc.proof,end.plusSeconds(1)));
    }
    @Test void standingExportPreservesPlatformActionsAndIndependentApproval() {
        var jdbc = new FakeJdbc();
        var prior = jdbc.proof;
        var proof = new Proof(prior.sourceId(), "export-worker", 1, prior.definitionSha256(),
                prior.credentialDigest(), start, null, prior.approvalReceiptId());
        var actions = List.of("submit", "execute", "publish", "download", "field", "usage-row");
        jdbc.definitions = java.util.stream.IntStream.range(0, actions.size()).mapToObj(i ->
                new Grant(i, "PLATFORM", null, "platform:export:" + actions.get(i),
                        i == 5 ? "native-export-usage" : "native-export-job", grants().getFirst().conditionDocument())).toList();
        var digest = JdbcWorkloadSourceStore.definitionSha256(proof, jdbc.definitions);
        jdbc.proof = new Proof(proof.sourceId(), proof.principalId(), 1, digest, proof.credentialDigest(),
                start, null, proof.approvalReceiptId());
        assertEquals(jdbc.proof, store(jdbc).readCurrent("export-worker", end.plusSeconds(1)).proof());
        var broadened = new ArrayList<>(jdbc.definitions);
        broadened.add(new Grant(6, "PLATFORM", null, "platform:export:user-row",
                "native-export-user", grants().getFirst().conditionDocument()));
        assertThrows(AccessDeniedException.class, () -> JdbcWorkloadSourceStore.definitionSha256(proof, broadened));
        jdbc.validApproval = false;
        assertThrows(AccessDeniedException.class, () -> store(jdbc).readCurrent("export-worker", end.plusSeconds(1)));
    }

    @Test void alteredGrantDefinitionsCannotBorrowStoredDefinitionHash(){
        var jdbc=new FakeJdbc();jdbc.definitions=List.of(new Grant(0,"PLATFORM",null,"test:another-action","TASK",grants().getFirst().conditionDocument()));
        assertThrows(AccessDeniedException.class,()->store(jdbc).verify(jdbc.proof,start.plusSeconds(1)));
    }
    @Test void sourceWithoutImmutableIndependentApprovalReceiptIsDenied(){
        var jdbc=new FakeJdbc();jdbc.validApproval=false;
        assertThrows(AccessDeniedException.class,()->store(jdbc).readCurrent("scheduling-worker",start.plusSeconds(1)));
    }
    @Test void approvedSourceAuthorizesWithoutLegacyAllowButCurrentDenialsStillApply() {
        var jdbc=new FakeJdbc();var source=store(jdbc).readCurrent("scheduling-worker",start.plusSeconds(1));
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        var registry=new OperationRegistry(List.of(new OperationRegistry.Operation("test:task:execute","TASK",Set.of("test.execute"),new AttributeSchema(Map.of()))),"1");
        var grants=source.authorizedGrants(scope,"test:task:execute",registry);
        assertEquals("workload-approval:"+source.proof().approvalReceiptId(),grants.getFirst().authorization().id());
        var request=new PolicyModel.Request("workload:scheduling-worker",scope,scope,"test:task:execute","TASK",true,Map.of(),start.plusSeconds(1));
        var kernel=new PolicyDecisionPoint();
        assertEquals(PolicyModel.Outcome.ALLOW,kernel.evaluate(request,grants,List.of(),List.of(),Set.of()).outcome());
        var deny=new PolicyModel.Policy("deny",scope,"test:task:execute","TASK",PolicyModel.Effect.DENY,new PolicyModel.Constant(true),Set.of());
        assertEquals("EXPLICIT_DENY",kernel.evaluate(request,grants,List.of(deny),List.of(),Set.of()).reason());
        var noLegacy=new PolicyRelease(1,List.of(),List.of());
        assertTrue(GrantConditionContainment.covered(new PolicyModel.Constant(true),GrantRangeLimits.effectiveGrants(scope,"test:task:execute","TASK",grants,noLegacy),Map.of()));
        assertFalse(GrantConditionContainment.covered(new PolicyModel.Constant(true),GrantRangeLimits.effectiveGrants(scope,"test:task:execute","TASK",grants,new PolicyRelease(1,List.of(deny),List.of())),Map.of()));
        var expired=new PolicyModel.Request(request.subjectId(),scope,scope,request.action(),request.resourceType(),true,Map.of(),end);
        assertNotEquals(PolicyModel.Outcome.ALLOW,kernel.evaluate(expired,grants,List.of(),List.of(),Set.of()).outcome());
        assertTrue(source.authorizedGrants(new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"1"),"test:task:execute",registry).isEmpty());
    }

}
