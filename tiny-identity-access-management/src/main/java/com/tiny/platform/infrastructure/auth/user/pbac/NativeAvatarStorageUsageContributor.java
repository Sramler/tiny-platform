package com.tiny.platform.infrastructure.auth.user.pbac;
import com.tiny.platform.tenantmanagement.application.port.TenantStorageUsageContributor;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
/** Physical retained scoped bytes, including inactive members; current locking read avoids old RR snapshots. */
public final class NativeAvatarStorageUsageContributor implements TenantStorageUsageContributor {
    private final JdbcTemplate jdbc;
    public NativeAvatarStorageUsageContributor(DataSource source){jdbc=new JdbcTemplate(Objects.requireNonNull(source));jdbc.setQueryTimeout(5);}
    public String contributionId(){return "scoped-avatar";}
    public long retainedBytes(long tenantId){
        if(tenantId<=0||!TransactionSynchronizationManager.isActualTransactionActive()||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),TransactionDefinition.ISOLATION_REPEATABLE_READ))throw new IllegalStateException("Owned exact tenant repeatable-read storage transaction required");
        if(jdbc.queryForList("SELECT id FROM tenant WHERE id=? FOR UPDATE",Long.class,tenantId).size()!=1)throw new IllegalStateException("Exact tenant quota root required");
        // Every avatar mutation holds this same tenant root. A current aggregate retains
        // the real byte contributors and their range locks, without materializing or capping
        // the number of members whose stored images legitimately contribute to the quota.
        var usage=jdbc.queryForMap("SELECT COALESCE(SUM(OCTET_LENGTH(content_bytes)),0) total_bytes,"
            +"COALESCE(SUM(CASE WHEN content_bytes IS NULL OR OCTET_LENGTH(content_bytes)<1 OR OCTET_LENGTH(content_bytes)>1048576 THEN 1 ELSE 0 END),0) invalid_sizes "
            +"FROM user_scope_avatar WHERE scope_type='TENANT' AND tenant_id=? AND present=1 FOR SHARE",tenantId);
        if(exact(usage.get("invalid_sizes"))!=0)throw new IllegalStateException("Invalid retained scoped image size");
        return exact(usage.get("total_bytes"));
    }
    private static long exact(Object value){
        if(!(value instanceof Number))throw new IllegalStateException("Invalid retained scoped image aggregate");
        try{long result=new java.math.BigDecimal(value.toString()).longValueExact();if(result<0)throw new ArithmeticException("Negative image size");return result;}
        catch(NumberFormatException|ArithmeticException invalid){throw new IllegalStateException("Invalid retained scoped image aggregate",invalid);}
    }
}
