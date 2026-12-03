package com.tiny.platform.core.oauth.security.pbac;

import com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcActiveScopeCredentialAcceptance;
import java.time.Clock;
import java.time.ZoneId;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods=false)
public class ActiveScopeCredentialAcceptanceConfiguration {
    @Bean public ActiveScopeCredentialAcceptance activeScopeCredentialAcceptance(DataSource source,
            @Value("${tiny.pbac.stored-time-zone}") String zone) {
        return new JdbcActiveScopeCredentialAcceptance(source,Clock.systemUTC(),ZoneId.of(zone));
    }
}
