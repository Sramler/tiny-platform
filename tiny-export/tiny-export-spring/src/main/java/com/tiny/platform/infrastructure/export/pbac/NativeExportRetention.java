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
  String deliveryDue = """
      (delivery_state IN ('DELIVERED','SYNC_INTERRUPTED')
       OR (delivery_state='SYNC_OPEN' AND authority_until<=?))
      AND (status='PENDING' OR (status='PUBLISHED' AND NOT EXISTS (
        SELECT 1 FROM pbac_export_download d WHERE d.job_id=pbac_export_job.id
        AND d.status<>'EXPIRED' AND d.expires_at>?
      )))
      """;
  var rows = jdbc.queryForList("SELECT id,status,lease_owner,lease_token,delivery_state,(" + deliveryDue + ") AS delivery_due,"
      + NativeExportRetentionRecovery.REVIEWED_TEST_DISPOSAL + " AS reviewed_test_disposal FROM pbac_export_job WHERE "
      + NativeExportPhaseDiagnostics.Phase.RETENTION.due()
      + " AND ((status='PENDING' AND authority_until<=?) OR (status='RUNNING' AND lease_until<=?)"
      + " OR (status='PUBLISHED' AND expires_at<=?) OR (status IN('FAILED','EXPIRED') AND storage_reservation_bytes>0)"
      + " OR (" + deliveryDue + ")) ORDER BY expires_at,id LIMIT 16", now, now, now, now, now, now, now, now);
  int completed = 0;
  for (var row : rows) {
   UUID id = UUID.fromString(row.get("id").toString());
   long epoch = ((Number) row.get("lease_token")).longValue();
   String phase = row.get("status").toString();
   String owner = Objects.toString(row.get("lease_owner"), null);
   boolean terminalDelivery = NativeExportTechnicalOperations.terminalDelivery((String) row.get("delivery_state"));
   try {
    if (flag(row.get("delivery_due"))) {
     boolean[] retired = {false};
     technical.retentionAttempt(id, Set.of(phase), owner, epoch,
         () -> retired[0] = technical.retireDelivery(id, phase, epoch));
     if (retired[0] && drain(id, null, epoch, "EXPIRED")) completed++;
     continue;
    }
    if ("EXPIRED".equals(phase) && terminalDelivery) {
     if (drain(id, null, epoch, "EXPIRED")) completed++;
     continue;
    }
    boolean ready = switch (phase) {
     case "PENDING" -> technical.retentionAttempt(id, Set.of(phase), owner, epoch, () -> technical.expire(id));
     case "RUNNING" -> technical.retentionAttempt(id, Set.of(phase), owner, epoch, () ->
         technical.failExpiredLease(id, UUID.fromString(owner), epoch));
     case "PUBLISHED" -> technical.retentionAttempt(id, Set.of(phase), owner, epoch, () -> technical.retire(id));
     default -> true;
    };
    boolean reviewedDisposal = "EXPIRED".equals(phase) && flag(row.get("reviewed_test_disposal"));
    if (ready && Set.of("PENDING", "PUBLISHED", "EXPIRED").contains(phase) && !reviewedDisposal) {
     if (technical.retentionAttempt(id, Set.of("EXPIRED"), owner, epoch, () -> technical.cleanup(id, epoch))) completed++;
    } else if (ready && drain(id, owner, epoch, reviewedDisposal ? "EXPIRED" : "FAILED")) {
     completed++;
    }
   } catch (Exception failure) {
    org.slf4j.LoggerFactory.getLogger(NativeExportRetention.class)
        .warn("Native export retention deferred for {} ({})", id, failure.getClass().getSimpleName());
   }
  }
  return completed;
 }
 private static boolean flag(Object value) {
  return Set.of("1", "true").contains(Objects.toString(value, ""));
 }
 private boolean drain(UUID id, String owner, long epoch, String phase) throws Exception {
  boolean cleaned = false;
  // Each call owns and commits a bounded batch before the next attempt.
  for (int batch = 0; batch < 512; batch++) {
   int[] affected = {0};
   if (!technical.retentionAttempt(id, Set.of(phase), owner, epoch,
       () -> affected[0] = technical.cleanup(id, epoch))) break;
   cleaned = true;
   if (affected[0] == 0) break;
  }
  return cleaned;
 }

}
