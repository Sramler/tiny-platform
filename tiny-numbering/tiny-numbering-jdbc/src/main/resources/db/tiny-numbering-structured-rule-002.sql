CREATE TABLE document_number_rule_element (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(64) NOT NULL,
    rule_version_id BIGINT NOT NULL,
    element_key VARCHAR(64) NOT NULL,
    order_no INT NOT NULL,
    element_type VARCHAR(24) NOT NULL,
    literal_value VARCHAR(256) NULL,
    source_ref VARCHAR(128) NULL,
    format_pattern VARCHAR(64) NULL,
    element_length INT NULL,
    separator_before VARCHAR(8) NULL,
    separator_after VARCHAR(8) NULL,
    padding_direction VARCHAR(16) NULL,
    padding_char VARCHAR(1) NULL,
    overflow_policy VARCHAR(24) NULL,
    default_value VARCHAR(128) NULL,
    sequence_partition_flag TINYINT(1) NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_document_number_rule_element_key
      (tenant_id, rule_version_id, element_key),
    UNIQUE KEY uk_document_number_rule_element_order
      (tenant_id, rule_version_id, order_no),
    KEY idx_document_number_rule_element_version
      (tenant_id, rule_version_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

