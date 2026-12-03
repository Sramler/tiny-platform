package com.tiny.platform.infrastructure.scheduling.pbac;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingChain;
import com.tiny.platform.infrastructure.scheduling.service.QuartzSchedulerService;
import java.time.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Durable projection of committed configuration. This does not authorize task execution. */
public final class JdbcSchedulingChainReconciler {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final QuartzSchedulerService quartz;
    private final com.tiny.platform.infrastructure.scheduling.service.ScheduleRecoveryAuthority recoveryAuthority;
    private final Clock clock;
    private final ZoneId zone;
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(JdbcSchedulingChainReconciler.class);
    public JdbcSchedulingChainReconciler(DataSource source,PlatformTransactionManager manager,QuartzSchedulerService quartz,Clock clock,ZoneId zone,com.tiny.platform.infrastructure.scheduling.service.ScheduleRecoveryAuthority recoveryAuthority){
        this.jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);transaction=new TransactionTemplate(manager);transaction.setTimeout(10);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.quartz=quartz;this.clock=clock;this.zone=zone;this.recoveryAuthority=java.util.Objects.requireNonNull(recoveryAuthority);
    }
    @org.springframework.scheduling.annotation.Scheduled(fixedDelayString="${tiny.scheduling.chain-reconcile-delay-ms:2000}")
    public void reconcileDue(){
        var now=LocalDateTime.ofInstant(clock.instant(),zone);
        var candidates=jdbc.queryForList("SELECT id,chain_id FROM scheduling_chain_reconcile WHERE status='PENDING' AND next_attempt_at<=? ORDER BY id LIMIT 32",now);
        for(var candidate:candidates){long event=((Number)candidate.get("id")).longValue(),chain=((Number)candidate.get("chain_id")).longValue();
            try{reconcile(event,chain);}catch(RuntimeException failure){
                jdbc.update("UPDATE scheduling_chain_reconcile SET attempts=attempts+1,status=IF(attempts>=8,'FAILED','PENDING'),next_attempt_at=?,last_error='PROJECTION_FAILED' WHERE id=? AND status='PENDING'",now.plusSeconds(30),event);
                LOG.warn("Chain configuration projection failed, eventId={}, chainId={}, failureType={}",event,chain,failure.getClass().getSimpleName());
            }
        }
    }
    public void reconcile(long event,long id){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Chain projection owns its transaction");
        transaction.executeWithoutResult(tx->{
            var roots=jdbc.queryForList("SELECT id,tenant_id,code,name,enabled,cron_expression,cron_timezone,fixed_rate_seconds,misfire_strategy,revision FROM scheduling_chain WHERE id=? FOR UPDATE",id);
            var events=jdbc.queryForList("SELECT id,definition_revision FROM scheduling_chain_reconcile WHERE id=? AND chain_id=? AND status='PENDING' FOR UPDATE",event,id);
            if(events.isEmpty())return;
            try{
                if(roots.isEmpty())quartz.deleteChainJob(id);
                else{
                    var row=roots.getFirst();long revision=((Number)row.get("revision")).longValue();if(revision<((Number)events.getFirst().get("definition_revision")).longValue())throw new IllegalStateException("Chain identity/revision cannot be reused");
                    boolean enabled=Boolean.TRUE.equals(row.get("enabled"))||row.get("enabled") instanceof Number number&&number.intValue()==1;
                    Long tenant=row.get("tenant_id")==null?null:((Number)row.get("tenant_id")).longValue();
                    var active=jdbc.queryForList("SELECT id FROM scheduling_chain_version WHERE chain_id=? AND tenant_id <=> ? AND status='ACTIVE' ORDER BY id LIMIT 2 FOR SHARE",id,tenant);
                    if(!enabled||(row.get("cron_expression")==null&&row.get("fixed_rate_seconds")==null)||active.isEmpty())quartz.deleteChainJob(id);
                    else{
                        if(active.size()!=1)throw new IllegalStateException("A chain must have one active version");
                        var chain=new SchedulingChain();chain.setId(id);chain.setTenantId(tenant);chain.setCode((String)row.get("code"));chain.setName((String)row.get("name"));chain.setEnabled(true);
                        chain.setCronExpression((String)row.get("cron_expression"));chain.setCronTimezone((String)row.get("cron_timezone"));chain.setMisfireStrategy((String)row.get("misfire_strategy"));
                        chain.setFixedRateSeconds(row.get("fixed_rate_seconds")==null?null:((Number)row.get("fixed_rate_seconds")).intValue());
                        recoveryAuthority.requireCurrent(new com.tiny.platform.infrastructure.scheduling.service.ScheduleRecoveryAuthority.Definition(id,tenant,chain.getCronExpression(),chain.getCronTimezone(),chain.getFixedRateSeconds(),chain.getMisfireStrategy()));
                        quartz.createOrUpdateChainJob(chain,chain.getCronExpression(),chain.getCronTimezone());
                    }
                }
                jdbc.update("UPDATE scheduling_chain_reconcile SET status='APPLIED',applied_at=?,last_error=NULL WHERE id=? AND status='PENDING'",LocalDateTime.ofInstant(clock.instant(),zone),event);
            }catch(org.quartz.SchedulerException failure){throw new IllegalStateException("Quartz configuration projection failed",failure);}
        });
    }
}
