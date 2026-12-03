package com.tiny.platform.identityaccess.application.port;
import java.time.*;
import java.util.List;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
class VerifiedCredentialContextTest {
    @AfterEach void cleanup(){VerifiedCredentialContext.clear();}
    private static final Instant DEADLINE=Instant.parse("2030-01-01T00:00:00Z");
    private List<CredentialRealmProof> factors(){return List.of(new CredentialRealmProof(7,11,1,
        new CredentialRealmProof.Realm(CredentialRealmProof.Kind.TENANT,1L),"FACTOR_PASSWORD",Instant.parse("2026-01-01T00:00:00Z"),
        new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"TENANT",1L,1L,"1",Instant.EPOCH)));}
    private VerifiedCredentialContext.Snapshot request(){return new VerifiedCredentialContext.Snapshot(7,1L,"TENANT",1L,"a".repeat(64),Instant.EPOCH,DEADLINE,DEADLINE,factors(),VerifiedCredentialContext.Kind.REQUEST);}
    @Test void exactNativeScopeAndVersionAreRequired(){
        assertThrows(IllegalArgumentException.class,()->new VerifiedCredentialContext.Snapshot(7,1L,"ORG",1L,"a".repeat(64),Instant.EPOCH,DEADLINE,DEADLINE,factors(),VerifiedCredentialContext.Kind.REQUEST));
        assertThrows(IllegalArgumentException.class,()->new VerifiedCredentialContext.Snapshot(7,1L,"TENANT",2L,"a".repeat(64),Instant.EPOCH,DEADLINE,DEADLINE,factors(),VerifiedCredentialContext.Kind.REQUEST));
        assertThrows(IllegalArgumentException.class,()->new VerifiedCredentialContext.Snapshot(7,null,"PLATFORM",1L,"a".repeat(64),Instant.EPOCH,DEADLINE,DEADLINE,factors(),VerifiedCredentialContext.Kind.REQUEST));
        assertThrows(IllegalArgumentException.class,()->new VerifiedCredentialContext.Snapshot(7,1L,"TENANT",1L,"current-db-value",Instant.EPOCH,DEADLINE,DEADLINE,factors(),VerifiedCredentialContext.Kind.REQUEST));
    }
    @Test void originalRealmEvidenceAndFiniteRequestLifetimeCannotBeReplaced(){
        assertThrows(IllegalArgumentException.class,()->new VerifiedCredentialContext.Snapshot(7,1L,"TENANT",1L,"a".repeat(64),Instant.EPOCH,DEADLINE,DEADLINE,List.of(),VerifiedCredentialContext.Kind.REQUEST));
        assertThrows(IllegalArgumentException.class,()->new VerifiedCredentialContext.Snapshot(7,2L,"TENANT",2L,"a".repeat(64),Instant.EPOCH,DEADLINE,DEADLINE,factors(),VerifiedCredentialContext.Kind.REQUEST));
        assertThrows(IllegalArgumentException.class,()->new VerifiedCredentialContext.Snapshot(7,1L,"TENANT",1L,"a".repeat(64),Instant.EPOCH,DEADLINE,DEADLINE.plusSeconds(1),factors(),VerifiedCredentialContext.Kind.REQUEST));
    }
    @Test void requestCanTightenIdleDeadlineWithoutReplacingOriginalAuthentication() throws Exception {
        var original=request();
        var request=new VerifiedCredentialContext.Snapshot(original.subjectId(),original.tenantId(),original.scopeType(),original.scopeId(),original.tokenSecurityVersion(),original.tokenNotBefore(),original.authenticationUntil(),DEADLINE.minusSeconds(300),original.originalFactors(),original.kind());
        assertEquals(original.authenticationUntil(),request.authenticationUntil());assertEquals(original.originalFactors(),request.originalFactors());
        assertTrue(request.authorityUntil().isBefore(request.authenticationUntil()));
        var bytes=new java.io.ByteArrayOutputStream();try(var output=new java.io.ObjectOutputStream(bytes)){output.writeObject(original);}
        try(var input=new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray()))){assertEquals(original,input.readObject());}
    }
    @Test void nestedEvidenceRestoresOriginalAndNeverLeaksToWorkerThread() throws Exception {
        var original=request();var delegated=new VerifiedCredentialContext.Snapshot(7,1L,"TENANT",1L,"b".repeat(64),Instant.EPOCH,DEADLINE,DEADLINE,factors(),VerifiedCredentialContext.Kind.DELEGATION);
        try(var first=VerifiedCredentialContext.bind(original)){
            try(var second=VerifiedCredentialContext.bind(delegated)){assertSame(delegated,VerifiedCredentialContext.current());}
            assertSame(original,VerifiedCredentialContext.current());
            try(var pool=java.util.concurrent.Executors.newSingleThreadExecutor()){assertNull(pool.submit(VerifiedCredentialContext::current).get());}
        }
        assertNull(VerifiedCredentialContext.current());
    }
    @Test void exceptionalBoundaryClosesEvidenceAndScopesCannotCloseOutOfOrder(){
        var first=VerifiedCredentialContext.bind(request());var second=VerifiedCredentialContext.bind(request());
        assertThrows(IllegalStateException.class,first::close);second.close();first.close();assertNull(VerifiedCredentialContext.current());
        assertThrows(IllegalStateException.class,()->{try(var ignored=VerifiedCredentialContext.bind(request())){throw new IllegalStateException("business failure");}});
        assertNull(VerifiedCredentialContext.current());
    }
}
