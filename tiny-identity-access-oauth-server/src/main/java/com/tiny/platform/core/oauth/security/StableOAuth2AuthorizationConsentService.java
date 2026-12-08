package com.tiny.platform.core.oauth.security;

import com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Objects;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsent;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Spring receives the current principal name. Persistent consent belongs to the issuer and stable account. */
public final class StableOAuth2AuthorizationConsentService implements OAuth2AuthorizationConsentService {
    private record Key(byte[] issuer, long userId) {}

    private final JdbcTemplate jdbc;
    private final JsonMapper mapper;
    private final CredentialAuthenticationAcceptance admission;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public StableOAuth2AuthorizationConsentService(JdbcTemplate jdbc, JsonMapper mapper,
            CredentialAuthenticationAcceptance admission, PlatformTransactionManager manager, Clock clock) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.admission = admission;
        this.transaction = new TransactionTemplate(manager);
        this.clock = clock;
    }

    @Override
    public OAuth2AuthorizationConsent findById(String clientId, String principalName) {
        return withCurrentSubject(principalName, key -> jdbc.query("""
            SELECT authorities FROM oauth2_issuer_subject_consent
            WHERE issuer_key=? AND registered_client_id=? AND user_id=?
            """, rs -> {
                if (!rs.next()) return null;
                var consent = OAuth2AuthorizationConsent.withId(clientId, principalName);
                var authorities = mapper.readTree(rs.getString(1));
                if (!authorities.isArray()) throw rejected();
                for (var authority : authorities) {
                    if (!authority.isString() || authority.asString().isBlank()) throw rejected();
                    consent.authority(new SimpleGrantedAuthority(authority.asString()));
                }
                return consent.build();
            }, key.issuer(), clientId, key.userId()));
    }

    @Override
    public void save(OAuth2AuthorizationConsent consent) {
        var encoded = mapper.createArrayNode();
        consent.getAuthorities().stream().map(GrantedAuthority::getAuthority).sorted().forEach(encoded::add);
        String authorities = mapper.writeValueAsString(encoded);
        withCurrentSubject(consent.getPrincipalName(), key -> jdbc.update("""
            INSERT INTO oauth2_issuer_subject_consent (issuer_key,registered_client_id,user_id,authorities)
            VALUES (?,?,?,?)
            ON DUPLICATE KEY UPDATE authorities=?
            """, key.issuer(), consent.getRegisteredClientId(), key.userId(), authorities, authorities));
    }

    @Override
    public void remove(OAuth2AuthorizationConsent consent) {
        withCurrentSubject(consent.getPrincipalName(), key -> jdbc.update("""
            DELETE FROM oauth2_issuer_subject_consent
            WHERE issuer_key=? AND registered_client_id=? AND user_id=?
            """, key.issuer(), consent.getRegisteredClientId(), key.userId()));
    }

    private <T> T withCurrentSubject(String principalName, Function<Key,T> work) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        var server = AuthorizationServerContextHolder.getContext();
        String identifier = server == null ? null : server.getIssuer();
        if (!(authentication instanceof MultiFactorAuthenticationToken token) || !token.isAuthenticated()
                || principalName == null || !Objects.equals(token.getName(), principalName) || identifier == null) {
            throw rejected();
        }
        var original = token.getOriginalAuthentication();
        byte[] issuer = identifier.getBytes(StandardCharsets.UTF_8);
        if (original == null || original.kind() != VerifiedCredentialContext.Kind.REQUEST
                || original.subjectId() <= 0 || issuer.length == 0 || issuer.length > 2048) {
            throw rejected();
        }
        try {
            return transaction.execute(status -> {
                var deadline = admission.lockOriginalWithinTransaction(original);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) {
                        if (!clock.instant().isBefore(deadline)) throw rejected();
                    }
                });
                return work.apply(new Key(issuer, original.subjectId()));
            });
        } catch (VerifiedCredentialContext.Rejected invalid) {
            throw rejected();
        }
    }

    private static OAuth2AuthenticationException rejected() {
        return new OAuth2AuthenticationException(OAuth2ErrorCodes.ACCESS_DENIED);
    }
}
