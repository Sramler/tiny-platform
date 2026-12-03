package com.tiny.platform.numbering.jdbc;

import com.tiny.platform.numbering.api.NumberingFacade.Invocation;

import com.tiny.platform.numbering.api.*;
import com.tiny.platform.numbering.core.CurrentTenantProvider;
import com.tiny.platform.numbering.core.DocumentNumberTransactionExecutor;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.time.temporal.ChronoUnit;

public final class JdbcRegulatoryNumberingFacade implements RegulatoryNumberingFacade {
    private final JdbcClient jdbc; private final CurrentTenantProvider tenants;
    private final DocumentNumberTransactionExecutor transactions; private final NumberingFacade numbering;
    private final Clock clock;
    public JdbcRegulatoryNumberingFacade(JdbcClient jdbc, CurrentTenantProvider tenants,
            DocumentNumberTransactionExecutor transactions, NumberingFacade numbering, Clock clock) {
        this.jdbc=jdbc; this.tenants=tenants; this.transactions=transactions; this.numbering=numbering; this.clock=clock;
    }

    @Override public RegulatoryLedgerEntry post(PostRegulatoryNumberCommand command) {
        require(command.ledgerBook(),"ledgerBook"); require(command.fiscalPeriod(),"fiscalPeriod");
        requireActor(command.invocation()); String tenant=tenants.requiredTenantId();
        return transactions.required(() -> {
            var replay=findEntryByRequest(tenant,command.requestId()); if(replay!=null)return replay;
            GeneratedNumber generated=numbering.generateAndBind(new GenerateNumberCommand(command.ruleCode(),command.requestId(),
                    command.businessType(),command.businessId(),command.variables(),command.invocation()));
            Instant now=clock.instant();
            jdbc.sql("""
                    INSERT INTO numbering_regulatory_ledger
                    (tenant_id,allocation_id,number_value,rule_code,ledger_book,fiscal_period,business_type,business_id,
                     status,reversal_of_id,request_id,posted_by,posted_at,updated_at)
                    VALUES (:tenant,:allocation,:number,:rule,:book,:period,:type,:business,'POSTED',NULL,:request,:actor,:now,:now)
                    """)
                    .param("tenant",tenant).param("allocation",generated.allocationId()).param("number",generated.value())
                    .param("rule",command.ruleCode()).param("book",command.ledgerBook()).param("period",command.fiscalPeriod())
                    .param("type",command.businessType()).param("business",command.businessId()).param("request",command.requestId())
                    .param("actor",command.invocation().actorId()).param("now",now).update();
            appendAudit(tenant,"POSTED","LEDGER",String.valueOf(generated.allocationId()),
                    command.requestId(),command.invocation().actorId(),now);
            return findEntryByRequest(tenant,command.requestId());
        });
    }

    @Override public RegulatoryGovernanceRequest requestAction(RequestRegulatoryActionCommand command) {
        requireActor(command.invocation()); if(command.actionType()==null)throw new IllegalArgumentException("actionType is required");
        require(command.reason(),"reason"); String tenant=tenants.requiredTenantId();
        return transactions.required(() -> {
            var replay=findGovernanceByRequest(tenant,command.requestId()); if(replay!=null)return replay;
            RegulatoryLedgerEntry entry=lockEntry(tenant,command.ledgerEntryId());
            if(!"POSTED".equals(entry.status()))throw new IllegalStateException("only POSTED entry can be governed");
            Instant now=clock.instant();
            jdbc.sql("""
                    INSERT INTO numbering_regulatory_governance
                    (tenant_id,ledger_entry_id,action_type,status,reason,request_id,requested_by,requested_at)
                    VALUES (:tenant,:entry,:action,'PENDING',:reason,:request,:actor,:now)
                    """)
                    .param("tenant",tenant).param("entry",command.ledgerEntryId()).param("action",command.actionType().name())
                    .param("reason",command.reason()).param("request",command.requestId())
                    .param("actor",command.invocation().actorId()).param("now",now).update();
            appendAudit(tenant,"ACTION_REQUESTED",command.actionType().name(),String.valueOf(command.ledgerEntryId()),
                    command.requestId(),command.invocation().actorId(),now);
            return findGovernanceByRequest(tenant,command.requestId());
        });
    }

    @Override public RegulatoryGovernanceRequest approveAction(ApproveRegulatoryActionCommand command) {
        requireActor(command.invocation()); String tenant=tenants.requiredTenantId();
        return transactions.required(() -> {
            RegulatoryGovernanceRequest governance=lockGovernance(tenant,command.governanceRequestId());
            if(!"PENDING".equals(governance.status()))return governance;
            String approver=command.invocation().actorId();
            if(approver.equals(governance.requestedBy()))throw new IllegalStateException("four-eyes approval requires a different actor");
            RegulatoryLedgerEntry original=lockEntry(tenant,governance.ledgerEntryId()); Long resultId=null;
            if(governance.actionType()==RegulatoryActionType.VOID) {
                numbering.voidNumber(new VoidNumberCommand(original.allocationId(),governance.reason(),command.requestId()));
                updateEntryStatus(original.id(),"VOIDED");
            } else {
                require(command.reversalBusinessType(),"reversalBusinessType"); require(command.reversalBusinessId(),"reversalBusinessId");
                numbering.voidNumber(new VoidNumberCommand(original.allocationId(),governance.reason(),command.requestId()));
                GeneratedNumber reversed=numbering.generateAndBind(new GenerateNumberCommand(original.ruleCode(),command.requestId(),
                        command.reversalBusinessType(),command.reversalBusinessId(),command.variables(),command.invocation()));
                updateEntryStatus(original.id(),"REVERSED"); Instant now=clock.instant();
                jdbc.sql("""
                        INSERT INTO numbering_regulatory_ledger
                        (tenant_id,allocation_id,number_value,rule_code,ledger_book,fiscal_period,business_type,business_id,
                         status,reversal_of_id,request_id,posted_by,posted_at,updated_at)
                        VALUES (:tenant,:allocation,:number,:rule,:book,:period,:type,:business,'POSTED',:original,:request,:actor,:now,:now)
                        """)
                        .param("tenant",tenant).param("allocation",reversed.allocationId()).param("number",reversed.value())
                        .param("rule",original.ruleCode()).param("book",original.ledgerBook()).param("period",original.fiscalPeriod())
                        .param("type",command.reversalBusinessType()).param("business",command.reversalBusinessId())
                        .param("original",original.id()).param("request",command.requestId()).param("actor",approver).param("now",now).update();
                resultId=findEntryByRequest(tenant,command.requestId()).id();
            }
            Instant decided=clock.instant();
            jdbc.sql("""
                    UPDATE numbering_regulatory_governance SET status='APPROVED',approved_by=:actor,
                    decided_at=:now,result_ledger_entry_id=:result,decision_request_id=:request
                    WHERE tenant_id=:tenant AND id=:id AND status='PENDING'
                    """)
                    .param("actor",approver).param("now",decided).param("result",resultId).param("request",command.requestId())
                    .param("tenant",tenant).param("id",governance.id()).update();
            appendAudit(tenant,"ACTION_APPROVED",governance.actionType().name(),String.valueOf(governance.id()),
                    command.requestId(),approver,decided);
            return lockGovernance(tenant,governance.id());
        });
    }

    @Override public RegulatoryGovernanceRequest rejectAction(RejectRegulatoryActionCommand command) {
        requireActor(command.invocation()); require(command.reason(),"reason"); String tenant=tenants.requiredTenantId();
        return transactions.required(() -> {
            RegulatoryGovernanceRequest governance=lockGovernance(tenant,command.governanceRequestId());
            if(!"PENDING".equals(governance.status()))return governance;
            String actor=command.invocation().actorId();
            if(actor.equals(governance.requestedBy()))throw new IllegalStateException("four-eyes rejection requires a different actor");
            Instant now=clock.instant();
            jdbc.sql("""
                    UPDATE numbering_regulatory_governance SET status='REJECTED',approved_by=:actor,
                      decided_at=:now,decision_request_id=:request,decision_reason=:reason
                    WHERE tenant_id=:tenant AND id=:id AND status='PENDING'
                    """).param("actor",actor).param("now",now).param("request",command.requestId())
                    .param("reason",command.reason()).param("tenant",tenant).param("id",governance.id()).update();
            appendAudit(tenant,"ACTION_REJECTED",governance.actionType().name(),String.valueOf(governance.id()),
                    command.requestId(),actor,now);
            return lockGovernance(tenant,governance.id());
        });
    }

    @Override public List<RegulatoryLedgerEntry> entries(String book,String period,int limit) {
        if(limit<1||limit>1000)throw new IllegalArgumentException("limit must be 1..1000");
        return jdbc.sql("SELECT * FROM numbering_regulatory_ledger WHERE tenant_id=:tenant AND ledger_book=:book AND fiscal_period=:period ORDER BY id DESC LIMIT :limit")
                .param("tenant",tenants.requiredTenantId()).param("book",book).param("period",period).param("limit",limit)
                .query((rs,row)->entry(rs)).list();
    }
    private RegulatoryLedgerEntry findEntryByRequest(String tenant,String request){return jdbc.sql("SELECT * FROM numbering_regulatory_ledger WHERE tenant_id=:tenant AND request_id=:request")
            .param("tenant",tenant).param("request",request).query((rs,row)->entry(rs)).optional().orElse(null);}
    private RegulatoryLedgerEntry lockEntry(String tenant,long id){return jdbc.sql("SELECT * FROM numbering_regulatory_ledger WHERE tenant_id=:tenant AND id=:id FOR UPDATE")
            .param("tenant",tenant).param("id",id).query((rs,row)->entry(rs)).optional().orElseThrow(()->new IllegalArgumentException("ledger entry not found"));}
    private RegulatoryGovernanceRequest findGovernanceByRequest(String tenant,String request){return jdbc.sql("SELECT * FROM numbering_regulatory_governance WHERE tenant_id=:tenant AND request_id=:request")
            .param("tenant",tenant).param("request",request).query((rs,row)->governance(rs)).optional().orElse(null);}
    private RegulatoryGovernanceRequest lockGovernance(String tenant,long id){return jdbc.sql("SELECT * FROM numbering_regulatory_governance WHERE tenant_id=:tenant AND id=:id FOR UPDATE")
            .param("tenant",tenant).param("id",id).query((rs,row)->governance(rs)).optional().orElseThrow(()->new IllegalArgumentException("governance request not found"));}
    private void updateEntryStatus(long id,String status){jdbc.sql("UPDATE numbering_regulatory_ledger SET status=:status,updated_at=:now WHERE id=:id")
            .param("status",status).param("now",clock.instant()).param("id",id).update();}
    private void appendAudit(String tenant,String eventType,String subjectType,String subjectId,
            String requestId,String actor,Instant now) {
        now = now.truncatedTo(ChronoUnit.MICROS);
        jdbc.sql("""
                INSERT INTO numbering_regulatory_audit_head (tenant_id,last_sequence,last_hash,updated_at)
                VALUES (:tenant,0,REPEAT('0',64),:now) ON DUPLICATE KEY UPDATE updated_at=updated_at
                """).param("tenant",tenant).param("now",now).update();
        AuditHead head=jdbc.sql("SELECT last_sequence,last_hash FROM numbering_regulatory_audit_head WHERE tenant_id=:tenant FOR UPDATE")
                .param("tenant",tenant).query((rs,row)->new AuditHead(rs.getLong(1),rs.getString(2))).single();
        long sequence=head.sequence()+1;
        String canonical=tenant+"|"+sequence+"|"+eventType+"|"+subjectType+"|"+subjectId+"|"+requestId+"|"+actor+"|"+now;
        String hash=sha256(head.hash()+"|"+canonical);
        jdbc.sql("""
                INSERT INTO numbering_regulatory_audit
                  (tenant_id,audit_sequence,event_type,subject_type,subject_id,request_id,actor_id,
                   occurred_at,previous_hash,record_hash,archive_status)
                VALUES (:tenant,:sequence,:eventType,:subjectType,:subjectId,:request,:actor,:now,:previous,:hash,'ONLINE')
                """).param("tenant",tenant).param("sequence",sequence).param("eventType",eventType)
                .param("subjectType",subjectType).param("subjectId",subjectId).param("request",requestId)
                .param("actor",actor).param("now",now).param("previous",head.hash()).param("hash",hash).update();
        jdbc.sql("UPDATE numbering_regulatory_audit_head SET last_sequence=:sequence,last_hash=:hash,updated_at=:now WHERE tenant_id=:tenant")
                .param("sequence",sequence).param("hash",hash).param("now",now).param("tenant",tenant).update();
    }
    private static String sha256(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
    private record AuditHead(long sequence,String hash){}
    private RegulatoryLedgerEntry entry(java.sql.ResultSet rs)throws java.sql.SQLException{return new RegulatoryLedgerEntry(rs.getLong("id"),rs.getLong("allocation_id"),rs.getString("number_value"),rs.getString("rule_code"),rs.getString("ledger_book"),rs.getString("fiscal_period"),rs.getString("business_type"),rs.getString("business_id"),rs.getString("status"),(Long)rs.getObject("reversal_of_id"),rs.getString("posted_by"),rs.getTimestamp("posted_at").toInstant());}
    private RegulatoryGovernanceRequest governance(java.sql.ResultSet rs)throws java.sql.SQLException{return new RegulatoryGovernanceRequest(rs.getLong("id"),rs.getLong("ledger_entry_id"),RegulatoryActionType.valueOf(rs.getString("action_type")),rs.getString("status"),rs.getString("reason"),rs.getString("requested_by"),rs.getString("approved_by"),rs.getTimestamp("requested_at").toInstant(),rs.getTimestamp("decided_at")==null?null:rs.getTimestamp("decided_at").toInstant(),(Long)rs.getObject("result_ledger_entry_id"));}
    private static void requireActor(Invocation invocation){if(invocation==null||invocation.actorId()==null||invocation.actorId().isBlank())throw new IllegalArgumentException("authenticated actor is required");}
    private static void require(String value,String name){if(value==null||value.isBlank())throw new IllegalArgumentException(name+" is required");}
}
