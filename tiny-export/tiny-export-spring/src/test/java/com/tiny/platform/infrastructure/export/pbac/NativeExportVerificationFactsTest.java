package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NativeExportVerificationFactsTest {
    final Instant now=Instant.parse("2026-10-31T00:00:00Z");
    CredentialRealmProof factor(long id,String type,Instant at){return new CredentialRealmProof(3297,id,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),type,at,new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH));}
    @Test void exportDoesNotInventRecentTotpFromAValidPasswordOrExpiredTotp(){
        var source=mock(DataSource.class);
        var authority=new NativeExportRowAuthority(AuthenticationFreshnessPolicy.defaults(),source,ZoneOffset.UTC,mock(DelegationAuthority.class),mock(JdbcPolicyReleaseStore.class),new OperationRegistry(List.of()),Clock.fixed(now,ZoneOffset.UTC),ignored->{});
        for(var entry:List.of(Map.entry(List.of(factor(1,"FACTOR_PASSWORD",now)),"UNKNOWN"),Map.entry(List.of(factor(1,"FACTOR_PASSWORD",now),factor(2,"FACTOR_TOTP",now.minusSeconds(301))),"EXPIRED"),Map.entry(List.of(factor(1,"FACTOR_PASSWORD",now),factor(2,"FACTOR_TOTP",now.minusSeconds(20))),"RECENT"))){
            var original=new VerifiedCredentialContext.Snapshot(3297,null,"PLATFORM",null,"a".repeat(64),Instant.EPOCH,now.plusSeconds(600),now.plusSeconds(600),entry.getKey(),VerifiedCredentialContext.Kind.REQUEST);
            assertEquals(new PolicyModel.Text(entry.getValue()),authority.trustedRequestFacts(original).get((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp"))));
            assertEquals(now.plusSeconds(600),original.authorityUntil());
        }
        verifyNoInteractions(source);
    }
}
