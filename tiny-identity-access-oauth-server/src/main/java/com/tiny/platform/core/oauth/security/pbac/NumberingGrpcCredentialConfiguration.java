package com.tiny.platform.core.oauth.security.pbac;
import com.tiny.platform.numbering.grpc.server.NumberingGrpcCredentialAdmission;
import java.time.Clock;
import javax.sql.DataSource;
import com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(prefix="tiny.numbering.grpc",name="enabled",havingValue="true")
public class NumberingGrpcCredentialConfiguration {
    @Bean public NumberingGrpcCredentialAdmission numberingGrpcCredentialAdmission(DataSource source,@org.springframework.beans.factory.annotation.Value("${tiny.numbering.grpc.issuer}")String issuer,CredentialAuthenticationAcceptance acceptance,com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort riskFacts){return new JdbcNumberingGrpcCredentialAdmission(source,Clock.systemUTC(),issuer,acceptance,riskFacts);}
}
