package com.tiny.platform.core.oauth.security.pbac;

import com.tiny.platform.core.oauth.security.NativeJwtCredentialAdmission;
import com.tiny.platform.numbering.grpc.server.NumberingGrpcCredentialAdmission;
import java.time.Clock;
import javax.sql.DataSource;
import com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance;
import org.springframework.security.oauth2.jwt.Jwt;

/** Platform protocol adapter over the same transport-neutral IAM admission used by the standalone host. */
public final class JdbcNumberingGrpcCredentialAdmission implements NumberingGrpcCredentialAdmission {
    private final NativeJwtCredentialAdmission nativeAdmission;
    private final com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort riskFacts;
    public JdbcNumberingGrpcCredentialAdmission(DataSource source,Clock clock,String issuer,CredentialAuthenticationAcceptance acceptance,com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort riskFacts){this.riskFacts=java.util.Objects.requireNonNull(riskFacts);nativeAdmission=new NativeJwtCredentialAdmission(source,clock,issuer,acceptance);}
    @Override public Boundary bind(Jwt jwt){var boundary=nativeAdmission.bind(jwt);var risk=com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPip.bind(riskFacts);return ()->{try{risk.close();}finally{boundary.close();}};}
    @Override public void clear(){nativeAdmission.clear();}
}
