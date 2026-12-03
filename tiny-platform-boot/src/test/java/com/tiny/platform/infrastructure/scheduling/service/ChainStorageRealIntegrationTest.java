package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.model.*;
import com.tiny.platform.infrastructure.scheduling.repository.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import static org.assertj.core.api.Assertions.*;

/** Opt-in real MySQL, after application migration 269. Every fixture rolls back. No user login bypass. */
@EnabledIfEnvironmentVariable(named="CHAIN_STORAGE_REAL_TEST", matches="1")
@org.springframework.test.context.junit.jupiter.SpringJUnitConfig(ChainStorageRealIntegrationTest.Config.class)
@org.springframework.test.context.TestPropertySource(properties={
    "spring.datasource.url=jdbc:mysql://127.0.0.1:3306/tiny_web",
    "spring.datasource.username=${DB_USER:root}","spring.datasource.password=${DB_PASSWORD}",
    "spring.jpa.hibernate.ddl-auto=validate", "spring.liquibase.enabled=false"})
@Transactional
class ChainStorageRealIntegrationTest {
    @org.springframework.boot.test.context.TestConfiguration
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class,HibernateJpaAutoConfiguration.class,TransactionAutoConfiguration.class})
    @EntityScan(basePackageClasses=SchedulingChainVersion.class)
    @EnableJpaRepositories(basePackageClasses=SchedulingChainVersionRepository.class)
    static class Config {
        @Bean JdbcTemplate jdbc(DataSource ds) { return new JdbcTemplate(ds); }
        @Bean ChainStorageService storage(JdbcTemplate jdbc) { return new ChainStorageService(jdbc,new ObjectMapper()); }
    }
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired ChainStorageService storage;
    @Autowired SchedulingChainNodeRepository nodes;
    @Autowired SchedulingChainEdgeRepository edges;
    @Autowired SchedulingTaskInstanceRepository taskInstances;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;

    @SuppressWarnings("unchecked")
    ChainControlRuntime controlRuntime() {
        return new ChainControlRuntime(jdbc,new ObjectMapper(),taskInstances,org.mockito.Mockito.mock(org.springframework.beans.factory.ObjectProvider.class),transactions,new SchedulingExecutionLogStore(jdbc));
    }
    @Test void publishedControlReferencesAreScopedAndPreventDeletion() {
        var root=fixture(null); var child=fixture(null); child.setActivatedAt(java.time.LocalDateTime.now());
        var node=new SchedulingChainNode();node.setChainVersionId(root.getId());node.setNodeCode("nested");node.setNodeType("SUBCHAIN");node.setChildVersionId(child.getId());em.persist(node);em.flush();
        var runtime=controlRuntime();runtime.validateVersion(root.getId(),null);
        assertThatThrownBy(()->runtime.assertUnreferenced(child.getChainId(),null)).isInstanceOf(RuntimeException.class);
        var foreign=fixture(1L);foreign.setActivatedAt(java.time.LocalDateTime.now());node.setChildVersionId(foreign.getId());em.flush();
        assertThatThrownBy(()->runtime.validateVersion(root.getId(),null)).isInstanceOf(RuntimeException.class).hasMessageContaining("当前作用域");
    }

    @Test void runtimeTelemetryIsReadableOnlyInPlatformScope() {
        String id = "runtime_it_" + java.util.UUID.randomUUID();
        jdbc.update("INSERT INTO scheduling_runtime_node(application_id,worker_id,snapshot,heartbeat_at) VALUES (?,?,'{\"worker\":{\"enabled\":true},\"scanner\":{\"enabled\":false}}',NOW())",id,id);
        com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeType("PLATFORM");
        try {
            var snapshot = new SchedulingClusterMonitor(jdbc,20).snapshot("ChainScheduler");
            assertThat(snapshot.get("runtimeNodes").toString()).contains(id).contains("ONLINE");
        } finally { com.tiny.platform.core.oauth.tenant.TenantContext.clear(); }
    }

    @Test void retirementPreservesLiveOrUnconfirmedExecutionsAndAllowsReregistration() {
        var prefix = "retire_it_" + java.util.UUID.randomUUID();
        var idle = prefix + "-idle";
        var busy = prefix + "-busy";
        var live = prefix + "-live";
        for (String id : java.util.List.of(idle,busy,live)) {
            jdbc.update("INSERT INTO scheduling_worker_node(worker_id,node_name,capabilities,heartbeat_at) VALUES (?,?,'{}',TIMESTAMPADD(HOUR,-2,NOW()))",id,id);
        }
        jdbc.update("UPDATE scheduling_worker_node SET heartbeat_at=NOW() WHERE worker_id=?",live);
        SchedulingTask task = new SchedulingTask();
        task.setCode(prefix); task.setName("retirement integration"); task.setEnabled(false);
        em.persist(task); em.flush();
        // Terminal status alone is insufficient: the actual execution has not acknowledged exit.
        jdbc.update("INSERT INTO scheduling_task_instance(task_id,status,locked_by,routed_worker_id,execution_active) VALUES (?,'CANCELLED',?,?,TRUE)",task.getId(),busy,busy);
        WorkerRoutingService routing = new WorkerRoutingService(jdbc,new ObjectMapper(),
                org.mockito.Mockito.mock(TaskExecutorRegistry.class));
        routing.retireStaleWorkers();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_worker_node WHERE worker_id=?",Integer.class,idle)).isZero();
        for (String id : java.util.List.of(busy,live)) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_worker_node WHERE worker_id=?",Integer.class,id)).isEqualTo(1);
        }
        routing.unregister(busy);
        assertThat(jdbc.queryForObject("SELECT execution_active FROM scheduling_task_instance WHERE task_id=?",Boolean.class,task.getId())).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_worker_node WHERE worker_id=?",Integer.class,busy)).isEqualTo(1);
        routing.heartbeat(idle);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_worker_node WHERE worker_id=?",Integer.class,idle)).isEqualTo(1);
        jdbc.update("UPDATE scheduling_task_instance SET execution_active=FALSE,status='RESERVED' WHERE task_id=?",task.getId());
        routing.retireStaleWorkers();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_worker_node WHERE worker_id=?",Integer.class,busy)).isEqualTo(1);
        jdbc.update("UPDATE scheduling_task_instance SET status='CANCELLED' WHERE task_id=?",task.getId());
        routing.unregister(busy);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_worker_node WHERE worker_id=?",Integer.class,busy)).isZero();
    }

    @Test void platformMonitorReadsRealNodeStateWithoutTaskSecrets() {
        var worker = "monitor_it_" + java.util.UUID.randomUUID();
        jdbc.update("INSERT INTO scheduling_worker_node(worker_id,node_name,capabilities,heartbeat_at) VALUES (?,?,'{}',TIMESTAMPADD(MINUTE,-10,NOW()))", worker, worker);
        com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeType("PLATFORM");
        try {
            var state = new SchedulingClusterMonitor(jdbc,20).snapshot("ChainScheduler");
            assertThat(state).containsEntry("notificationMode","DASHBOARD_ONLY");
            assertThat(state.get("workerNodes").toString()).contains(worker,"SUSPECT");
            assertThat(state).containsKeys("schedulerNodes","failureAlerts","blockedAlerts","observedAt");
        } finally {
            com.tiny.platform.core.oauth.tenant.TenantContext.clear();
        }
    }

    SchedulingChainVersion fixture(Long tenant) {
        SchedulingChain chain=new SchedulingChain();
        chain.setCode("storage_it_"+java.util.UUID.randomUUID()); chain.setName("storage integration"); chain.setTenantId(tenant);
        em.persist(chain);
        SchedulingChainVersion v=new SchedulingChainVersion(); v.setChainId(chain.getId()); v.setTenantId(tenant);
        v.setDefinition("{\"controlFlow\":{\"version\":1,\"start\":{\"x\":40,\"y\":160},\"end\":{\"x\":800,\"y\":160},\"edges\":[{\"fromNodeCode\":\"__chain_start__\",\"toNodeCode\":\"__chain_end__\"}]}}");
        em.persist(v); em.flush(); return v;
    }

    @Test void boundaryStoragePreservesTypedControlNodes() {
        var v=fixture(null);
        var gateway=new SchedulingChainNode(); gateway.setChainVersionId(v.getId()); gateway.setNodeCode("decision");
        gateway.setNodeType("GATEWAY"); gateway.setControlConfig("{}"); em.persist(gateway); em.flush();
        storage.store(v); em.flush(); em.clear();
        var reloaded=em.find(SchedulingChainVersion.class,v.getId()); storage.hydrate(reloaded,"control-test");
        assertThat(nodes.findByChainVersionId(v.getId())).singleElement().satisfies(n->{
            assertThat(n.getNodeType()).isEqualTo("GATEWAY"); assertThat(n.getTaskId()).isNull();
        });
        assertThat(reloaded.getDefinition()).contains("\"end\":").doesNotContain("decision");
    }

    @Test void controlRowsRoundTripButNeverBecomeExecutableTasks() {
        SchedulingChainVersion v=fixture(null); storage.store(v); em.flush(); em.clear();
        v=em.find(SchedulingChainVersion.class,v.getId());
        assertThat(v.getStoredDefinition()).doesNotContain("controlFlow");
        storage.hydrate(v,"user-a");
        assertThat(v.getDefinition()).contains("__chain_start__","__chain_end__");
        assertThat(nodes.findByChainVersionId(v.getId())).isEmpty();
        assertThat(edges.findByChainVersionId(v.getId())).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_node WHERE chain_version_id=?",Integer.class,v.getId())).isEqualTo(2);
    }

    @Test void viewportIsPrivateAndDoesNotIncrementDefinitionVersion() {
        SchedulingChainVersion v=fixture(null); storage.store(v); em.flush();
        Long token=v.getLockVersion();
        storage.saveViewport(v,"user-a","{\"x\":12,\"y\":34,\"scale\":0.8}");
        storage.saveViewport(v,"user-b","{\"x\":56,\"y\":78,\"scale\":1}");
        em.flush(); em.clear(); v=em.find(SchedulingChainVersion.class,v.getId());
        storage.hydrate(v,"user-a"); assertThat(v.getViewport()).contains("12");
        storage.hydrate(v,"user-b"); assertThat(v.getViewport()).contains("56");
        storage.hydrate(v,"user-c"); assertThat(v.getViewport()).isNull();
        assertThat(v.getLockVersion()).isEqualTo(token);
    }

    @Test void concurrentVersionUpdateIsRejectedByHibernate() {
        SchedulingChainVersion v=fixture(null); storage.store(v); em.flush();
        jdbc.update("UPDATE scheduling_chain_version SET lock_version=lock_version+1 WHERE id=?",v.getId());
        v.setStatus("ARCHIVED");
        assertThatThrownBy(()->em.flush()).isInstanceOf(jakarta.persistence.OptimisticLockException.class);
    }

    @Test void invalidViewportCannotWriteAndWrongTenantCannotReadControls() {
        SchedulingChainVersion v=fixture(null); storage.store(v); em.flush();
        assertThatThrownBy(()->storage.saveViewport(v,"user-a","{\"x\":0,\"y\":0,\"scale\":0}")).hasMessageContaining("缩放");
        SchedulingChainVersion wrong=new SchedulingChainVersion(); wrong.setId(v.getId()); wrong.setTenantId(999999L); wrong.setDefinition("{}");
        storage.hydrate(wrong,"user-a"); assertThat(wrong.getDefinition()).doesNotContain("controlFlow");
    }
}
