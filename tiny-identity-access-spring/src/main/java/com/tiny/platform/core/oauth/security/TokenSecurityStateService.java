package com.tiny.platform.core.oauth.security;

import com.tiny.platform.identityaccess.domain.security.TokenSecurityState;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.core.oauth.tenant.TenantContextContract;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Service
public class TokenSecurityStateService {

    private static final String GLOBAL_SCOPE_TYPE = "GLOBAL";
    private static final LocalDateTime EPOCH = LocalDateTime.of(1970, 1, 1, 0, 0);

    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final Clock clock;

    @Autowired
    public TokenSecurityStateService(NamedParameterJdbcTemplate jdbcTemplate) {
        this(jdbcTemplate, Clock.systemUTC());
    }

    TokenSecurityStateService(NamedParameterJdbcTemplate jdbcTemplate, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    public TokenSecurityState resolveEffectiveState(Long userId,
                                                    Long activeTenantId,
                                                    String activeScopeType,
                                                    Long activeScopeId) {
        if (userId == null || userId <= 0) {
            return null;
        }
        TokenSecurityScope globalScope = TokenSecurityScope.global(userId);
        TokenSecurityScope scoped = TokenSecurityScope.of(userId, activeTenantId, activeScopeType, activeScopeId);
        var states = readEffectiveRows(scoped);
        if (!states.containsKey(GLOBAL_SCOPE_TYPE) || !states.containsKey(scoped.scopeType())) {
            if (!states.containsKey(GLOBAL_SCOPE_TYPE)) insertInitialState(globalScope);
            if (!states.containsKey(scoped.scopeType())) insertInitialState(scoped);
            states = readEffectiveRows(scoped);
        }
        TokenSecurityRow global = states.get(GLOBAL_SCOPE_TYPE);
        TokenSecurityRow scope = states.get(scoped.scopeType());
        if (global == null || scope == null) throw new IllegalStateException("token security state initialization failed");
        return com.tiny.platform.identityaccess.domain.security.TokenSecurityStates.effective(
                userId, scoped.tenantId(), scoped.scopeType(), scoped.scopeId(),
                global.tokenVersion(), scope.tokenVersion(), global.tokenNotBefore(), scope.tokenNotBefore());
    }

    public TokenSecurityState revokeAllUserTokens(Long userId, String reason, Long actorUserId) {
        if (userId == null || userId <= 0) {
            return null;
        }
        bump(TokenSecurityScope.global(userId), reason, actorUserId);
        return resolveEffectiveState(userId, null, GLOBAL_SCOPE_TYPE, null);
    }

    public TokenSecurityState revokeCurrentScopeTokens(Long userId, String reason, Long actorUserId) {
        return revokeScopedTokens(
            userId,
            TenantContext.isPlatformScope() ? null : TenantContext.getActiveTenantId(),
            TenantContext.isPlatformScope()
                ? TenantContextContract.SCOPE_TYPE_PLATFORM
                : TenantContextContract.SCOPE_TYPE_TENANT,
            TenantContext.isPlatformScope() ? null : TenantContext.getActiveTenantId(),
            reason,
            actorUserId
        );
    }

    public TokenSecurityState revokeScopedTokens(Long userId,
                                                 Long activeTenantId,
                                                 String activeScopeType,
                                                 Long activeScopeId,
                                                 String reason,
                                                 Long actorUserId) {
        if (userId == null || userId <= 0) {
            return null;
        }
        TokenSecurityScope scope = TokenSecurityScope.of(userId, activeTenantId, activeScopeType, activeScopeId);
        bump(scope, reason, actorUserId);
        return resolveEffectiveState(userId, activeTenantId, scope.scopeType(), scope.scopeId());
    }

    private Map<String, TokenSecurityRow> readEffectiveRows(TokenSecurityScope scope) {
        return jdbcTemplate.query("""
                SELECT (scope_type = 'GLOBAL') AS global_scope, token_version, token_not_before
                FROM user_token_security_state
                WHERE user_id = :userId AND (
                    (normalized_tenant_id = 0 AND scope_type = 'GLOBAL' AND normalized_scope_id = 0)
                    OR (normalized_tenant_id = :normalizedTenantId AND scope_type = :scopeType
                        AND normalized_scope_id = :normalizedScopeId)
                )
                """, params(scope), (ResultSetExtractor<Map<String, TokenSecurityRow>>) rs -> {
                    var rows = new HashMap<String, TokenSecurityRow>(2);
                    while (rs.next()) {
                        rows.put(rs.getBoolean("global_scope") ? GLOBAL_SCOPE_TYPE : scope.scopeType(), new TokenSecurityRow(
                                rs.getLong("token_version"), rs.getObject("token_not_before", LocalDateTime.class)));
                    }
                    return rows;
                });
    }

    private void insertInitialState(TokenSecurityScope scope) {
        jdbcTemplate.update(
            """
            INSERT IGNORE INTO `user_token_security_state` (
              `user_id`,
              `tenant_id`,
              `scope_type`,
              `scope_id`,
              `token_version`,
              `token_not_before`,
              `reason`,
              `created_by`,
              `created_at`,
              `updated_by`,
              `updated_at`
            ) VALUES (
              :userId,
              :tenantId,
              :scopeType,
              :scopeId,
              1,
              :tokenNotBefore,
              'initial',
              NULL,
              NOW(),
              NULL,
              NOW()
            )
            """,
            params(scope).addValue("tokenNotBefore", EPOCH)
        );
    }

    private TokenSecurityRow bump(TokenSecurityScope scope, String reason, Long actorUserId) {
        LocalDateTime now = LocalDateTime.now(clock);
        jdbcTemplate.update(
            """
            INSERT INTO `user_token_security_state` (
              `user_id`,
              `tenant_id`,
              `scope_type`,
              `scope_id`,
              `token_version`,
              `token_not_before`,
              `reason`,
              `created_by`,
              `created_at`,
              `updated_by`,
              `updated_at`
            ) VALUES (
              :userId,
              :tenantId,
              :scopeType,
              :scopeId,
              2,
              :tokenNotBefore,
              :reason,
              :actorUserId,
              NOW(),
              :actorUserId,
              NOW()
            )
            ON DUPLICATE KEY UPDATE
              `token_version` = `token_version` + 1,
              `token_not_before` = VALUES(`token_not_before`),
              `reason` = VALUES(`reason`),
              `updated_by` = VALUES(`updated_by`),
              `updated_at` = NOW()
            """,
            params(scope)
                .addValue("tokenNotBefore", now)
                .addValue("reason", normalizeReason(reason))
                .addValue("actorUserId", actorUserId)
        );
        return find(scope).orElseThrow(() -> new IllegalStateException("token security state bump failed"));
    }

    private Optional<TokenSecurityRow> find(TokenSecurityScope scope) {
        return jdbcTemplate.query(
                """
                SELECT `token_version`, `token_not_before`
                FROM `user_token_security_state`
                WHERE `user_id` = :userId
                  AND `normalized_tenant_id` = :normalizedTenantId
                  AND `scope_type` = :scopeType
                  AND `normalized_scope_id` = :normalizedScopeId
                LIMIT 1
                """,
                params(scope),
                (rs, rowNum) -> new TokenSecurityRow(
                    rs.getLong("token_version"),
                    rs.getObject("token_not_before", LocalDateTime.class)
                )
            )
            .stream()
            .findFirst();
    }

    private MapSqlParameterSource params(TokenSecurityScope scope) {
        return new MapSqlParameterSource()
            .addValue("userId", scope.userId())
            .addValue("tenantId", scope.tenantId())
            .addValue("normalizedTenantId", normalizeId(scope.tenantId()))
            .addValue("scopeType", scope.scopeType())
            .addValue("scopeId", scope.scopeId())
            .addValue("normalizedScopeId", normalizeId(scope.scopeId()));
    }

    private static long normalizeId(Long value) {
        return value == null ? 0L : value;
    }

    private static String normalizeReason(String reason) {
        if (!StringUtils.hasText(reason)) {
            return "unspecified";
        }
        String normalized = reason.trim();
        return normalized.length() > 128 ? normalized.substring(0, 128) : normalized;
    }

    private record TokenSecurityScope(Long userId, Long tenantId, String scopeType, Long scopeId) {
        static TokenSecurityScope global(Long userId) {
            return new TokenSecurityScope(userId, null, GLOBAL_SCOPE_TYPE, null);
        }

        static TokenSecurityScope of(Long userId, Long activeTenantId, String activeScopeType, Long activeScopeId) {
            String scopeType = StringUtils.hasText(activeScopeType)
                ? activeScopeType.trim().toUpperCase(Locale.ROOT)
                : activeTenantId == null || activeTenantId <= 0
                    ? TenantContextContract.SCOPE_TYPE_PLATFORM
                    : TenantContextContract.SCOPE_TYPE_TENANT;
            if (GLOBAL_SCOPE_TYPE.equals(scopeType) || TenantContextContract.SCOPE_TYPE_PLATFORM.equals(scopeType)) {
                return new TokenSecurityScope(userId, null, TenantContextContract.SCOPE_TYPE_PLATFORM, null);
            }
            Long tenantId = activeTenantId;
            Long scopeId = activeScopeId;
            if (TenantContextContract.SCOPE_TYPE_TENANT.equals(scopeType)) {
                scopeId = scopeId != null && scopeId > 0 ? scopeId : tenantId;
            }
            return new TokenSecurityScope(userId, tenantId, scopeType, scopeId);
        }
    }

    private record TokenSecurityRow(long tokenVersion, LocalDateTime tokenNotBefore) {
    }
}
