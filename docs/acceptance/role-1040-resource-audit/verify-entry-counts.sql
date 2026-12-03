-- Run against the verified tiny_web deployment after migrations 490–492.
SET TRANSACTION ISOLATION LEVEL REPEATABLE READ;
START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY;

SELECT carrier_type, COUNT(*) AS selected_entries
FROM role_navigation_grant WHERE role_id = 1040 GROUP BY carrier_type;

WITH edges AS (
    SELECT g.carrier_type, g.carrier_id, d.api_endpoint_id, 'REQUIRED' AS dependency_usage
    FROM role_navigation_grant g JOIN menu_api_dependency d ON d.menu_id = g.carrier_id
    WHERE g.role_id = 1040 AND g.carrier_type = 'MENU'
    UNION ALL
    SELECT g.carrier_type, g.carrier_id, d.api_endpoint_id, d.dependency_usage
    FROM role_navigation_grant g JOIN ui_action_api_dependency d ON d.ui_action_id = g.carrier_id
    WHERE g.role_id = 1040 AND g.carrier_type = 'UI_ACTION'
)
SELECT dependency_usage, COUNT(*) AS direct_edges,
       COUNT(DISTINCT carrier_type, carrier_id) AS owners_with_edges,
       COUNT(DISTINCT api_endpoint_id) AS distinct_endpoints
FROM edges GROUP BY dependency_usage;

SELECT COUNT(*) AS business_bindings, COUNT(c.role_permission_id) AS conditional_bindings,
       COUNT(a.role_permission_id) AS current_source_rows
FROM role_permission rp
LEFT JOIN pbac_grant_condition c ON c.role_permission_id = rp.id
LEFT JOIN pbac_source_authorization a ON a.role_permission_id = rp.id
WHERE rp.role_id = 1040;

COMMIT;
