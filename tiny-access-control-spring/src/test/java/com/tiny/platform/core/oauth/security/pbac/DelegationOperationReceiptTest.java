package com.tiny.platform.core.oauth.security.pbac;

import com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DelegationOperationReceiptTest {
    final Instant now=Instant.parse("2026-10-31T00:00:00Z");
    final String action="platform:demo:usage:generate";
    CredentialRealmProof factor(){return new CredentialRealmProof(3297,1,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",now,new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH));}
    VerifiedCredentialContext.Snapshot original(){return new VerifiedCredentialContext.Snapshot(3297,null,"PLATFORM",null,"a".repeat(64),Instant.EPOCH,now.plusSeconds(100),now.plusSeconds(90),List.of(factor()),VerifiedCredentialContext.Kind.REQUEST);}
    com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Proof source(){return new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Proof(UUID.randomUUID().toString(),"demo-generator",2,"b".repeat(64),"c".repeat(64),now.minusSeconds(60),now.plusSeconds(300),UUID.randomUUID().toString());}
    @Test void delegationEvidenceEnforcesUnifiedUtf8Budget() {
        String proof = "é".repeat(256 * 1024 / 2);
        assertDoesNotThrow(() ->
                new DelegationAuthority.Evidence(proof, "version", now, now.plusSeconds(60), now.plusSeconds(60)));
        assertThrows(DelegationAuthority.ProofBudgetExceeded.class,
                () -> new DelegationAuthority.Evidence(proof + "x", "version", now, now.plusSeconds(60), now.plusSeconds(60)));
    }

    @Test void signedSourceDocumentRoundTripRetainsOriginalStepUpWithoutRenewingIt(){
        var receipt=new NativeOperationVerification.Receipt(action,"3",original(),factor());
        var document=new JdbcDelegationCurrentAuthority.Document(4,List.of(new JdbcDelegationCurrentAuthority.ActionProof(action,List.of())),"UNKNOWN",null,"demo-generator",List.of(factor()),Map.of(action,receipt),source());
        var mapper=tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build();
        assertEquals(document,mapper.readValue(mapper.writeValueAsBytes(document),JdbcDelegationCurrentAuthority.Document.class));
        assertEquals(now,document.operationReceipts().get(action).proof().verifiedAt());
        assertEquals("UNKNOWN",document.totpState());
    }
    @Test void unconfiguredHistoricalDocumentHasNoImplicitReceiptAndForeignActionCannotBeAttached(){
        var mapper=tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build();
        var historical=new JdbcDelegationCurrentAuthority.Document(4,List.of(new JdbcDelegationCurrentAuthority.ActionProof(action,List.of())),"UNKNOWN",null,"demo-generator",List.of(factor()),Map.of(),source());
        var tree=mapper.readTree(mapper.writeValueAsBytes(historical));((tools.jackson.databind.node.ObjectNode)tree).remove("operationReceipts");
        assertTrue(mapper.treeToValue(tree,JdbcDelegationCurrentAuthority.Document.class).operationReceipts().isEmpty());
        var receipt=new NativeOperationVerification.Receipt(action,"3",original(),factor());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->new JdbcDelegationCurrentAuthority.Document(4,historical.actions(),"UNKNOWN",null,"demo-generator",List.of(factor()),Map.of("platform:demo:usage:create",receipt),source()));
    }
    @Test void legacyAndMissingOrForeignWorkloadBindingAreRejectedWithoutUpgrade(){
        var actions=List.of(new JdbcDelegationCurrentAuthority.ActionProof(action,List.of()));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->new JdbcDelegationCurrentAuthority.Document(3,actions,"UNKNOWN",null,"demo-generator",List.of(factor()),Map.of(),source()));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->new JdbcDelegationCurrentAuthority.Document(4,actions,"UNKNOWN",null,"demo-generator",List.of(factor()),Map.of(),null));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->new JdbcDelegationCurrentAuthority.Document(4,actions,"UNKNOWN",null,"other-worker",List.of(factor()),Map.of(),source()));
    }
}

