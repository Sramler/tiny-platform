package com.tiny.platform.boot.pbac;

import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.LocalDateTime;
import java.util.*;

/** Isolated database fixture only; never an initialization or production authorization path. */
public final class WorkloadSourceFixture {
    private WorkloadSourceFixture() {}
    public static String install(JdbcTemplate jdbc,String principal,String credentialDigest,
            Map<String,String> actions,Instant start,Instant end) {
        var grants=new ArrayList<JdbcWorkloadSourceStore.Grant>();
        actions.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e->grants.add(
                new JdbcWorkloadSourceStore.Grant(grants.size(),"PLATFORM",null,e.getKey(),e.getValue(),"{\"kind\":\"constant\",\"value\":true}")));
        return install(jdbc,principal,credentialDigest,grants,start,end);
    }
    public static String install(JdbcTemplate jdbc,String principal,String credentialDigest,
            List<JdbcWorkloadSourceStore.Grant> grants,Instant start,Instant end) {
        start=start.truncatedTo(java.time.temporal.ChronoUnit.MICROS);if(end!=null)end=end.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        ensureSchema(jdbc);
        var heads=jdbc.queryForList("SELECT current_generation,revision FROM pbac_workload_source_head WHERE principal_id=?",principal);
        long generation=heads.isEmpty()?1:((Number)heads.getFirst().get("current_generation")).longValue()+1;
        long revision=heads.isEmpty()?0:((Number)heads.getFirst().get("revision")).longValue();
        String id=UUID.randomUUID().toString(), receipt=UUID.randomUUID().toString(), proposal=UUID.randomUUID().toString();
        var proof=new JdbcWorkloadSourceStore.Proof(id,principal,generation,"0".repeat(64),credentialDigest,start,end,receipt);
        String digest=JdbcWorkloadSourceStore.definitionSha256(proof,grants);
        Object begin=LocalDateTime.ofInstant(start,ZoneOffset.UTC),finish=end==null?null:LocalDateTime.ofInstant(end,ZoneOffset.UTC);
        var proposalExpiry=finish==null?LocalDateTime.ofInstant(start.plusSeconds(1800),ZoneOffset.UTC):finish;
        jdbc.update("INSERT INTO pbac_workload_source_proposal(proposal_id,principal_id,source_id,expected_head_revision,policy_epoch,proposer_id,definition_document,definition_sha256,original_evidence,evidence_sha256,proposed_at,expires_at) VALUES(?,?,?,?,1,7,'{}',?,'{}',?,?,?)",proposal,principal,id,revision,digest,"0".repeat(64),begin,proposalExpiry);
        jdbc.update("INSERT INTO pbac_workload_source_approval_receipt(receipt_id,proposal_id,source_id,proposer_id,approver_id,definition_sha256,policy_epoch,approval_evidence,evidence_sha256,approved_at) VALUES(?,?,?,7,8,?,1,'{}',?,?)",receipt,proposal,id,digest,"0".repeat(64),begin);
        jdbc.update("INSERT INTO pbac_workload_source(source_id,principal_id,generation,credential_digest,starts_at,ends_at,status,revision,approval_receipt_id,definition_sha256,created_at) VALUES(?,?,?,?,?,?,'ACTIVE',1,?,?,?)",id,principal,generation,credentialDigest,begin,finish,receipt,digest,begin);
        for(var g:grants)jdbc.update("INSERT INTO pbac_workload_source_grant(source_id,ordinal,scope_type,scope_id,action,resource_type,condition_document) VALUES(?,?,?,?,?,?,?)",id,g.ordinal(),g.scopeType(),g.scopeId(),g.action(),g.resourceType(),g.conditionDocument());
        if(heads.isEmpty())jdbc.update("INSERT INTO pbac_workload_source_head(principal_id,current_source_id,current_generation,revision) VALUES(?,?,?,1)",principal,id,generation);
        else jdbc.update("UPDATE pbac_workload_source_head SET current_source_id=?,current_generation=?,revision=revision+1 WHERE principal_id=?",id,generation,principal);
        return id;
    }
    public static void ensureSchema(JdbcTemplate jdbc) {
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='pbac_workload_source'",Integer.class)>0)return;
        try { for(String file:List.of("519-workload-independent-source.yaml","520-workload-source-governance.yaml")) {
            var migration=new liquibase.integration.spring.SpringLiquibase();migration.setDataSource(jdbc.getDataSource());migration.setChangeLog("classpath:db/changelog/"+file);migration.afterPropertiesSet();
        }}catch(Exception e){throw new IllegalStateException("Isolated workload fixture migration failed",e);}
    }
    public static void revokeCurrent(JdbcTemplate jdbc,String principal,Instant now) {
        revoke(jdbc,jdbc.queryForObject("SELECT current_source_id FROM pbac_workload_source_head WHERE principal_id=?",String.class,principal),now);
    }
    public static void replaceCurrent(JdbcTemplate jdbc,String principal,Map<String,String> additions,String removedAction,Instant now) {
        String id=jdbc.queryForObject("SELECT current_source_id FROM pbac_workload_source_head WHERE principal_id=?",String.class,principal);
        var rows=jdbc.queryForList("SELECT scope_type,scope_id,action,resource_type,condition_document FROM pbac_workload_source_grant WHERE source_id=? ORDER BY ordinal",id);
        var grants=new ArrayList<JdbcWorkloadSourceStore.Grant>();
        for(var r:rows)if(!Objects.equals(r.get("action"),removedAction)&&!additions.containsKey(r.get("action")))grants.add(new JdbcWorkloadSourceStore.Grant(grants.size(),r.get("scope_type").toString(),(Long)r.get("scope_id"),r.get("action").toString(),r.get("resource_type").toString(),r.get("condition_document").toString()));
        additions.forEach((action,type)->grants.add(new JdbcWorkloadSourceStore.Grant(grants.size(),"PLATFORM",null,action,type,"{\"kind\":\"constant\",\"value\":true}")));
        String credential=jdbc.queryForObject("SELECT credential_digest FROM pbac_workload_source WHERE source_id=?",String.class,id);
        revoke(jdbc,id,now);install(jdbc,principal,credential,grants,now.minusSeconds(60),now.plusSeconds(3600));
    }
    public static void revoke(JdbcTemplate jdbc,String id,Instant now) {
        jdbc.update("UPDATE pbac_workload_source SET status='REVOKED',revision=revision+1,revoked_at=? WHERE source_id=? AND status='ACTIVE'",LocalDateTime.ofInstant(now,ZoneOffset.UTC),id);
    }
}
