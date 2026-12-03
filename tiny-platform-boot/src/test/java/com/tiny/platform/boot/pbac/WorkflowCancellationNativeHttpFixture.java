package com.tiny.platform.boot.pbac;

/** Owns a new disposable schema; bridges actual HTTP admission to the actual transactional PEP. */
public final class WorkflowCancellationNativeHttpFixture implements AutoCloseable {
    private final NativeWorkflowCancellationMySqlIT fixture=new NativeWorkflowCancellationMySqlIT();
    public WorkflowCancellationNativeHttpFixture() throws Exception {
        try{fixture.setup();fixture.cancellationFixture();}
        catch(Exception failure){close();throw failure;}
    }
    public com.tiny.platform.workflow.camunda7.pbac.WorkflowInstanceStateExecutor states(){return fixture.states();}
    public javax.sql.DataSource source(){return fixture.source;}
    public java.time.Clock clock(){return fixture.clock;}
    public String instance(){return fixture.instance;}
    public String status(){return fixture.jdbc.queryForObject("SELECT status FROM workflow_business_request WHERE id=91",String.class);}
    public long engineCount(){return fixture.engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(fixture.instance).count();}
    public int receipts(){return fixture.jdbc.queryForObject("SELECT COUNT(*) FROM workflow_business_cancellation_receipt",Integer.class);}
    public int audits(){return fixture.jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='workflow-cancellation' AND actor_user_id=7",Integer.class);}
    public void revoke(){fixture.jdbc.update("UPDATE pbac_grant_condition SET condition_document=?,revision=revision+1 WHERE role_permission_id=91",NativeWorkflowPlatformAdmissionMySqlIT.FALSE);}
    public void failAudit(){fixture.jdbc.execute("CREATE TRIGGER reject_owned_http_cancellation_audit BEFORE INSERT ON authorization_audit_log FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='owned HTTP cancellation audit failure'");}
    public void restoreAudit(){fixture.jdbc.execute("DROP TRIGGER reject_owned_http_cancellation_audit");}
    public void close(){try{fixture.closeCancellationFactory();}finally{fixture.cleanup();}}
}
