package com.tiny.platform.application.config;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities;
import com.tiny.platform.core.oauth.security.CurrentSubjectIdentity;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.idempotent.core.context.IdempotentExecutionContextProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.util.StringUtils;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(IdempotentHostConfiguration.Compatibility.class)
public class IdempotentHostConfiguration {

    @ConfigurationProperties("tiny.idempotent")
    public record Compatibility(Map<Long, List<String>> legacyActorAliases) {
        public Compatibility {
            legacyActorAliases = legacyActorAliases == null ? Map.of() : Map.copyOf(legacyActorAliases);
        }
    }

    @Bean
    @ConditionalOnMissingBean(IdempotentExecutionContextProvider.class)
    IdempotentExecutionContextProvider idempotentExecutionContextProvider(Compatibility compatibility) {
        return new IdempotentExecutionContextProvider() {
            @Override
            public Long activeTenantId() {
                Long tenantId = TenantContext.getActiveTenantId();
                return tenantId != null && tenantId > 0 ? tenantId : null;
            }

            @Override
            public String actorId() {
                Authentication authentication = currentAuthentication();
                Long account = authenticatedAccount(authentication);
                return account == null ? previousActor(authentication) : account.toString();
            }

            @Override
            public List<String> legacyActorIds() {
                Authentication authentication = currentAuthentication();
                Long account = authenticatedAccount(authentication);
                if (account == null) return List.of();

                var aliases = new LinkedHashSet<String>();
                aliases.add(account.toString());
                String previous = previousActor(authentication);
                if (StringUtils.hasText(previous)) aliases.add(previous);
                // Needed when a bearer retries a Session operation, or a login name has since changed.
                if (authentication instanceof JwtAuthenticationToken bearer) {
                    String username = bearer.getToken().getClaimAsString("username");
                    if (StringUtils.hasText(username)) aliases.add(username);
                } else if (authentication.getDetails() instanceof SecurityUser user) {
                    aliases.add(user.getUsername());
                } else if (authentication.getPrincipal() instanceof UserDetails user) {
                    aliases.add(user.getUsername());
                }
                aliases.addAll(compatibility.legacyActorAliases().getOrDefault(account, List.of()));
                aliases.removeIf(alias -> !StringUtils.hasText(alias));
                return List.copyOf(aliases);
            }
        };
    }

    private static Authentication currentAuthentication() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication instanceof AnonymousAuthenticationToken
                || !authentication.isAuthenticated() && !AuthenticationFactorAuthorities.hasAnyFactor(authentication)) {
            return null;
        }
        return authentication;
    }

    private static Long authenticatedAccount(Authentication authentication) {
        return authentication != null && authentication.isAuthenticated() ? CurrentSubjectIdentity.resolveUserId(authentication) : null;
    }

    private static String previousActor(Authentication authentication) {
        if (authentication == null) return null;
        if (authentication instanceof JwtAuthenticationToken bearer) {
            for (String name : List.of("user_id", "uid", "username", "sub")) {
                String value = bearer.getToken().getClaimAsString(name);
                if (StringUtils.hasText(value)) return value;
            }
            return null;
        }
        if (authentication.getPrincipal() instanceof SecurityUser user && user.getUserId() != null) {
            return user.getUserId().toString();
        }
        if (authentication.getPrincipal() instanceof UserDetails user) return user.getUsername();
        return authentication.getPrincipal() instanceof String name && StringUtils.hasText(name)
                && !"anonymousUser".equalsIgnoreCase(name) ? name : null;
    }
}
