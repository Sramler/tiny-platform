SELECT id,exectype,dateexecuted FROM databasechangelog WHERE id LIKE '505-%' ORDER BY orderexecuted;
SELECT 'menu_edges' label,COUNT(*) amount FROM menu_api_dependency
UNION ALL SELECT 'ui_edges',COUNT(*) FROM ui_action_api_dependency
UNION ALL SELECT 'receipts',COUNT(*) FROM api_dependency_semantics_receipt WHERE migration_id='505-api-dependency-semantics';
SELECT 'menu_unclassified' label,COUNT(*) amount FROM menu_api_dependency WHERE dependency_purpose='LEGACY'
UNION ALL SELECT 'ui_unclassified',COUNT(*) FROM ui_action_api_dependency WHERE dependency_purpose='LEGACY'
UNION ALL SELECT 'menu_mapping_unresolved',COUNT(*) FROM menu_api_dependency WHERE business_action IS NULL
UNION ALL SELECT 'ui_mapping_unresolved',COUNT(*) FROM ui_action_api_dependency WHERE business_action IS NULL;
SELECT COUNT(*) changed_managed_usage FROM api_dependency_semantics_receipt r
JOIN ui_action_api_dependency d ON d.ui_action_id=r.owner_id AND d.api_endpoint_id=r.api_endpoint_id
WHERE r.owner_kind='UI_ACTION' AND r.migration_id='505-api-dependency-semantics'
AND JSON_UNQUOTE(JSON_EXTRACT(r.before_document,'$.dependencyUsage'))<>d.dependency_usage;
SELECT COUNT(*) stale_menu_revisions FROM api_dependency_semantics_receipt r JOIN menu o ON o.id=r.owner_id
WHERE r.owner_kind='MENU' AND r.migration_id='505-api-dependency-semantics'
AND o.dependency_revision<=CAST(JSON_UNQUOTE(JSON_EXTRACT(r.before_document,'$.ownerDependencyRevision')) AS UNSIGNED);
SELECT COUNT(*) stale_ui_revisions FROM api_dependency_semantics_receipt r JOIN ui_action o ON o.id=r.owner_id
WHERE r.owner_kind='UI_ACTION' AND r.migration_id='505-api-dependency-semantics'
AND o.dependency_revision<=CAST(JSON_UNQUOTE(JSON_EXTRACT(r.before_document,'$.ownerDependencyRevision')) AS UNSIGNED);
SELECT epoch FROM pbac_policy_head WHERE id=1;
SELECT revision FROM operation_configuration_head WHERE id=1;
SELECT COUNT(*) test_resource_residuals FROM ui_action WHERE name LIKE 'rv20261106-action-relation-%';
