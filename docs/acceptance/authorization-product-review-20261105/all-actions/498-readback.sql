-- Read-only; run against the same actual tiny_web after SpringLiquibase startup.
SELECT DATABASE(), @@server_uuid;
SELECT id,resource_level,tenant_id,parent_menu_id,page_path,action_key,dependency_declared,dependency_revision FROM ui_action WHERE id=5799;
SELECT d.ui_action_id,d.api_endpoint_id,d.dependency_usage,a.resource_level,a.tenant_id,a.method,a.uri,a.enabled FROM ui_action_api_dependency d JOIN api_endpoint a ON a.id=d.api_endpoint_id WHERE d.ui_action_id=5799;
SELECT 'ENTRY' kind,r.requirement_group,r.permission_id,p.permission_code,r.negated FROM ui_action_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r.ui_action_id=5799 UNION ALL SELECT 'API',r.requirement_group,r.permission_id,p.permission_code,r.negated FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r.api_endpoint_id=21405;
SELECT role_id,carrier_type,carrier_id FROM role_navigation_grant WHERE carrier_type='UI_ACTION' AND carrier_id=5799;
SELECT version_domain,scope_type,tenant_id,version_seq,version_value,reason FROM runtime_version_signal WHERE version_domain='MENU_CONFIG' AND scope_type='TENANT' AND tenant_id=1;
SELECT id,dateexecuted,exectype FROM databasechangelog WHERE id='498-membership-entry-dependency';
