package com.tiny.platform.infrastructure.scheduling.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.time.LocalDateTime;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.*;
/** Owned rollback-only fixtures. Storage verification does not replace final PEP acceptance. */
@EnabledIfEnvironmentVariable(named="CHAIN_STORAGE_REAL_TEST",matches="1")
@org.springframework.test.context.junit.jupiter.SpringJUnitConfig(SchedulingChainGraphStoreMySqlIT.Config.class)
@org.springframework.test.context.TestPropertySource(properties={"spring.datasource.url=jdbc:mysql://127.0.0.1:3306/tiny_web","spring.datasource.username=${DB_USER:root}","spring.datasource.password=${DB_PASSWORD}","spring.liquibase.enabled=false"})
@Transactional
class SchedulingChainGraphStoreMySqlIT {
    @org.springframework.boot.test.context.TestConfiguration
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class,TransactionAutoConfiguration.class})
    static class Config {
        @Bean JdbcTemplate jdbc(DataSource source){return new JdbcTemplate(source);}
        @Bean org.springframework.transaction.PlatformTransactionManager transactions(DataSource source){return new org.springframework.jdbc.datasource.DataSourceTransactionManager(source);}
    }
    @Autowired JdbcTemplate jdbc;
    private final ObjectMapper json=new ObjectMapper();
    private record Fixture(String version,String task) {}
    private Fixture fixture(){
        String code="pbac_graph_it_"+UUID.randomUUID();jdbc.update("INSERT INTO scheduling_chain(code,name,enabled) VALUES(?,?,FALSE)",code,"owned graph fixture");
        String chain=jdbc.queryForObject("SELECT CAST(id AS CHAR) FROM scheduling_chain WHERE code=? AND tenant_id IS NULL",String.class,code);
        jdbc.update("INSERT INTO scheduling_task(code,name,enabled) VALUES(?,?,FALSE)",code,"owned graph fixture");String task=jdbc.queryForObject("SELECT CAST(id AS CHAR) FROM scheduling_task WHERE code=? AND tenant_id IS NULL",String.class,code);
        jdbc.update("INSERT INTO scheduling_chain_version(chain_id,version_no,status,definition,created_by) VALUES(?,1,'DRAFT','{\"editor\":\"diagram-js\"}','1')",chain);
        return new Fixture(jdbc.queryForObject("SELECT CAST(id AS CHAR) FROM scheduling_chain_version WHERE chain_id=? AND version_no=1",String.class,chain),task);
    }
    private SchedulingChainGraph graph(String task,int x,String name){return SchedulingChainGraph.parse(json.readTree("""
        {"definition":{"editor":"diagram-js","controlFlow":{"version":1,"start":{"x":%s,"y":0},"end":null,"edges":[{"fromNodeCode":"__chain_start__","toNodeCode":"task"}]}},"nodes":[{"nodeCode":"task","nodeType":"TASK","taskId":"%s","childVersionId":null,"name":"%s","overrideParams":{},"timeoutSec":60,"maxRetry":0,"parallelGroup":null,"meta":{},"controlConfig":null}],"edges":[]}
        """.formatted(x,task,name)),false);}
    private JdbcSchedulingChainGraphStore.Snapshot seed(Fixture f,JdbcSchedulingChainGraphStore store){var graph=graph(f.task(),0,"Original");store.apply(f.version(),null,null,graph,SchedulingChainGraphChanges.between(null,graph),LocalDateTime.now());return store.read(f.version(),null,store.storedDefinition(graph));}
    @Test void actualEditsKeepStableNodeAndControlEdgeIds(){var f=fixture();var store=new JdbcSchedulingChainGraphStore(jdbc);var before=seed(f,store);var proposed=graph(f.task(),10,"Edited");var changes=SchedulingChainGraphChanges.between(before.graph(),proposed);assertThat(changes.nodes()).hasSize(2);assertThat(changes.edges()).isEmpty();store.apply(f.version(),null,before,proposed,changes,LocalDateTime.now());var after=store.read(f.version(),null,store.storedDefinition(proposed));assertThat(after.nodeIds()).isEqualTo(before.nodeIds());assertThat(after.edgeIds()).isEqualTo(before.edgeIds());assertThat(after.graph()).isEqualTo(proposed);}
    @Test void scopeMismatchAndUnnormalizedDefinitionFailClosed(){var f=fixture();var store=new JdbcSchedulingChainGraphStore(jdbc);var before=seed(f,store);assertThatThrownBy(()->store.read(f.version(),-1L,store.storedDefinition(before.graph()))).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);assertThatThrownBy(()->store.read(f.version(),null,before.graph().definition())).isInstanceOf(IllegalArgumentException.class);}
    @Test void mismatchedAuthorizedPlanCannotWrite(){var f=fixture();var store=new JdbcSchedulingChainGraphStore(jdbc);var before=seed(f,store);var proposed=graph(f.task(),10,"Edited");assertThatThrownBy(()->store.apply(f.version(),null,before,proposed,SchedulingChainGraphChanges.between(before.graph(),before.graph()),LocalDateTime.now())).isInstanceOf(IllegalArgumentException.class);assertThat(store.read(f.version(),null,store.storedDefinition(before.graph()))).isEqualTo(before);}
    private com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry(){return com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry.aggregate(List.of(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("scheduling-chain-version"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("scheduling-task"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("scheduling-chain"),com.tiny.platform.testsupport.OperationConfigurationFixture.load())));}
    private SchedulingChainGraphAuthorization.Authority authority(boolean allowed){
        var now=java.time.Instant.parse("2026-10-08T00:00:00Z");var scope=new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Scope(com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM,"platform");String action="platform:scheduling:task:read";var op=registry().requireAction(action);
        var policy=new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Policy("read",scope,action,op.resourceType(),com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Effect.ALLOW,new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Constant(true),Set.of());
        var grant=new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Grant("grant","owned-source","1",scope,action,op.resourceType(),new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Constant(allowed),now.minusSeconds(1),now.plusSeconds(60));
        return new SchedulingChainGraphAuthorization.Authority(1,scope,true,"UNKNOWN",new com.tiny.platform.accesscontrol.domain.pbac.PolicyBundle(1,List.of(policy),registry(),Set.of(),List.of()),List.of(grant),now,now.plusSeconds(1));
    }
    @Test void referencedTaskIsIndependentlyAuthorizedFromItsRealCurrentRow(){
        var f=fixture();var records=new ArrayList<com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuditRecord>();var pep=new SchedulingChainReferenceAuthorization(jdbc,registry(),java.time.Clock.fixed(java.time.Instant.parse("2026-10-08T00:00:00Z"),java.time.ZoneOffset.UTC),records::add);
        pep.authorize(authority(true),graph(f.task(),0,"Reference"));assertThat(records).singleElement().satisfies(record->{assertThat(record.invocation().resourceId()).isEqualTo(f.task());assertThat(record.decision().outcome()).isEqualTo(com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Outcome.ALLOW);});
        assertThatThrownBy(()->pep.authorize(authority(false),graph(f.task(),0,"Reference"))).isInstanceOf(com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected.class);assertThat(records.getLast().decision().outcome()).isEqualTo(com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Outcome.NOT_APPLICABLE);
    }
}
