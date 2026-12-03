-- The application launches this particular approval form with the selected platform user.
-- Identify both ends by their installed resource identities, independently of who holds a role.
INSERT INTO ui_action_function_reference (source_ui_action_id,target_ui_action_id,owner_scope_id)
WITH candidates AS (
    SELECT u.id,u.parent_menu_id,u.page_path,u.action_key,u.presentation_kind,
           BINARY u.name=BINARY 'platform-users-submit' AS is_source
    FROM ui_action u
    WHERE u.tenant_id IS NULL AND u.resource_level='PLATFORM'
      AND (BINARY u.name=BINARY 'platform-users-submit'
           OR (BINARY u.page_path=BINARY '/platform/role-assignment-requests' AND BINARY u.action_key=BINARY 'submit'))
), verified AS (
    SELECT c.is_source,
           CASE WHEN c.presentation_kind='UI_ACTION' AND BINARY c.action_key=BINARY 'submit'
             AND (NOT c.is_source OR BINARY c.page_path=BINARY '/platform/users/governance')
             AND EXISTS (
                 SELECT 1 FROM menu m WHERE m.id=c.parent_menu_id AND m.tenant_id IS NULL
                   AND m.resource_level='PLATFORM' AND m.type=1 AND BINARY m.path=BINARY c.page_path
             )
             AND (SELECT COUNT(*) FROM ui_action_permission_requirement r WHERE r.ui_action_id=c.id)=1
             AND EXISTS (
                 SELECT 1 FROM ui_action_permission_requirement r JOIN permission p ON p.id=r.permission_id
                 WHERE r.ui_action_id=c.id AND r.tenant_id IS NULL AND r.requirement_group=0 AND r.negated=FALSE
                   AND p.normalized_tenant_id=0 AND BINARY p.permission_code=BINARY 'platform:role:approval:submit'
             )
             AND (c.is_source OR EXISTS (
                 SELECT 1 FROM ui_action_api_dependency d JOIN api_endpoint e ON e.id=d.api_endpoint_id
                 JOIN api_resource_binding b ON b.http_method=e.method AND BINARY b.route_template=BINARY e.uri
                 WHERE d.ui_action_id=c.id AND d.dependency_purpose='EXECUTE' AND d.authorization_relation='CURRENT_ACTION'
                   AND BINARY d.business_action=BINARY 'platform:role:approval:submit' AND e.tenant_id IS NULL
                   AND e.resource_level='PLATFORM' AND e.method='POST' AND BINARY e.uri=BINARY '/platform/role-assignment-requests'
                   AND b.scope='PLATFORM' AND BINARY b.platform_execution_point=BINARY 'role-approval.submit'
             ))
           THEN c.id END AS verified_id
    FROM candidates c
)
-- No shortcut installed means no edge to seed. An installed shortcut must have exactly one
-- valid source and provider. A missing or ambiguous end fails the NOT NULL constraints.
SELECT CASE WHEN SUM(is_source)=1 THEN MAX(CASE WHEN is_source THEN verified_id END) END,
       CASE WHEN SUM(NOT is_source)=1 THEN MAX(CASE WHEN NOT is_source THEN verified_id END) END,
       0
FROM verified
HAVING SUM(is_source)>0;
