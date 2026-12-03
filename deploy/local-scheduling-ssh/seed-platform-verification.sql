-- 仅本地开发库执行一次。平台域（tenant_id IS NULL）的 SSH 传输验收任务链。
-- 不触发执行；必须由调度 API 手动触发，禁止通过改写运行表伪造验收。
START TRANSACTION;
INSERT INTO scheduling_task
  (tenant_id,code,name,description,params,executor,enabled,auto_schedule_enabled,
   schedule_type,schedule_config,block_strategy,route_strategy,max_retry,timeout_sec,owner,created_by)
VALUES
  (NULL,'local_ssh_transport_verification','SSH 传输链路验收',
   '平台域开发验收：通过 SshJobExchange 调用只读挂载的 verify-transport.sh，不访问业务数据。',
   JSON_OBJECT(),'shell:localSshVerification',1,0,'NONE','','WAIT','FIRST',0,30,
   '平台开发验收','platform_admin');
SET @ssh_task_id=LAST_INSERT_ID();
INSERT INTO scheduling_chain
  (tenant_id,code,name,description,enabled,created_by,chain_params,parameter_strategy)
VALUES
  (NULL,'local_ssh_transport_verification_chain','SSH 执行介质链路验收',
   '开始 → SSH 传输链路验收 → 结束；只验证 SshJobExchange 真正访问本地容器。',
   1,'platform_admin',JSON_OBJECT(),'NONE');
SET @ssh_chain_id=LAST_INSERT_ID();
INSERT INTO scheduling_chain_version
  (tenant_id,chain_id,version_no,status,definition,created_by,activated_at)
VALUES
  (NULL,@ssh_chain_id,1,'ACTIVE',JSON_OBJECT('revision','local-ssh-transport-verification'),
   'platform_admin',NOW());
SET @ssh_version_id=LAST_INSERT_ID();
INSERT INTO scheduling_chain_node
  (tenant_id,chain_version_id,node_code,node_type,task_id,name,meta)
VALUES
  (NULL,@ssh_version_id,'__chain_start__','START',NULL,'开始',JSON_OBJECT('x',80,'y',180)),
  (NULL,@ssh_version_id,'verify_ssh','TASK',@ssh_task_id,'SSH 传输链路验收',JSON_OBJECT('diagram',JSON_OBJECT('x',320,'y',150))),
  (NULL,@ssh_version_id,'__chain_end__','END',NULL,'结束',JSON_OBJECT('x',750,'y',180));
INSERT INTO scheduling_chain_edge
  (tenant_id,chain_version_id,from_node_code,to_node_code,edge_type)
VALUES
  (NULL,@ssh_version_id,'__chain_start__','verify_ssh','CONTROL'),
  (NULL,@ssh_version_id,'verify_ssh','__chain_end__','CONTROL');
COMMIT;
SELECT @ssh_task_id AS task_id,@ssh_chain_id AS chain_id,@ssh_version_id AS version_id;
