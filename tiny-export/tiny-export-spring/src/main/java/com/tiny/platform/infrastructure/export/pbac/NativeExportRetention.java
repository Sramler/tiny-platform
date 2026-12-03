package com.tiny.platform.infrastructure.export.pbac;
import java.time.*;import java.util.*;import javax.sql.DataSource;import org.springframework.jdbc.core.JdbcTemplate;import org.springframework.transaction.support.TransactionSynchronizationManager;
/** Each terminal phase is a separately permitted technical service transaction; UUID receipts remain persistent. */
final class NativeExportRetention {
 private final JdbcTemplate jdbc;private final NativeExportTechnicalOperations technical;private final Clock clock;private final ZoneId zone;
 NativeExportRetention(DataSource source,NativeExportTechnicalOperations technical,Clock clock,ZoneId zone){jdbc=new JdbcTemplate(Objects.requireNonNull(source));jdbc.setQueryTimeout(10);this.technical=Objects.requireNonNull(technical);this.clock=Objects.requireNonNull(clock);this.zone=Objects.requireNonNull(zone);}
 int expire() {
  if (TransactionSynchronizationManager.isActualTransactionActive()) {
   throw new IllegalStateException("Independent bounded technical phases required");
  }
  var now = LocalDateTime.ofInstant(clock.instant(), zone);
  var rows = jdbc.queryForList("SELECT id,status,lease_owner,lease_token FROM pbac_export_job WHERE "
      + NativeExportPhaseDiagnostics.Phase.RETENTION.due()
      + " AND ((status='PENDING' AND authority_until<=?) OR (status='RUNNING' AND lease_until<=?)"
      + " OR (status='PUBLISHED' AND expires_at<=?) OR (status IN('FAILED','EXPIRED') AND storage_reservation_bytes>0))"
      + " ORDER BY expires_at,id LIMIT 16", now, now, now, now);
  int completed = 0;
  for (var row : rows) {
   UUID id = UUID.fromString(row.get("id").toString());
   long epoch = ((Number) row.get("lease_token")).longValue();
   String phase = row.get("status").toString();
   String owner = Objects.toString(row.get("lease_owner"), null);
   try {
    boolean ready = switch (phase) {
     case "PENDING" -> technical.retentionAttempt(id, Set.of(phase), owner, epoch, () -> technical.expire(id));
     case "RUNNING" -> technical.retentionAttempt(id, Set.of(phase), owner, epoch, () ->
         technical.failExpiredLease(id, UUID.fromString(owner), epoch));
     case "PUBLISHED" -> technical.retentionAttempt(id, Set.of(phase), owner, epoch, () -> technical.retire(id));
     default -> true;
    };
    if (ready && technical.retentionAttempt(id, Set.of("FAILED", "EXPIRED"), owner, epoch,
        () -> technical.cleanup(id, epoch))) completed++;
   } catch (Exception failure) {
    org.slf4j.LoggerFactory.getLogger(NativeExportRetention.class)
        .warn("Native export retention deferred for {} ({})", id, failure.getClass().getSimpleName());
   }
  }
  return completed;
 }
}
