package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcSourceAuthorizationStore;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SourceAuthorizationWritesTest {
    private static final Scope SCOPE=new Scope(ScopeKind.PLATFORM,"platform");
    private static final String ACTION="access:api-endpoint:view", RESOURCE="api-endpoint", CONDITION="{\"kind\":\"constant\",\"value\":true}";
    private static final LocalDateTime NOW=LocalDateTime.of(2026,10,27,0,0);
    private static final PolicyReleaseCodec CODEC=new PolicyReleaseCodec();
    private Map<String,Object> state(){return Map.of("condition_document",CONDITION,"revision",3L,"binding_generation",2L,"condition_generation",4L);}
    private SourceAuthorization restricted(){return new SourceAuthorization("old",SCOPE,ACTION,RESOURCE,List.of(new Policy("legacy-object-limit",SCOPE,ACTION,RESOURCE,Effect.ALLOW,new Constant(false),Set.of())));}
    private String document(SourceAuthorization authorization){return new String(CODEC.encodeSourceAuthorization(authorization),StandardCharsets.UTF_8);}
    private String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new AssertionError(e);}}
    private Map<String,Object> proof(){
        var row=new HashMap<String,Object>();String document=document(restricted());
        row.put("receipt_id","old");row.put("condition_revision",3L);row.put("actual_revision",3L);
        row.put("binding_generation",2L);row.put("actual_binding_generation",2L);
        row.put("condition_generation",4L);row.put("actual_condition_generation",4L);
        row.put("actual_condition",CONDITION);row.put("condition_sha256",hash(CONDITION));
        row.put("authorization_document",document);row.put("authorization_sha256",hash(document));
        row.put("receipt_hash",hash(document));row.put("receipt_document",document);
        row.put("scope_kind","PLATFORM");row.put("scope_id","platform");row.put("action",ACTION);row.put("resource_type",RESOURCE);
        return row;
    }
    private JdbcTemplate reader(Map<String,Object> row){
        var jdbc=mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(),eq(51L))).thenReturn(row==null?List.of():List.of(row));return jdbc;
    }
    @Test void existingProofRetainsHistoricalRestrictions(){
        var prior=JdbcSourceAuthorizationStore.current(reader(proof()),51,SCOPE,ACTION,RESOURCE);
        assertEquals("old",prior.receiptId());assertEquals(restricted(),prior.authorization());
    }
    @Test void missingProofCannotImplicitlyActivateHistoricalSource(){
        var jdbc=reader(null);
        assertTrue(assertThrows(AccessDeniedException.class,()->JdbcSourceAuthorizationStore.current(jdbc,51,SCOPE,ACTION,RESOURCE)).getMessage().startsWith("SOURCE_AUTHORIZATION_REQUIRED"));
        assertTrue(mockingDetails(jdbc).getInvocations().stream().noneMatch(i->i.getMethod().getName().equals("update")));
    }
    @Test void changedGenerationRevisionHashesReceiptAndTargetAreRejected(){
        var changes=Map.<String,Object>ofEntries(Map.entry("actual_revision",5L),Map.entry("actual_binding_generation",5L),
            Map.entry("actual_condition_generation",5L),Map.entry("condition_sha256","wrong"),Map.entry("authorization_sha256","wrong"),
            Map.entry("receipt_hash","wrong"),Map.entry("receipt_document","wrong"),Map.entry("scope_id","wrong"),
            Map.entry("action","access:api-endpoint:edit"),Map.entry("resource_type","other"));
        changes.forEach((key,value)->{var row=proof();row.put(key,value);
            assertThrows(AccessDeniedException.class,()->JdbcSourceAuthorizationStore.current(reader(row),51,SCOPE,ACTION,RESOURCE),key);});
    }
    @Test void newActivationWritesNativeProofWithoutAnyPublishedAllow(){
        var writes=new ArrayList<Object[]>();var jdbc=writer(writes,false);
        JdbcSourceAuthorizationStore.activate(jdbc,com.tiny.platform.testsupport.OperationConfigurationFixture.load(),51,SCOPE,ACTION,RESOURCE,null,"command",13,NOW);
        assertEquals(2,writes.size());
        var receipt=writes.getFirst();var source=writes.getLast();
        assertTrue(((String)receipt[0]).startsWith("INSERT INTO pbac_source_authorization_receipt"));
        assertTrue(((String)source[0]).startsWith("INSERT INTO pbac_source_authorization("));
        assertArrayEquals(Arrays.copyOfRange(receipt,1,receipt.length),Arrays.copyOfRange(source,1,source.length));
        var authorization=CODEC.decodeSourceAuthorization(((String)receipt[11]).getBytes(StandardCharsets.UTF_8));
        assertTrue(authorization.allowPolicies().isEmpty());assertEquals("grant:command",authorization.id());
        assertEquals(hash((String)receipt[11]),receipt[12]);
    }
    @Test void updatedProofPreservesHistoricalRestrictionsAndUsesPriorReceiptCas(){
        var writes=new ArrayList<Object[]>();var jdbc=writer(writes,false);
        JdbcSourceAuthorizationStore.activate(jdbc,com.tiny.platform.testsupport.OperationConfigurationFixture.load(),51,SCOPE,ACTION,RESOURCE,new JdbcSourceAuthorizationStore.Prior("old",restricted()),"next",14,NOW);
        var update=writes.getLast();
        assertTrue(((String)update[0]).contains("WHERE role_permission_id=? AND receipt_id=?"));
        assertEquals(51L,update[update.length-2]);assertEquals("old",update[update.length-1]);
        var authorization=CODEC.decodeSourceAuthorization(((String)update[10]).getBytes(StandardCharsets.UTF_8));
        assertEquals(restricted().allowPolicies(),authorization.allowPolicies());
    }
    @Test void lostActivationCasRejectsInsteadOfOverwritingAnotherProof(){
        var writes=new ArrayList<Object[]>();var jdbc=writer(writes,true);
        assertEquals("Source activation CAS failed",assertThrows(AccessDeniedException.class,()->JdbcSourceAuthorizationStore.activate(jdbc,com.tiny.platform.testsupport.OperationConfigurationFixture.load(),51,SCOPE,ACTION,RESOURCE,new JdbcSourceAuthorizationStore.Prior("old",restricted()),"next",14,NOW)).getMessage());
        assertEquals(2,writes.size());
    }
    @Test void fieldRulesArePartOfImmutableSourceReceiptAndPreservedByOrdinaryUpdates(){
        var fields=new com.tiny.platform.accesscontrol.domain.pbac.FieldAccess.Rules(Set.of("name"),Set.of());
        var original=new SourceAuthorization("old",SCOPE,ACTION,RESOURCE,restricted().allowPolicies(),fields);
        var writes=new ArrayList<Object[]>();var jdbc=writer(writes,false);
        JdbcSourceAuthorizationStore.activate(jdbc,com.tiny.platform.testsupport.OperationConfigurationFixture.load(),51,SCOPE,ACTION,RESOURCE,new JdbcSourceAuthorizationStore.Prior("old",original),"field-preserve",14,NOW);
        var receipt=writes.getFirst();
        var decoded=CODEC.decodeSourceAuthorization(((String)receipt[11]).getBytes(StandardCharsets.UTF_8));
        assertEquals(fields,decoded.fieldRules());assertEquals(hash((String)receipt[11]),receipt[12]);
    }
    private JdbcTemplate writer(List<Object[]> writes,boolean failCas){
        return mock(JdbcTemplate.class,call->{
            if(call.getMethod().getName().equals("queryForList"))return List.of(state());
            if(call.getMethod().getName().equals("update")){
                writes.add(call.getArguments().clone());return failCas&&((String)call.getArgument(0)).stripLeading().startsWith("UPDATE")?0:1;
            }
            return RETURNS_DEFAULTS.answer(call);
        });
    }
}
