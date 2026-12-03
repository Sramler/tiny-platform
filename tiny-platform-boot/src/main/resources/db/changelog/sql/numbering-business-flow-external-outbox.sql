CREATE TABLE numbering_external_identifier (
  id VARCHAR(36) NOT NULL, tenant_id VARCHAR(64) NOT NULL,
  aggregate_type VARCHAR(64) NOT NULL, aggregate_id VARCHAR(128) NOT NULL,
  external_system VARCHAR(64) NOT NULL, external_type VARCHAR(64) NOT NULL,
  external_number VARCHAR(256) NOT NULL, metadata_json JSON NOT NULL,
  request_id VARCHAR(128) NOT NULL, created_at DATETIME(6) NOT NULL,
  PRIMARY KEY (id), UNIQUE KEY uk_numbering_external_request (tenant_id, request_id),
  UNIQUE KEY uk_numbering_external_value (tenant_id, external_system, external_type, external_number),
  KEY idx_numbering_external_aggregate (tenant_id, aggregate_type, aggregate_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE numbering_business_relation (
  id VARCHAR(36) NOT NULL, tenant_id VARCHAR(64) NOT NULL,
  relation_type VARCHAR(24) NOT NULL, source_type VARCHAR(64) NOT NULL,
  source_id VARCHAR(128) NOT NULL, target_type VARCHAR(64) NOT NULL,
  target_id VARCHAR(128) NOT NULL, metadata_json JSON NOT NULL,
  request_id VARCHAR(128) NOT NULL, created_at DATETIME(6) NOT NULL,
  PRIMARY KEY (id), UNIQUE KEY uk_numbering_relation_request (tenant_id, request_id),
  UNIQUE KEY uk_numbering_relation_edge (tenant_id, relation_type, source_type, source_id, target_type, target_id),
  KEY idx_numbering_relation_target (tenant_id, target_type, target_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE numbering_outbox_event (
  id VARCHAR(36) NOT NULL, tenant_id VARCHAR(64) NOT NULL,
  event_type VARCHAR(64) NOT NULL, aggregate_type VARCHAR(64) NOT NULL,
  aggregate_id VARCHAR(128) NOT NULL, payload_json JSON NOT NULL,
  request_id VARCHAR(128) NOT NULL, status VARCHAR(16) NOT NULL,
  attempts INT NOT NULL DEFAULT 0, occurred_at DATETIME(6) NOT NULL,
  available_at DATETIME(6) NOT NULL, lease_owner VARCHAR(128) NULL,
  lease_until DATETIME(6) NULL, published_at DATETIME(6) NULL,
  last_error VARCHAR(500) NULL, created_at DATETIME(6) NOT NULL,
  PRIMARY KEY (id), UNIQUE KEY uk_numbering_outbox_request (tenant_id, event_type, request_id),
  KEY idx_numbering_outbox_delivery (status, available_at, lease_until)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
