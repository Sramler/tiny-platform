CREATE TABLE document_number_rule (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(64) NOT NULL,
    rule_code VARCHAR(64) NOT NULL,
    current_version_id BIGINT NULL,
    status VARCHAR(16) NOT NULL,
    lock_version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_document_number_rule_tenant_code (tenant_id, rule_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE document_number_rule_version (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(64) NOT NULL,
    rule_id BIGINT NOT NULL,
    version_no INT NOT NULL,
    pattern VARCHAR(256) NOT NULL,
    reset_cycle VARCHAR(16) NOT NULL,
    timezone VARCHAR(64) NOT NULL,
    initial_value BIGINT NOT NULL DEFAULT 1,
    step_value INT NOT NULL DEFAULT 1,
    max_value BIGINT NULL,
    allowed_variables VARCHAR(1000) NOT NULL DEFAULT '',
    status VARCHAR(16) NOT NULL,
    published_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_document_number_rule_version
      (tenant_id, rule_id, version_no),
    KEY idx_document_number_rule_version_rule (tenant_id, rule_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE sequence_state (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(64) NOT NULL,
    namespace VARCHAR(64) NOT NULL,
    sequence_key VARCHAR(128) NOT NULL,
    period_key VARCHAR(32) NOT NULL,
    partition_key VARCHAR(128) NOT NULL DEFAULT '',
    current_value BIGINT NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_sequence_state_scope
      (tenant_id, namespace, sequence_key, period_key, partition_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE sequence_allocation (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(64) NOT NULL,
    namespace VARCHAR(64) NOT NULL,
    sequence_key VARCHAR(128) NOT NULL,
    request_id VARCHAR(128) NOT NULL,
    sequence_value BIGINT NOT NULL,
    period_key VARCHAR(32) NOT NULL,
    partition_key VARCHAR(128) NOT NULL DEFAULT '',
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_sequence_allocation_request
      (tenant_id, namespace, sequence_key, request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE document_number_allocation (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(64) NOT NULL,
    rule_code VARCHAR(64) NOT NULL,
    rule_version INT NOT NULL,
    request_id VARCHAR(128) NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    business_type VARCHAR(64) NOT NULL,
    business_id VARCHAR(128) NULL,
    document_number VARCHAR(128) NOT NULL,
    sequence_value BIGINT NOT NULL,
    period_key VARCHAR(32) NOT NULL,
    partition_key VARCHAR(128) NOT NULL DEFAULT '',
    status VARCHAR(16) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    bound_at DATETIME(6) NULL,
    expires_at DATETIME(6) NULL,
    terminal_at DATETIME(6) NULL,
    terminal_reason VARCHAR(500) NULL,
    active_business_key VARCHAR(193)
      GENERATED ALWAYS AS (
        CASE
          WHEN status IN ('RESERVED', 'BOUND') AND business_id IS NOT NULL
            THEN CONCAT(business_type, ':', business_id)
          ELSE NULL
        END
      ) STORED,
    PRIMARY KEY (id),
    UNIQUE KEY uk_document_number_allocation_request
      (tenant_id, rule_code, request_id),
    UNIQUE KEY uk_document_number_allocation_number
      (tenant_id, document_number),
    UNIQUE KEY uk_document_number_allocation_active_business
      (tenant_id, active_business_key),
    KEY idx_document_number_allocation_expiry
      (tenant_id, status, expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE document_number_replacement (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(64) NOT NULL,
    original_allocation_id BIGINT NOT NULL,
    replacement_allocation_id BIGINT NOT NULL,
    request_id VARCHAR(128) NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_document_number_replacement_original
      (tenant_id, original_allocation_id),
    UNIQUE KEY uk_document_number_replacement_new
      (tenant_id, replacement_allocation_id),
    UNIQUE KEY uk_document_number_replacement_request
      (tenant_id, request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE document_number_allocation_history (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(64) NOT NULL,
    allocation_id BIGINT NOT NULL,
    source_status VARCHAR(16) NULL,
    target_status VARCHAR(16) NOT NULL,
    request_id VARCHAR(128) NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_document_number_history_request
      (tenant_id, allocation_id, request_id),
    KEY idx_document_number_history_allocation
      (tenant_id, allocation_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
