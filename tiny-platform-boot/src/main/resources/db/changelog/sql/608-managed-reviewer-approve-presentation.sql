-- An initialization receipt identifies the managed role. An absent/revoked source
-- is deliberately not a candidate. Neither an account name nor the role code alone suffices.
CREATE TEMPORARY TABLE reviewer608_source (
    role_id BIGINT PRIMARY KEY,
    permission_id BIGINT NOT NULL,
    source_id BIGINT NOT NULL,
    receipt_id VARCHAR(128) NOT NULL,
    business_fingerprint CHAR(64) NOT NULL,
    source_valid INT NOT NULL CHECK (source_valid = 1)
);

INSERT INTO reviewer608_source
SELECT r.id, p.id, rp.id, a.receipt_id,
       SHA2(CONCAT_WS(':',rp.id,a.receipt_id,a.binding_generation,a.condition_generation,
                      a.condition_revision,a.condition_sha256,a.authorization_sha256),256),
       IF(BINARY r.code=BINARY 'ROLE_PLATFORM_GOVERNANCE_REVIEWER'
          AND r.builtin=1 AND r.tenant_id IS NULL AND r.role_level='PLATFORM'
          AND BINARY a.action=BINARY p.permission_code AND a.scope_kind='PLATFORM' AND a.scope_id='platform'
          AND a.resource_type='role-assignment-request' AND c.revision=a.condition_revision
          AND bg.generation=a.binding_generation AND bg.generation>0
          AND cg.generation=a.condition_generation AND cg.generation>0
          AND BINARY SHA2(c.condition_document,256)=BINARY a.condition_sha256
          AND BINARY SHA2(a.authorization_document,256)=BINARY a.authorization_sha256
          AND proof.receipt_id IS NOT NULL AND proof.role_permission_id=rp.id
          AND proof.binding_generation=a.binding_generation AND proof.condition_generation=a.condition_generation
          AND proof.condition_revision=a.condition_revision AND BINARY proof.condition_sha256=BINARY a.condition_sha256
          AND BINARY proof.scope_kind=BINARY a.scope_kind AND BINARY proof.scope_id=BINARY a.scope_id
          AND BINARY proof.action=BINARY a.action AND BINARY proof.resource_type=BINARY a.resource_type
          AND BINARY proof.authorization_document=BINARY a.authorization_document AND BINARY proof.authorization_sha256=BINARY a.authorization_sha256
          AND proof.activated_epoch=a.activated_epoch AND BINARY proof.provenance_kind=BINARY a.provenance_kind
          AND BINARY proof.provenance_id=BINARY a.provenance_id
          AND BINARY JSON_UNQUOTE(JSON_EXTRACT(a.authorization_document,'$.id'))=BINARY a.receipt_id
          AND BINARY JSON_UNQUOTE(JSON_EXTRACT(a.authorization_document,'$.scope.kind'))=BINARY a.scope_kind
          AND BINARY JSON_UNQUOTE(JSON_EXTRACT(a.authorization_document,'$.scope.id'))=BINARY a.scope_id
          AND BINARY JSON_UNQUOTE(JSON_EXTRACT(a.authorization_document,'$.action'))=BINARY a.action
          AND BINARY JSON_UNQUOTE(JSON_EXTRACT(a.authorization_document,'$.resourceType'))=BINARY a.resource_type,1,0)
FROM pbac_role_reviewer_initialization i
JOIN role r ON r.id=i.role_id AND r.enabled=1
JOIN role_permission rp ON rp.role_id=r.id AND rp.tenant_id IS NULL
JOIN permission p ON p.id=rp.permission_id AND p.tenant_id IS NULL AND p.enabled=1
JOIN pbac_source_authorization a ON a.role_permission_id=rp.id
LEFT JOIN pbac_source_authorization_receipt proof ON proof.receipt_id=a.receipt_id
LEFT JOIN pbac_grant_condition c ON c.role_permission_id=rp.id
LEFT JOIN pbac_authorization_source_revision bg ON bg.source_kind='ROLE_PERMISSION' AND bg.source_id=rp.id
LEFT JOIN pbac_authorization_source_revision cg ON cg.source_kind='CONDITION' AND cg.source_id=rp.id
WHERE i.initialization_key='PLATFORM_ROLE_REVIEWER'
  AND (BINARY p.permission_code=BINARY 'platform:role:approval:approve' OR BINARY a.action=BINARY 'platform:role:approval:approve')
FOR UPDATE;

-- Require the exact normal menu path, the approve button's sole positive business
-- requirement, and its primary POST execution point. Each semantic identity is unique.
CREATE TEMPORARY TABLE reviewer608_carrier (
    role_id BIGINT PRIMARY KEY, directory_id BIGINT NOT NULL, page_id BIGINT NOT NULL, button_id BIGINT NOT NULL
);

INSERT INTO reviewer608_carrier
SELECT s.role_id, root.id, page.id, u.id
FROM reviewer608_source s
JOIN menu root ON root.tenant_id IS NULL AND root.resource_level='PLATFORM' AND root.enabled=1
    AND root.type=0 AND root.parent_id IS NULL AND BINARY root.path=BINARY '/system'
JOIN menu page ON page.tenant_id IS NULL AND page.resource_level='PLATFORM' AND page.enabled=1
    AND page.type=1 AND page.parent_id=root.id AND BINARY page.path=BINARY '/platform/role-assignment-requests'
JOIN ui_action u ON u.tenant_id IS NULL AND u.resource_level='PLATFORM' AND u.enabled=1
    AND u.parent_menu_id=page.id AND u.parent_ui_action_id IS NULL AND u.presentation_kind='UI_ACTION'
    AND BINARY u.page_path=BINARY page.path AND BINARY u.action_key=BINARY 'approve'
JOIN ui_action_permission_requirement q ON q.ui_action_id=u.id AND q.tenant_id IS NULL
    AND q.permission_id=s.permission_id AND q.requirement_group=0 AND q.negated=0
JOIN ui_action_api_dependency d ON d.ui_action_id=u.id AND d.dependency_purpose='EXECUTE'
    AND d.authorization_relation='CURRENT_ACTION' AND d.dependency_usage='REQUIRED'
    AND BINARY d.business_action=BINARY 'platform:role:approval:approve'
JOIN api_endpoint ep ON ep.id=d.api_endpoint_id AND ep.tenant_id IS NULL AND ep.resource_level='PLATFORM'
    AND ep.required_permission_id=s.permission_id AND BINARY ep.permission=BINARY d.business_action
    AND ep.enabled=1 AND ep.method='POST' AND BINARY ep.uri=BINARY '/platform/role-assignment-requests/{id}/approve'
JOIN api_resource_binding ab ON ab.http_method=ep.method AND BINARY ab.route_template=BINARY ep.uri
    AND ab.scope='PLATFORM' AND ab.platform_execution_point='role-approval.approve'
JOIN operation_execution_binding eb ON eb.execution_point=ab.platform_execution_point AND BINARY eb.action=BINARY d.business_action
    AND (d.execution_point IS NULL OR BINARY d.execution_point=BINARY eb.execution_point)
WHERE NOT EXISTS (SELECT 1 FROM ui_action_permission_requirement other WHERE other.ui_action_id=u.id AND other.id<>q.id)
  AND NOT EXISTS (SELECT 1 FROM ui_action_api_dependency other WHERE other.ui_action_id=u.id AND other.dependency_purpose='EXECUTE' AND other.api_endpoint_id<>ep.id)
FOR SHARE;

CREATE TEMPORARY TABLE reviewer608_guard (ok INT NOT NULL CHECK (ok=1));
INSERT INTO reviewer608_guard SELECT IF(c.button_id IS NOT NULL,1,0)
FROM reviewer608_source s LEFT JOIN reviewer608_carrier c ON c.role_id=s.role_id;

-- Keep both parent selections as operator choices. Never synthesize a missing menu.
-- An existing button or prior repair is untouched, including after an explicit removal.
CREATE TEMPORARY TABLE reviewer608_delta (
    role_id BIGINT PRIMARY KEY, button_id BIGINT NOT NULL, prior_revision BIGINT NOT NULL,
    source_id BIGINT NOT NULL, source_receipt VARCHAR(128) NOT NULL, business_fingerprint CHAR(64) NOT NULL
);
INSERT INTO reviewer608_delta
SELECT c.role_id,c.button_id,v.revision,s.source_id,s.receipt_id,s.business_fingerprint
FROM reviewer608_carrier c JOIN reviewer608_source s ON s.role_id=c.role_id
JOIN role_navigation_grant root ON root.role_id=c.role_id AND root.carrier_type='MENU' AND root.carrier_id=c.directory_id
JOIN role_navigation_grant page ON page.role_id=c.role_id AND page.carrier_type='MENU' AND page.carrier_id=c.page_id
JOIN role_navigation_revision v ON v.role_id=c.role_id
WHERE NOT EXISTS (SELECT 1 FROM role_navigation_grant g WHERE g.role_id=c.role_id AND g.carrier_type='UI_ACTION' AND g.carrier_id=c.button_id)
  AND NOT EXISTS (SELECT 1 FROM role_navigation_lineage_receipt l WHERE l.role_id=c.role_id AND l.repair_id='managed-reviewer-approve-608')
FOR UPDATE;

INSERT INTO role_navigation_lineage_receipt
    (repair_id,role_id,original_document,replacement_document,business_fingerprint,prior_revision,result_revision,created_at)
SELECT 'managed-reviewer-approve-608',d.role_id,
       JSON_OBJECT('selected',(SELECT JSON_ARRAYAGG(JSON_OBJECT('carrierType',g.carrier_type,'carrierId',g.carrier_id))
                               FROM role_navigation_grant g WHERE g.role_id=d.role_id)),
       JSON_OBJECT('added',JSON_OBJECT('carrierType','UI_ACTION','carrierId',d.button_id),
                   'sourceId',d.source_id,'sourceReceipt',d.source_receipt),
       d.business_fingerprint,d.prior_revision,d.prior_revision+1,NOW(6)
FROM reviewer608_delta d;
INSERT INTO role_navigation_grant(role_id,carrier_type,carrier_id,created_at,created_by)
SELECT role_id,'UI_ACTION',button_id,NOW(6),NULL FROM reviewer608_delta;
UPDATE role_navigation_revision v JOIN reviewer608_delta d ON d.role_id=v.role_id AND d.prior_revision=v.revision
SET v.revision=v.revision+1;
INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at)
SELECT 'MENU_CONFIG',NULL,'PLATFORM',NULL,UUID(),1,'managed-reviewer-approve-608',NOW(6),NOW(6)
FROM reviewer608_delta
ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason='managed-reviewer-approve-608',updated_at=NOW(6);
INSERT INTO reviewer608_guard
SELECT IF(v.revision=d.prior_revision+1 AND g.carrier_id=d.button_id,1,0)
FROM reviewer608_delta d LEFT JOIN role_navigation_revision v ON v.role_id=d.role_id
LEFT JOIN role_navigation_grant g ON g.role_id=d.role_id AND g.carrier_type='UI_ACTION' AND g.carrier_id=d.button_id;

DROP TEMPORARY TABLE reviewer608_delta;
DROP TEMPORARY TABLE reviewer608_guard;
DROP TEMPORARY TABLE reviewer608_carrier;
DROP TEMPORARY TABLE reviewer608_source;
