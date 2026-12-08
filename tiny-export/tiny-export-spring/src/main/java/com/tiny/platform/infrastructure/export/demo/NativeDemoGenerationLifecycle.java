package com.tiny.platform.infrastructure.export.demo;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;

/** Routing hints never grant execution. Cleanup has its own independently authorized rejection state. */
final class NativeDemoGenerationLifecycle {
 private static final int BATCH_SIZE = 8;
 private static final int MAX_CLEANUP_BATCHES_PER_DISPATCH = 8;
 private final NativeDemoDispatchDiagnostics diagnostics;
 private final JdbcTemplate jdbc;
 private final JdbcNativeDemoGenerationWorker worker;
 private final JdbcNativeDemoGenerationCleanup technical;
 private final Executor executor;
 private final Clock clock;
 private final ZoneId zone;
 private final Set<UUID> local=ConcurrentHashMap.newKeySet();
 private boolean cleanupFirst;
 NativeDemoGenerationLifecycle(DataSource source,JdbcNativeDemoGenerationWorker worker,JdbcNativeDemoGenerationCleanup technical,Executor executor,Clock clock,ZoneId zone,NativeDemoDispatchDiagnostics diagnostics){
  this.diagnostics=Objects.requireNonNull(diagnostics);jdbc=new JdbcTemplate(Objects.requireNonNull(source));jdbc.setQueryTimeout(5);
  this.worker=Objects.requireNonNull(worker);this.technical=Objects.requireNonNull(technical);this.executor=Objects.requireNonNull(executor);this.clock=Objects.requireNonNull(clock);this.zone=zone;
 }
 @Scheduled(fixedDelayString="${tiny.demo.native.poll-millis:1000}") void poll(){
  var now=LocalDateTime.ofInstant(clock.instant(),zone);
  boolean first=cleanupFirst;
  cleanupFirst=!first;
  // Both phases share a bounded executor. Alternate the first phase so either backlog can make progress.
  pollPhase(now,first);
  pollPhase(now,!first);
 }
 private void pollPhase(LocalDateTime now,boolean cleanup){
  // An accepted task can still be PENDING until its executor starts. Scan past those tasks.
  int candidateLimit = BATCH_SIZE + local.size();
  var rows=cleanup
    ? jdbc.queryForList("SELECT * FROM native_demo_usage_generation WHERE "+NativeDemoDispatchDiagnostics.cleanupCandidate()+" AND ((status='PENDING' AND authority_until<=?) OR (status='RUNNING' AND lease_until<=?) OR (status IN('FAILED','EXPIRED') AND EXISTS(SELECT 1 FROM demo_export_usage private_rows WHERE private_rows.generation_id=native_demo_usage_generation.id))) ORDER BY created_at,id LIMIT ?",now,now,now,candidateLimit)
    : jdbc.queryForList("SELECT * FROM native_demo_usage_generation WHERE "+NativeDemoDispatchDiagnostics.candidate()+" AND status='PENDING' AND authority_until>? ORDER BY created_at,id LIMIT ?",now,now,candidateLimit);
  int admitted=0;
  for(var row:rows){
   UUID id=UUID.fromString(row.get("id").toString());
   if(local.contains(id))continue;
   if(!submit(id,row,cleanup)||++admitted==BATCH_SIZE)break;
  }
 }

 private boolean submit(UUID id,Map<String,Object> row,boolean cleanup){
  if(!local.add(id))return true;
  try{executor.execute(()->{
   clear();
   try{
    if(!cleanup){worker.execute(id,technical,diagnostics);return;}
    String phase=row.get("status").toString();
    if(phase.equals("PENDING")){
     diagnostics.attemptCleanup(id,Set.of("PENDING"),null,0,()->{technical.expire(id);return null;});return;
    }
    if(row.get("lease_owner")==null||((Number)row.get("lease_token")).longValue()<1)return;
    UUID owner=UUID.fromString(row.get("lease_owner").toString());long epoch=((Number)row.get("lease_token")).longValue();
    if(phase.equals("RUNNING"))diagnostics.attemptCleanup(id,Set.of("RUNNING"),owner,epoch,()->{technical.failExpiredLease(id,owner,epoch);return null;});
    // Continue only after a committed batch. Each next batch obtains its own authority and transaction.
    for(int batch=0;batch<MAX_CLEANUP_BATCHES_PER_DISPATCH&&!Thread.currentThread().isInterrupted();batch++){
     int removed=diagnostics.attemptCleanup(id,Set.of("FAILED","EXPIRED"),owner,epoch,()->technical.cleanup(id,owner,epoch));
     if(removed==0)break;
    }
   }catch(RuntimeException failure){
    var frames=failure.getStackTrace();
    String origin=frames.length==0?"unavailable":frames[0].toString();
    String caller=frames.length<2?"unavailable":frames[1].toString();
    String stage=frames.length<3?"unavailable":frames[2].toString();
    org.slf4j.LoggerFactory.getLogger(NativeDemoGenerationLifecycle.class).warn(
            "Native generation {} rejected for {} ({}, origin={}, caller={}, stage={})",
            cleanup?"cleanup":"execution",id,failure.getClass().getSimpleName(),origin,caller,stage);
   }finally{clear();local.remove(id);}
  });}catch(RejectedExecutionException saturated){local.remove(id);return false;}
  return true;
 }
 private static void clear(){com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();org.springframework.security.core.context.SecurityContextHolder.clearContext();com.tiny.platform.core.oauth.tenant.TenantContext.clear();}
}
