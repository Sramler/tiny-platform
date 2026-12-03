package com.tiny.platform.accesscontrol.spring.publication;

import com.tiny.platform.accesscontrol.application.pbac.OperationVerification;
import com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class WorkloadOriginalEvidenceTest {
    @Test void workloadProposalPersistsExactOperationReceiptWithoutPolicyActionSubstitution() throws Exception {
        var fixture=new PolicyProposalOperationVerificationTest();
        var original=fixture.original(1481,fixture.now.plusSeconds(120));
        String action="platform:workload-source:propose";
        var source=new AuthorizationSourceProofReader.Proof(1,2,3,action,List.of(new AuthorizationSourceProofReader.Revision("ASSIGNMENT","1",1)),"{}",fixture.now.minusSeconds(1),fixture.now.plusSeconds(3600));
        var receipt=new NativeOperationVerification.Receipt(action,"2",original,new CredentialRealmProof(1481,1,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",fixture.now,new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH)));
        try(var ignored=OperationVerification.bind(key->receipt)){
            var document=new PolicyProposalOriginalEvidence.Document(1,original,List.of(source));
            assertSame(receipt,document.operationReceipt());
            assertEquals(action,document.operationReceipt().action());
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->new PolicyProposalOriginalEvidence.Document(1,fixture.original(3289,fixture.now.plusSeconds(120)),List.of(source),receipt));
        }
    }
}
