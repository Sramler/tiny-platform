-- Read-only before/after inventory. Watermarks are replaced with validated integers by the collector.
START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY;
SELECT JSON_OBJECT('kind','capture','at',CAST(NOW(6) AS CHAR),'database',DATABASE(),
 'serverUuid',@@server_uuid,'models',(SELECT COUNT(*) FROM process_model),
 'deployments',(SELECT COUNT(*) FROM ACT_RE_DEPLOYMENT),
 'testModels',(SELECT COUNT(*) FROM process_model WHERE name='专用内存内容验收'),
 'testDefinitions',(SELECT COUNT(*) FROM ACT_RE_PROCDEF WHERE KEY_='RV20261109_CONTENT_ONLY'),
 'policyEpoch',(SELECT epoch FROM pbac_policy_head WHERE id=1),
 'maxAuditId',(SELECT COALESCE(MAX(id),0) FROM authorization_audit_log),
 'maxHttpId',(SELECT COALESCE(MAX(id),0) FROM http_request_log));

WITH RECURSIVE lineage AS (
 SELECT ra.principal_id actor,ra.id assignment_id,ra.role_id effective_role_id,ra.start_time,ra.end_time,
  CAST(CONCAT(',',ra.role_id,',') AS CHAR(4096)) path,0 depth,0 cycle
 FROM role_assignment ra JOIN role r ON r.id=ra.role_id
 WHERE ra.principal_id IN(1481,3289) AND BINARY ra.principal_type=BINARY 'USER'
  AND BINARY ra.scope_type=BINARY 'PLATFORM' AND ra.scope_id IS NULL AND ra.tenant_id IS NULL
  AND BINARY ra.status=BINARY 'ACTIVE' AND ra.start_time<=NOW(6) AND (ra.end_time IS NULL OR ra.end_time>NOW(6))
  AND r.tenant_id IS NULL AND BINARY r.role_level=BINARY 'PLATFORM' AND r.enabled=TRUE
 UNION ALL
 SELECT l.actor,l.assignment_id,h.parent_role_id,l.start_time,l.end_time,
  CONCAT(l.path,h.parent_role_id,','),l.depth+1,LOCATE(CONCAT(',',h.parent_role_id,','),l.path)>0
 FROM lineage l JOIN role_hierarchy h ON h.child_role_id=l.effective_role_id JOIN role r ON r.id=h.parent_role_id
 WHERE h.tenant_id IS NULL AND r.tenant_id IS NULL AND BINARY r.role_level=BINARY 'PLATFORM'
  AND r.enabled=TRUE AND l.cycle=0 AND l.depth<32
)
SELECT JSON_OBJECT('kind','source','actor',l.actor,'assignmentId',l.assignment_id,'roleId',l.effective_role_id,
 'bindingId',rp.id,'action',p.permission_code,'startsAt',CAST(l.start_time AS CHAR),'endsAt',CAST(l.end_time AS CHAR),
 'scopeKind',a.scope_kind,'scopeId',a.scope_id,'resourceType',a.resource_type,'sourceReceiptId',a.receipt_id,
 'condition',c.condition_document,'cycle',l.cycle,'depth',l.depth,
 'bindingGenerationValid',a.binding_generation=b.generation,
 'conditionGenerationValid',a.condition_generation=g.generation,
 'conditionRevisionValid',a.condition_revision=c.revision,
 'conditionDigestValid',BINARY a.condition_sha256=BINARY SHA2(c.condition_document,256),
 'authorizationDigestValid',BINARY a.authorization_sha256=BINARY SHA2(a.authorization_document,256),
 'receiptMatches',r.receipt_id IS NOT NULL AND r.role_permission_id=a.role_permission_id
   AND r.binding_generation=a.binding_generation AND r.condition_generation=a.condition_generation
   AND r.condition_revision=a.condition_revision AND BINARY r.condition_sha256=BINARY a.condition_sha256
   AND BINARY r.scope_kind=BINARY a.scope_kind AND BINARY r.scope_id=BINARY a.scope_id
   AND BINARY r.action=BINARY a.action AND BINARY r.resource_type=BINARY a.resource_type
   AND r.activated_epoch=a.activated_epoch AND BINARY r.provenance_kind=BINARY a.provenance_kind
   AND BINARY r.provenance_id=BINARY a.provenance_id
   AND BINARY r.authorization_sha256=BINARY a.authorization_sha256
   AND BINARY r.authorization_document=BINARY a.authorization_document)
FROM lineage l JOIN role_permission rp ON rp.role_id=l.effective_role_id AND rp.normalized_tenant_id=0
JOIN permission p ON p.id=rp.permission_id AND p.normalized_tenant_id=0 AND p.enabled=TRUE
 AND BINARY p.permission_code IN('workflow:content:validate','workflow:content:normalize')
LEFT JOIN pbac_grant_condition c ON c.role_permission_id=rp.id
LEFT JOIN pbac_source_authorization a ON a.role_permission_id=rp.id
LEFT JOIN pbac_source_authorization_receipt r ON r.receipt_id=a.receipt_id
LEFT JOIN pbac_authorization_source_revision b ON b.source_kind='ROLE_PERMISSION' AND b.source_id=rp.id
LEFT JOIN pbac_authorization_source_revision g ON g.source_kind='CONDITION' AND g.source_id=rp.id
ORDER BY l.actor,l.assignment_id,l.effective_role_id,rp.id;

SELECT JSON_OBJECT('kind','authorizationEvent','id',id,'eventType',event_type,'actorId',actor_user_id,
 'scopeType',scope_type,'scopeId',scope_id,'module',module,'action',resource_permission,
 'result',result,'reason',result_reason,'detail',event_detail,'at',CAST(created_at AS CHAR))
FROM authorization_audit_log
WHERE id>__AUDIT_AFTER__ AND actor_user_id IN(1481,3289)
 AND resource_permission IN('workflow:content:validate','workflow:content:normalize') ORDER BY id;

SELECT JSON_OBJECT('kind','httpRequest','id',id,'method',method,'path',raw_path,'pathTemplate',path_template,
 'status',status,'actor',user_id,'tenantId',tenant_id,'requestId',request_id,'traceId',trace_id,'at',CAST(request_at AS CHAR))
FROM http_request_log WHERE id>__HTTP_AFTER__
 AND raw_path IN('/process/validate','/process/fix-validation-errors')
 AND user_id IN('platform_admin','platform_governance_reviewer') ORDER BY id;
COMMIT;
