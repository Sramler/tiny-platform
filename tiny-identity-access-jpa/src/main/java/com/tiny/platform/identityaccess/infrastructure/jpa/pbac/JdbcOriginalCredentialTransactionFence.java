package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;
import com.tiny.platform.identityaccess.application.port.*;
import javax.sql.DataSource;
import java.time.*;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
/** Reuses the production strong-state/material/realm fence, preserving original deadlines and proof origin. */
public final class JdbcOriginalCredentialTransactionFence implements OriginalCredentialTransactionFence {
 private final JdbcTemplate jdbc;private final Clock clock;private final ZoneId storedTimeZone;
 public JdbcOriginalCredentialTransactionFence(DataSource source,Clock clock,ZoneId storedTimeZone){this.jdbc=new JdbcTemplate(Objects.requireNonNull(source));this.clock=Objects.requireNonNull(clock);this.storedTimeZone=Objects.requireNonNull(storedTimeZone);}
 public void guardUntil(Instant observedAt,Instant validUntil){
  if(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()||!org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive())throw new IllegalStateException("Risk deadline requires owned transaction");
  Runnable check=()->{var now=clock.instant();if(now.isBefore(observedAt)||!now.isBefore(validUntil))throw new VerifiedCredentialContext.Rejected("Trusted risk phase expired");};check.run();
  org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){public void beforeCommit(boolean readOnly){check.run();}});
 }
 public void lockOriginal(VerifiedCredentialContext.Snapshot expected){
  if(!Objects.requireNonNull(expected).equals(VerifiedCredentialContext.current()))throw new VerifiedCredentialContext.Rejected("Original admitted proof changed");
  JdbcVerifiedCredentialFence.lock(jdbc,expected.subjectId(),expected.tenantId(),expected.scopeType(),expected.scopeId(),clock,storedTimeZone);
 }
}
