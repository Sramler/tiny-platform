-- Expected: zero rows. Each enabled tenant permission needs its own foundation carrier.
-- A PLATFORM record alone is not sufficient. Existing disabled/restricted rows are reported,
-- never automatically enabled or overwritten.
SELECT p.tenant_id, s.method, s.uri, p.permission_code
FROM api_endpoint s
JOIN permission original ON original.id=s.required_permission_id AND original.tenant_id IS NULL
JOIN permission p ON p.permission_code=original.permission_code
  AND p.tenant_id IS NOT NULL AND p.enabled=1
WHERE s.resource_level='PLATFORM' AND s.tenant_id IS NULL AND s.enabled=1
  AND (s.name LIKE 'platform-foundation-%' OR (s.uri='/sys/roles' AND s.method='GET'))
  AND NOT EXISTS (
    SELECT 1 FROM api_endpoint e
    JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id
    JOIN permission rp ON rp.id=r.permission_id AND rp.tenant_id=e.tenant_id
    WHERE e.tenant_id=p.tenant_id AND e.resource_level='TENANT' AND e.enabled=1
      AND UPPER(TRIM(e.method))=UPPER(TRIM(s.method))
      AND TRIM(TRAILING '/' FROM e.uri)=TRIM(TRAILING '/' FROM s.uri)
      AND e.required_permission_id=p.id AND rp.id=p.id AND r.negated=0
  )
ORDER BY p.tenant_id,s.uri,s.method;
