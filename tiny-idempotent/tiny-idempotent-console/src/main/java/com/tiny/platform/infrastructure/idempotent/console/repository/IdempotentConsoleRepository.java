package com.tiny.platform.infrastructure.idempotent.console.repository;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
/** Runtime blacklist lookup only; governance reads and writes belong to final PBAC executors. */
public class IdempotentConsoleRepository {
    private static final String BLACKLIST_TABLE="sys_idempotent_blacklist";
    private final JdbcTemplate jdbcTemplate;
    public IdempotentConsoleRepository(JdbcTemplate jdbcTemplate){this.jdbcTemplate=jdbcTemplate;}
    /**
     * 检查 key 是否在黑名单中（精确匹配或前缀匹配）
     */
    public boolean isBlacklisted(String fullKey) {
        if (fullKey == null || fullKey.isEmpty()) {
            return false;
        }
        List<String> patterns = jdbcTemplate.queryForList(
            "SELECT key_pattern FROM " + BLACKLIST_TABLE,
            String.class
        );
        return isBlacklisted(fullKey, patterns);
    }

    /**
     * 检查 key 是否匹配任一黑名单模式（精确匹配或前缀匹配，% 表示通配）
     */
    public static boolean isBlacklisted(String fullKey, List<String> patterns) {
        if (fullKey == null || fullKey.isEmpty()) {
            return false;
        }
        for (String pattern : patterns) {
            if (pattern == null) continue;
            if (fullKey.equals(pattern)) return true;
            if (pattern.endsWith("%")) {
                String prefix = pattern.substring(0, pattern.length() - 1);
                if (fullKey.startsWith(prefix)) return true;
            } else if (fullKey.startsWith(pattern)) {
                return true;
            }
        }
        return false;
    }
}
