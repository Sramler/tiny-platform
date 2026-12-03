package com.tiny.platform.core.oauth.security;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public final class JdbcOidcSubjectBindings implements OidcSubjectBindings {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate allocation;

    public JdbcOidcSubjectBindings(DataSource source) {
        jdbc = new JdbcTemplate(source);
        allocation = new TransactionTemplate(new DataSourceTransactionManager(source));
        allocation.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        allocation.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override public String resolve(String issuer, long verifiedUserId) {
        if (issuer == null || issuer.isBlank() || verifiedUserId <= 0) throw new IllegalArgumentException("Verified issuer and user required");
        byte[] key = issuer.getBytes(StandardCharsets.UTF_8);
        if (key.length > 2048) throw new IllegalArgumentException("Issuer exceeds the binding key length");
        String existing = subject(key, verifiedUserId);
        if (existing != null) return existing;
        return allocation.execute(status -> {
            // Reading the cutoff must also succeed for a newly reviewed issuer.
            long cutoff = jdbc.queryForObject("SELECT existing_user_through FROM oidc_subject_cutover WHERE id = 1", Long.class);
            if (verifiedUserId <= cutoff && jdbc.queryForObject(
                    "SELECT COUNT(*) FROM oidc_subject_new_issuer WHERE issuer_key = ?", Long.class, key) == 0) {
                String reviewed = subject(key, verifiedUserId);
                if (reviewed != null) return reviewed;
                throw new OAuth2AuthenticationException(new OAuth2Error(OAuth2ErrorCodes.INVALID_GRANT,
                        "Existing OIDC subject requires verified account linkage", null));
            }
            String generated = UUID.randomUUID().toString();
            try {
                jdbc.update("INSERT INTO oidc_subject_binding (issuer_key, user_id, subject_key, source_kind, evidence_ref) VALUES (?, ?, ?, ?, ?)",
                        key, verifiedUserId, generated.getBytes(StandardCharsets.US_ASCII), "FIRST_ISSUANCE", "native-oidc-issuance");
                return generated;
            } catch (DuplicateKeyException concurrent) {
                String winner = subject(key, verifiedUserId);
                if (winner == null) throw concurrent;
                return winner;
            }
        });
    }

    private String subject(byte[] issuer, long userId) {
        return jdbc.query("SELECT subject_key FROM oidc_subject_binding WHERE issuer_key = ? AND user_id = ?",
                rs -> rs.next() ? new String(rs.getBytes(1), StandardCharsets.US_ASCII) : null, issuer, userId);
    }
}
