package com.tiny.platform.boot.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities;
import com.tiny.platform.workflow.api.*;
import com.tiny.platform.workflow.camunda7.pbac.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.TransactionDefinition;
import static org.assertj.core.api.Assertions.*;

/** S19/S20 bounded measured baseline. Results are NOT a frozen performance or cluster acceptance. */
class PbacOwnedPerformanceMySqlIT extends NativeWorkflowPlatformAdmissionMySqlIT {
    record Sample(String phase,String path,long tenant,boolean allowed,long nanos,long jdbcExecutions,long fetchedRows) {}
    final List<Sample> samples=Collections.synchronizedList(new ArrayList<>());
    final Map<Long,VerifiedCredentialContext.Snapshot> originals=new HashMap<>();
    final Map<Long,String> definitionsByTenant=new HashMap<>(),tasksByTenant=new HashMap<>();
    MeteredSource measured; JdbcPolicyReleaseStore measuredRelease;
    @Test void measureOwnedColdHotAndRevocationIsolationWithoutInventedBudgets() throws Exception {
        initializeTwoOwnedTenants();
        measured=new MeteredSource(source);measuredRelease=new JdbcPolicyReleaseStore(measured,REGISTRY,Set.of());
        long start=System.nanoTime();
        // Cold means first application executor construction/first authorization read in this JVM.
        // It deliberately does NOT claim database buffer/JVM/JIT cold restart.
        for(long tenant:List.of(21L,22L))for(String path:List.of("list","point","strict-write"))measure("first-use",path,tenant,true,false);
        for(int round=0;round<12;round++)for(long tenant:List.of(21L,22L))for(String path:List.of("list","point","strict-write")) {
            measure("business-baseline",path,tenant,true,true);
            measure("hot",path,tenant,true,false);
        }
        var workers=Executors.newFixedThreadPool(3);var go=new CountDownLatch(1);
        try {
            Future<?> churn=workers.submit(()->{await(go);for(int i=0;i<8;i++)changeCondition(i%2==0?FALSE:TRUE);changeCondition(FALSE);});
            Future<?> a=workers.submit(()->{await(go);for(int i=0;i<16;i++)measure("invalidation-overlap","list",21L,null,false);});
            Future<?> b=workers.submit(()->{await(go);for(int i=0;i<16;i++)measure("unaffected-tenant-overlap","list",22L,true,false);});
            go.countDown();churn.get(25,TimeUnit.SECONDS);a.get(25,TimeUnit.SECONDS);b.get(25,TimeUnit.SECONDS);
        } finally {workers.shutdownNow();assertThat(workers.awaitTermination(10,TimeUnit.SECONDS)).isTrue();}
        measure("after-revocation","list",21L,false,false);
        measure("after-revocation-other-tenant","list",22L,true,false);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ACT_RU_TASK WHERE TENANT_ID_ IN ('21','22') AND ASSIGNEE_ IS NOT NULL",Integer.class)).isZero();
        writeEvidence(System.nanoTime()-start);
    }
    void initializeTwoOwnedTenants() {
        var policies=new ArrayList<PolicyModel.Policy>();
        for(long tenant:List.of(21L,22L)) {
            jdbc.update("INSERT INTO tenant VALUES(?,TRUE,'ACTIVE',NULL)",tenant);
            jdbc.update("INSERT INTO tenant_user VALUES(?,7,?,'ACTIVE','2000-01-01',NULL,0)",700+tenant,tenant);
            jdbc.update("INSERT INTO role VALUES(?,?,'TENANT',TRUE)",tenant,tenant);
            jdbc.update("INSERT INTO role_assignment VALUES(?,'USER',7,?,'TENANT',?,?,'ACTIVE','2000-01-01','2099-01-01')",100+tenant,tenant,tenant,tenant);
            int index=1;
            for(String action:List.of(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-task.list")).action()),((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-task.claim")).action()),((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-definition.read-xml")).action()))) {
                long id=tenant*10+index++;jdbc.update("INSERT INTO permission(id,permission_code,enabled,tenant_id) VALUES(?,?,TRUE,?)",id,action,tenant);
                jdbc.update("INSERT INTO role_permission(id,role_id,permission_id,tenant_id) VALUES(?,?,?,?)",id,tenant,id,tenant);
                jdbc.update("INSERT INTO pbac_grant_condition VALUES(?,?,0)",id,TRUE);
                String resource=action.equals(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-definition.read-xml")).action()))?("workflow-definition-artifact"):("workflow-task");
                policies.add(new PolicyModel.Policy("measurement-"+id,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,Long.toString(tenant)),action,resource,PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
            }
            var deployed=engine.getRepositoryService().createDeployment().tenantId(Long.toString(tenant)).addString("measurement.bpmn","""
                <?xml version="1.0" encoding="UTF-8"?><definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="measurement"><process id="measurement_review" isExecutable="true"><startEvent id="start"/><sequenceFlow id="s1" sourceRef="start" targetRef="review"/><userTask id="review"/><sequenceFlow id="s2" sourceRef="review" targetRef="end"/><endEvent id="end"/></process></definitions>
                """).deploy();
            String definitionId=engine.getRepositoryService().createProcessDefinitionQuery().deploymentId(deployed.getId()).singleResult().getId();definitionsByTenant.put(tenant,definitionId);
            String running=engine.getRuntimeService().startProcessInstanceById(definitionId).getId();tasksByTenant.put(tenant,engine.getTaskService().createTaskQuery().processInstanceId(running).singleResult().getId());
            originals.put(tenant,OwnedNativeAuthenticationFixture.originalIssuer(jdbc,7L,tenant,clock,Set.of("FACTOR_PASSWORD"),clock.instant().plusSeconds(300)));
        }
        releases.bootstrapIsolatedValidation(1,new PolicyRelease(2,policies,List.of()),"isolated-s19-s20-owned-fixture");
    }
    void context(long tenant) {
        var original=originals.get(tenant);var principal=new SecurityUser(7L,tenant,"measured-actor","",List.of(),true,true,true,true);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),original.originalFactors())));
        TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(tenant);TenantContext.setActiveScopeId(tenant);VerifiedCredentialContext.bind(original);
    }
    void measure(String phase,String path,long tenant,Boolean expected,boolean baseline) {
        context(tenant);measured.begin();long start=System.nanoTime();boolean allowed=true;
        try {
            if(baseline)baseline(path,tenant);
            else {
                var manager=new DataSourceTransactionManager(measured);var tenantFence=new JdbcTenantRoleGrantFence(measured,ZoneOffset.UTC,clock);var platformFence=new JdbcPlatformRoleGrantFence(measured,ZoneOffset.UTC,clock);var proofs=new JdbcAuthorizationSourceProofReader(measured,ZoneOffset.UTC);
                if(path.equals("list")) {var page=new WorkflowTaskQueryExecutor(measured,manager,measuredRelease,tenantFence,platformFence,proofs,REGISTRY,clock,r->{}).query(new WorkflowTaskQuery(null,null,null,null,0,20));assertThat(page.content()).extracting(WorkflowTaskPage.Item::id).isSubsetOf(tasksByTenant.get(tenant));allowed=!page.content().isEmpty();}
                else if(path.equals("point"))assertThat(new WorkflowDefinitionExecutor(measured,manager,measuredRelease,tenantFence,platformFence,proofs,REGISTRY,clock,r->{},engine.getRepositoryService()).readXml(definitionsByTenant.get(tenant))).contains("measurement_review");
                else new WorkflowTaskClaimExecutor(measured,manager,measuredRelease,tenantFence,platformFence,proofs,REGISTRY,clock,r->{},engine.getTaskService()).claim(tasksByTenant.get(tenant));
            }
        } catch(org.springframework.security.access.AccessDeniedException | com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected denied) {allowed=false;}
        finally {
            samples.add(new Sample(phase,path,tenant,allowed,System.nanoTime()-start,measured.executions(),measured.rows()));
            VerifiedCredentialContext.clear();SecurityContextHolder.clearContext();TenantContext.clear();
        }
        if(expected!=null)assertThat(allowed).as("security oracle %s/%s/%s",phase,path,tenant).isEqualTo(expected);
        if(allowed&&path.equals("strict-write"))engine.getTaskService().setAssignee(tasksByTenant.get(tenant),null); // own-fixture reset excluded from measurement
    }
    void baseline(String path,long tenant) {
        var tx=new TransactionTemplate(new DataSourceTransactionManager(measured));tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        tx.executeWithoutResult(s->{var raw=new JdbcTemplate(measured);
            if(path.equals("list")){assertThat(raw.queryForObject("SELECT COUNT(*) FROM ACT_RU_TASK WHERE TENANT_ID_=?",Integer.class,Long.toString(tenant))).isEqualTo(1);raw.queryForList("SELECT ID_ FROM ACT_RU_TASK WHERE TENANT_ID_=? ORDER BY ID_ LIMIT 20",Long.toString(tenant));}
            else if(path.equals("point"))assertThat(raw.queryForObject("SELECT ID_ FROM ACT_RE_PROCDEF WHERE ID_=? AND TENANT_ID_=?",String.class,definitionsByTenant.get(tenant),Long.toString(tenant))).isEqualTo(definitionsByTenant.get(tenant));
            else engine.getTaskService().claim(tasksByTenant.get(tenant),"7");
        });
    }
    void changeCondition(String condition) {
        var tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setTimeout(5);
        tx.executeWithoutResult(status->{jdbc.queryForObject("SELECT id FROM tenant WHERE id=21 FOR UPDATE",Long.class);jdbc.update("UPDATE pbac_grant_condition SET condition_document=?,revision=revision+1 WHERE role_permission_id=211",condition);});
    }
    static void await(CountDownLatch latch){try{if(!latch.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Start timeout");}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}}
    void writeEvidence(long elapsed)throws Exception {
        String value=System.getenv("PBAC_MEASUREMENT_OUTPUT");if(value==null)throw new IllegalStateException("Explicit fresh measurement output required");
        Path path=Path.of(value).toAbsolutePath();if(!path.startsWith(Path.of("/tmp"))&&!path.startsWith(Path.of("/private/tmp")))throw new IllegalArgumentException("Restricted local measurement directory required");
        var lines=new ArrayList<String>();lines.add("phase,path,tenant,allowed,nanos,jdbcExecutions,executorFetchedRows");for(var row:samples)lines.add(row.phase+","+row.path+","+row.tenant+","+row.allowed+","+row.nanos+","+row.jdbcExecutions+","+row.fetchedRows);
        Files.createFile(path,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));Files.write(path,lines);
        System.out.println("S19_S20_MEASURED_SAMPLES="+samples.size()+" ELAPSED_NANOS="+elapsed+" BUDGET_STATUS=UNFROZEN SCANNED_ROWS=UNKNOWN ENGINE_SQL=UNKNOWN COLD_DB_JVM=NOT_RESET");
    }
    /** Counts JDBC executions/fetched rows on the production executor source, not DB examined rows. */
    static final class MeteredSource extends AbstractDataSource implements org.springframework.core.InfrastructureProxy {
        final DataSource delegate;final ThreadLocal<long[]> meter=ThreadLocal.withInitial(()->new long[2]);MeteredSource(DataSource delegate){this.delegate=delegate;}
        public Object getWrappedObject(){return delegate;}
        void begin(){meter.set(new long[2]);}long executions(){return meter.get()[0];}long rows(){return meter.get()[1];}
        public Connection getConnection()throws SQLException{return wrap(delegate.getConnection());}public Connection getConnection(String user,String password)throws SQLException{return wrap(delegate.getConnection(user,password));}
        Connection wrap(Connection connection){return proxy(Connection.class,connection,(method,result)->result instanceof Statement statement?statement(statement):result);}
        Statement statement(Statement statement){Class<?> type=statement instanceof CallableStatement?CallableStatement.class:statement instanceof PreparedStatement?PreparedStatement.class:Statement.class;return (Statement)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{type},(p,m,a)->{if(m.getName().startsWith("execute"))meter.get()[0]++;Object value=invoke(statement,m,a);return value instanceof ResultSet set?proxy(ResultSet.class,set,(method,result)->{if(method.getName().equals("next")&&Boolean.TRUE.equals(result))meter.get()[1]++;return result;}):value;});}
        interface Transform{Object apply(Method method,Object result);}
        <T>T proxy(Class<T> type,T target,Transform transform){return type.cast(Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{type},(p,m,a)->transform.apply(m,invoke(target,m,a))));}
        static Object invoke(Object target,Method method,Object[] args)throws Throwable{try{return method.invoke(target,args);}catch(InvocationTargetException e){throw e.getCause();}}
    }
}
