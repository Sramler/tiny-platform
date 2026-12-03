package com.tiny.platform.accesscontrol.spring.publication;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PolicyProposalOperationVerificationTest {
    final Instant now=Instant.parse("2026-10-24T06:00:00Z");
    VerifiedCredentialContext.Snapshot original(long subject,Instant idle){return new VerifiedCredentialContext.Snapshot(subject,null,"PLATFORM",null,"a".repeat(64),Instant.EPOCH,now.plusSeconds(3600),idle,List.of(new CredentialRealmProof(subject,1,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",now.minusSeconds(600),new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH))),VerifiedCredentialContext.Kind.REQUEST);}
    NativeOperationVerification.Receipt receipt(VerifiedCredentialContext.Snapshot original){return new NativeOperationVerification.Receipt(PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()),"2",original,new CredentialRealmProof(original.subjectId(),1,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",now,new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH)));}
    AuthorizationSourceProofReader.Proof source(){return new AuthorizationSourceProofReader.Proof(1,2,3,PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()),List.of(new AuthorizationSourceProofReader.Revision("ASSIGNMENT","1",1)),"{}",now.minusSeconds(1),now.plusSeconds(3600));}
    @Test void slidingSessionDeadlinePreservesReceiptWithoutReplacingCapturedDeadline()throws Exception{
        var captured=original(1481,now.plusSeconds(30));var current=original(1481,now.plusSeconds(120));var receipt=receipt(captured);
        try(var evidence=OperationVerification.bind(key->receipt)){
            assertSame(receipt,PolicyProposalOriginalEvidence.currentReceipt(current,PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load())));
            var document=new PolicyProposalOriginalEvidence.Document(1,current,List.of(source()));
            assertEquals(now.plusSeconds(30),document.operationReceipt().original().authorityUntil());
            assertThrows(AccessDeniedException.class,()->new PolicyProposalOriginalEvidence.Document(1,original(3289,now.plusSeconds(120)),List.of(source()),receipt));
        }
    }
    @Test void configurationRetainsMandatorySharedRiskProvider()throws Exception{
        var risk=mock(TrustedRiskFactsPort.class);
        var service=new PolicyPublicationConfiguration().policyPublicationService(mock(DataSource.class),mock(org.springframework.transaction.PlatformTransactionManager.class),mock(com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore.class),mock(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry.class),mock(com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService.class),new ObjectMapper(),"UTC",Duration.ofHours(1),new com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy(Duration.ofMinutes(5),Duration.ofMinutes(5)),risk);
        var field=JdbcPolicyPublicationService.class.getDeclaredField("originalEvidence");field.setAccessible(true);
        var evidence=(PolicyProposalOriginalEvidence)field.get(service);
        var request=new PolicyModel.Request("1481",PolicyPublication.PLATFORM,PolicyPublication.PLATFORM,PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()),PolicyPublication.RESOURCE,true,Map.of(),now);
        when(risk.verifyOperation(request,now.plusSeconds(30))).thenReturn(now.plusSeconds(10));
        assertEquals(now.plusSeconds(10),evidence.independentRisk(original(1481,now.plusSeconds(30)),null).verifyOperation(request,now.plusSeconds(30)));
        verify(risk).verifyOperation(request,now.plusSeconds(30));
    }
    @Test void expiredPersistedProposerCannotPromptApproverToRenewIt(){
        var proposer=original(1481,now.plusSeconds(30));var gate=mock(TrustedRiskFactsPort.class);
        var request=new PolicyModel.Request("1481",PolicyPublication.PLATFORM,PolicyPublication.PLATFORM,PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()),PolicyPublication.RESOURCE,true,Map.of(),now);
        var required=new OperationVerification.Required(new OperationVerification.Requirement(PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()),"2",true,Set.of(OperationVerification.Method.TOTP),300));
        when(gate.verifyOperation(request,now.plusSeconds(30))).thenThrow(required);
        var evidence=new PolicyProposalOriginalEvidence(mock(DataSource.class),new ObjectMapper(),mock(AuthorizationSourceProofReader.class),mock(OriginalAuthenticationProof.class),gate,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        assertThrows(AccessDeniedException.class,()->evidence.independentRisk(proposer,receipt(proposer),true).verifyOperation(request,now.plusSeconds(30)));
        assertThrows(OperationVerification.Required.class,()->evidence.independentRisk(proposer,receipt(proposer),false).verifyOperation(request,now.plusSeconds(30)));
    }
    @Test void persistedProposerGateUsesItsOwnReceiptAndRestoresApproverContext(){
        var proposer=original(1481,now.plusSeconds(30));var approver=original(3289,now.plusSeconds(120));var receipt=receipt(proposer);
        var gate=mock(TrustedRiskFactsPort.class);var request=new PolicyModel.Request("1481",PolicyPublication.PLATFORM,PolicyPublication.PLATFORM,PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()),PolicyPublication.RESOURCE,true,Map.of(),now);
        when(gate.verifyOperation(request,now.plusSeconds(30))).thenAnswer(call->{assertEquals(proposer,VerifiedCredentialContext.current());assertSame(receipt,OperationVerification.evidence("PLATFORM:null:"+PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load())));return now.plusSeconds(10);});
        var evidence=new PolicyProposalOriginalEvidence(mock(DataSource.class),new ObjectMapper(),mock(AuthorizationSourceProofReader.class),mock(OriginalAuthenticationProof.class),gate,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        try(var original=VerifiedCredentialContext.bind(approver)){
            assertEquals(now.plusSeconds(10),evidence.independentRisk(proposer,receipt).verifyOperation(request,now.plusSeconds(30)));
            assertEquals(approver,VerifiedCredentialContext.current());
            assertNull(OperationVerification.evidence("PLATFORM:null:"+PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load())));
        }
        verify(gate).verifyOperation(request,now.plusSeconds(30));
    }
}
