package com.tiny.platform.accesscontrol.application.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class OperationVerificationExecutionTest {
    @Test void verificationNeverSubstitutesForBusinessPermissionAndRunsBeforeCallback(){
        var now=Instant.parse("2026-10-24T00:00:00Z");var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");var action="access:permission:read";
        var registry=new OperationRegistry(List.of(new OperationRegistry.Operation(action,"permission",Set.of("permission.read"),new AttributeSchema(Map.of()))));
        var request=new PolicyModel.Request("1481",scope,scope,action,"permission",true,Map.of(),now);
        var policy=new PolicyModel.Policy("p",scope,action,"permission",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of());
        var bundle=new PolicyBundle(1,List.of(policy),registry,Set.of(),List.of());var calls=new AtomicInteger();var verification=new AtomicInteger();
        var port=new TrustedRiskFactsPort(){public boolean supports(SubjectBinding binding){return true;}public Capture capture(SubjectBinding binding){throw new AssertionError();}public void guardPhase(Capture capture,Instant until){}public Instant verifyOperation(PolicyModel.Request r,Instant until){verification.incrementAndGet();throw new OperationVerification.Required(new OperationVerification.Requirement(action,"1",true,Set.of(OperationVerification.Method.PASSWORD),300));}};
        var denied=new PbacExecutionService.Snapshot("1",request,List.of(),bundle,1,now,now.plusSeconds(60));
        var grant=new PolicyModel.Grant("g","s","1481",scope,action,"permission",new PolicyModel.Constant(true),now.minusSeconds(1),now.plusSeconds(60));
        var allowed=new PbacExecutionService.Snapshot("1",request,List.of(grant),bundle,1,now,now.plusSeconds(60));
        var invocation=new PbacExecutionService.Invocation("permission.read","1");
        try(var bound=TrustedRiskFactsPip.bind(port)){
            // Advisory action projections remain visible; only the final execution requests step-up.
            assertEquals(PolicyModel.Outcome.ALLOW,TrustedRiskDecisions.evaluate(request,List.of(grant),List.of(policy),List.of(),Set.of(),now.plusSeconds(60)).outcome());
            assertEquals(0,verification.get());
            assertThrows(PbacExecutionService.AuthorizationRejected.class,()->new PbacExecutionService(registry,i->denied,Clock.fixed(now,ZoneOffset.UTC),audit->{},Map.of()).execute(invocation,calls::incrementAndGet));
            assertEquals(0,verification.get());
            assertThrows(OperationVerification.Required.class,()->new PbacExecutionService(registry,i->allowed,Clock.fixed(now,ZoneOffset.UTC),audit->{},Map.of()).execute(invocation,calls::incrementAndGet));
            assertEquals(1,verification.get());assertEquals(0,calls.get());
        }
    }
}
