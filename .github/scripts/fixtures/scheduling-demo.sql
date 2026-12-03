-- Loaded only in the workflow's disposable fresh-install database.
START TRANSACTION;

SET @tenant = (SELECT id FROM tenant WHERE code = 'default' AND enabled = TRUE);

INSERT INTO scheduling_task_type (tenant_id, code, name, enabled)
VALUES (@tenant, 'DEMO_SHELL', '示例任务类型', FALSE);
SET @task_type = LAST_INSERT_ID();

INSERT INTO scheduling_task (tenant_id, type_id, code, name, enabled)
VALUES (@tenant, @task_type, 'demo_task_a', '示例任务 A', FALSE);
SET @task_a = LAST_INSERT_ID();

INSERT INTO scheduling_task (tenant_id, type_id, code, name, enabled)
VALUES (@tenant, @task_type, 'demo_task_b', '示例任务 B', FALSE);
SET @task_b = LAST_INSERT_ID();

INSERT INTO scheduling_chain (tenant_id, code, name, enabled)
VALUES (@tenant, 'demo_chain', '示例任务链', FALSE);
SET @chain = LAST_INSERT_ID();

INSERT INTO scheduling_chain_version (tenant_id, chain_id, status, published_body_revision)
VALUES (@tenant, @chain, 'ACTIVE', 0);
SET @version = LAST_INSERT_ID();

INSERT INTO scheduling_chain_node (tenant_id, chain_version_id, node_code, task_id, name)
VALUES (@tenant, @version, 'node_a', @task_a, '准备节点'),
       (@tenant, @version, 'node_b', @task_b, '执行节点');

INSERT INTO scheduling_chain_edge (tenant_id, chain_version_id, from_node_code, to_node_code)
VALUES (@tenant, @version, 'node_a', 'node_b');

INSERT INTO scheduling_chain_run (tenant_id, chain_id, chain_version_id, run_no, triggered_by, status, start_time, end_time)
VALUES (@tenant, @chain, @version, 'RUN-DEMO-001', 'ci-fixture', 'SUCCESS', NOW() - INTERVAL 5 MINUTE, NOW());
SET @chain_run = LAST_INSERT_ID();

INSERT INTO scheduling_task_instance (tenant_id, chain_id, chain_version_id, chain_run_id, node_code, task_id, status)
VALUES (@tenant, @chain, @version, @chain_run, 'node_a', @task_a, 'SUCCESS'),
       (@tenant, @chain, @version, @chain_run, 'node_b', @task_b, 'SUCCESS');

INSERT INTO scheduling_task_history (tenant_id, chain_id, chain_run_id, node_code, task_id, task_instance_id, status, start_time, end_time)
SELECT i.tenant_id, i.chain_id, i.chain_run_id, i.node_code, i.task_id, i.id, i.status, r.start_time, r.end_time
FROM scheduling_task_instance i JOIN scheduling_chain_run r ON r.id = i.chain_run_id
WHERE i.chain_run_id = @chain_run;

COMMIT;
