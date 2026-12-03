package com.tiny.platform.infrastructure.export.demo;

import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;

/** Ends only unused, fixed-deadline reservations. Does not execute a business command or mint authority. */
final class NativeDemoReservationExpiry {
    static final String ELIGIBLE="status='PREPARING' AND reservation_expires_at IS NOT NULL AND reservation_expires_at<=? AND delegation_id IS NULL AND staged_rows=0 AND lease_token=0 AND lease_owner IS NULL AND lease_until IS NULL AND authority_until IS NULL";
    record Expired(UUID generation,long owner,String scopeType,Long scopeId,String inputHash,Instant deadline,long revision) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ZoneId zone;
    private final java.util.function.Consumer<Expired> audit;
    NativeDemoReservationExpiry(DataSource source,PlatformTransactionManager manager,Clock clock,ZoneId zone,java.util.function.Consumer<Expired> audit){
        this.jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.tx=new TransactionTemplate(manager);tx.setTimeout(10);
        this.clock=Objects.requireNonNull(clock);this.zone=Objects.requireNonNull(zone);this.audit=Objects.requireNonNull(audit);
    }
    @Scheduled(fixedDelayString="${tiny.demo.native.reservation-expiry-millis:10000}")
    void expire(){tx.executeWithoutResult(status->expireHeld());}
    void expireHeld(){
        var now=LocalDateTime.ofInstant(clock.instant(),zone);
        // The generation row is the same serialization anchor used by prepare, commit and manual cancellation.
        for(var row:jdbc.queryForList("SELECT id,subject_id,scope_type,scope_id,input_hash,reservation_expires_at,revision FROM native_demo_usage_generation WHERE "+ELIGIBLE+" ORDER BY reservation_expires_at,id LIMIT 32 FOR UPDATE SKIP LOCKED",now)){
            String id=row.get("id").toString();
            if(jdbc.queryForObject("SELECT COUNT(*) FROM demo_export_usage WHERE generation_id=?",Long.class,id)!=0)continue;
            long revision=((Number)row.get("revision")).longValue();
            int changed=jdbc.update("UPDATE native_demo_usage_generation SET status='CANCELLED',revision=revision+1 WHERE id=? AND revision=? AND "+ELIGIBLE,id,revision,now);
            if(changed==0)continue;
            if(changed!=1)throw new IllegalStateException("Reservation expiry CAS affected unexpected rows");
            Object date=row.get("reservation_expires_at");
            Instant deadline=(date instanceof java.sql.Timestamp value?value.toLocalDateTime():(LocalDateTime)date).atZone(zone).toInstant();
            audit.accept(new Expired(UUID.fromString(id),((Number)row.get("subject_id")).longValue(),row.get("scope_type").toString(),row.get("scope_id")==null?null:((Number)row.get("scope_id")).longValue(),row.get("input_hash").toString(),deadline,revision));
        }
    }
}
