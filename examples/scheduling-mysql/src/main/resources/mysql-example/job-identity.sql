ALTER TABLE `example_remote_job`
  ADD UNIQUE KEY `uk_example_job_scope_attempt` (`scope_key`,`job_key`),
  ADD KEY `idx_example_job_tenant_attempt` (`tenant_id`,`job_key`);
