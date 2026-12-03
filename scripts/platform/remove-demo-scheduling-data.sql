-- One-time local development cleanup for retired demonstration executors.
-- Run only after reviewing the exact preflight counts in this file. No global TRUNCATE.
-- Audit records intentionally remain; quarantined SSH instances 1420/1657 are not targets.
CREATE TEMPORARY TABLE cleanup_demo_type_id (id BIGINT PRIMARY KEY);
INSERT INTO cleanup_demo_type_id
SELECT id FROM scheduling_task_type WHERE executor IN (
  'delayTaskExecutor', 'loggingTaskExecutor', 'upperCaseExecutor',
  'com.tiny.platform.infrastructure.scheduling.executor.DelayTaskExecutor',
  'com.tiny.platform.infrastructure.scheduling.executor.LoggingTaskExecutor',
  'com.tiny.platform.infrastructure.scheduling.executor.UpperCaseExecutor');

CREATE TEMPORARY TABLE cleanup_demo_task_id (id BIGINT PRIMARY KEY);
INSERT INTO cleanup_demo_task_id
SELECT id FROM scheduling_task WHERE executor IN (
  'delayTaskExecutor', 'loggingTaskExecutor', 'upperCaseExecutor',
  'com.tiny.platform.infrastructure.scheduling.executor.DelayTaskExecutor',
  'com.tiny.platform.infrastructure.scheduling.executor.LoggingTaskExecutor',
  'com.tiny.platform.infrastructure.scheduling.executor.UpperCaseExecutor')
  OR type_id IN (SELECT id FROM cleanup_demo_type_id);

CREATE TEMPORARY TABLE cleanup_demo_chain_id (id BIGINT PRIMARY KEY);
INSERT INTO cleanup_demo_chain_id VALUES (772), (776), (778), (781), (782), (783);

CREATE TEMPORARY TABLE cleanup_demo_version_id (id BIGINT PRIMARY KEY);
INSERT INTO cleanup_demo_version_id
SELECT id FROM scheduling_chain_version WHERE chain_id IN (SELECT id FROM cleanup_demo_chain_id);

CREATE TEMPORARY TABLE cleanup_demo_run_id (id BIGINT PRIMARY KEY);
INSERT INTO cleanup_demo_run_id
SELECT id FROM scheduling_chain_run WHERE chain_id IN (SELECT id FROM cleanup_demo_chain_id);

CREATE TEMPORARY TABLE cleanup_demo_instance_id (id BIGINT PRIMARY KEY);
INSERT INTO cleanup_demo_instance_id
SELECT id FROM scheduling_task_instance WHERE task_id IN (SELECT id FROM cleanup_demo_task_id)
  OR chain_id IN (SELECT id FROM cleanup_demo_chain_id)
  OR chain_run_id IN (SELECT id FROM cleanup_demo_run_id);

START TRANSACTION;
-- Fail closed if the reviewed local data or cross-chain relationship has changed.
SET @cleanup_type_count = (SELECT COUNT(*) FROM cleanup_demo_type_id);
SET @cleanup_task_count = (SELECT COUNT(*) FROM cleanup_demo_task_id);
SET @cleanup_chain_count = (SELECT COUNT(*) FROM cleanup_demo_chain_id);
SET @cleanup_version_count = (SELECT COUNT(*) FROM cleanup_demo_version_id);
SET @cleanup_run_count = (SELECT COUNT(*) FROM cleanup_demo_run_id);
SET @cleanup_instance_count = (SELECT COUNT(*) FROM cleanup_demo_instance_id);
SET @cleanup_active_instance_count = (SELECT COUNT(*) FROM scheduling_task_instance i
  JOIN cleanup_demo_instance_id x ON x.id=i.id WHERE i.status IN ('PENDING','RESERVED','RUNNING','PAUSED'));
SET @cleanup_active_run_count = (SELECT COUNT(*) FROM scheduling_chain_run r
  JOIN cleanup_demo_run_id x ON x.id=r.id WHERE r.status IN ('SCHEDULED','RUNNING','PAUSED'));
SET @cleanup_external_task_node_count = (SELECT COUNT(*) FROM scheduling_chain_node n
  JOIN cleanup_demo_task_id t ON t.id=n.task_id
  WHERE n.chain_version_id NOT IN (SELECT id FROM cleanup_demo_version_id));
SET @cleanup_external_child_node_count = (SELECT COUNT(*) FROM scheduling_chain_node n
  JOIN scheduling_chain_version child ON child.id=n.child_version_id
  JOIN cleanup_demo_chain_id c ON c.id=child.chain_id
  WHERE n.chain_version_id NOT IN (SELECT id FROM cleanup_demo_version_id));
SET @cleanup_guard = IF(
  @cleanup_type_count = 123
  AND @cleanup_task_count = 10
  AND @cleanup_chain_count = 6
  AND @cleanup_version_count = 7
  AND @cleanup_run_count = 9
  AND @cleanup_instance_count = 18
  AND @cleanup_active_instance_count = 0
  AND @cleanup_active_run_count = 0
  AND @cleanup_external_task_node_count = 0
  AND @cleanup_external_child_node_count = 0,
  'SELECT 1', 'SELECT * FROM cleanup_demo_preflight_failed');
PREPARE cleanup_check FROM @cleanup_guard;
EXECUTE cleanup_check;
DEALLOCATE PREPARE cleanup_check;

DELETE FROM scheduling_execution_log WHERE instance_id IN (SELECT id FROM cleanup_demo_instance_id);
DELETE FROM scheduling_handler_control WHERE instance_id IN (SELECT id FROM cleanup_demo_instance_id);
DELETE FROM scheduling_handler_execution WHERE instance_id IN (SELECT id FROM cleanup_demo_instance_id);
DELETE FROM scheduling_run_control WHERE chain_run_id IN (SELECT id FROM cleanup_demo_run_id);
DELETE FROM scheduling_task_history WHERE task_id IN (SELECT id FROM cleanup_demo_task_id)
  OR chain_id IN (SELECT id FROM cleanup_demo_chain_id)
  OR chain_run_id IN (SELECT id FROM cleanup_demo_run_id);
DELETE FROM scheduling_task_param WHERE task_id IN (SELECT id FROM cleanup_demo_task_id);
DELETE FROM scheduling_route_stat WHERE task_id IN (SELECT id FROM cleanup_demo_task_id);
DELETE FROM scheduling_task_instance WHERE id IN (SELECT id FROM cleanup_demo_instance_id);
DELETE FROM scheduling_chain_run WHERE id IN (SELECT id FROM cleanup_demo_run_id);
DELETE FROM scheduling_chain_viewport WHERE chain_version_id IN (SELECT id FROM cleanup_demo_version_id);
DELETE FROM scheduling_chain_edge WHERE chain_version_id IN (SELECT id FROM cleanup_demo_version_id);
DELETE FROM scheduling_chain_node WHERE chain_version_id IN (SELECT id FROM cleanup_demo_version_id);
DELETE FROM scheduling_chain_version WHERE id IN (SELECT id FROM cleanup_demo_version_id);
DELETE FROM scheduling_chain WHERE id IN (SELECT id FROM cleanup_demo_chain_id);
DELETE FROM scheduling_task WHERE id IN (SELECT id FROM cleanup_demo_task_id);
DELETE FROM scheduling_task_type WHERE id IN (SELECT id FROM cleanup_demo_type_id);

SET @cleanup_guard = IF(
  (SELECT COUNT(*) FROM scheduling_chain WHERE id IN (SELECT id FROM cleanup_demo_chain_id)) = 0
  AND (SELECT COUNT(*) FROM scheduling_task WHERE id IN (SELECT id FROM cleanup_demo_task_id)) = 0
  AND (SELECT COUNT(*) FROM scheduling_task_type WHERE id IN (SELECT id FROM cleanup_demo_type_id)) = 0
  AND (SELECT COUNT(*) FROM scheduling_task_instance WHERE id IN (SELECT id FROM cleanup_demo_instance_id)) = 0,
  'SELECT 1', 'SELECT * FROM cleanup_demo_postcheck_failed');
PREPARE cleanup_check FROM @cleanup_guard;
EXECUTE cleanup_check;
DEALLOCATE PREPARE cleanup_check;
COMMIT;
