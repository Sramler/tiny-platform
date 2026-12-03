CREATE TABLE numbering_regulatory_ledger (
 id BIGINT NOT NULL AUTO_INCREMENT,tenant_id VARCHAR(64) NOT NULL,allocation_id BIGINT NOT NULL,
 number_value VARCHAR(256) NOT NULL,rule_code VARCHAR(64) NOT NULL,ledger_book VARCHAR(64) NOT NULL,
 fiscal_period VARCHAR(16) NOT NULL,business_type VARCHAR(64) NOT NULL,business_id VARCHAR(128) NOT NULL,
 status VARCHAR(16) NOT NULL,reversal_of_id BIGINT NULL,request_id VARCHAR(128) NOT NULL,
 posted_by VARCHAR(128) NOT NULL,posted_at DATETIME(6) NOT NULL,updated_at DATETIME(6) NOT NULL,
 PRIMARY KEY(id),UNIQUE KEY uk_numbering_regulatory_allocation(tenant_id,allocation_id),
 UNIQUE KEY uk_numbering_regulatory_request(tenant_id,request_id),
 KEY idx_numbering_regulatory_period(tenant_id,ledger_book,fiscal_period,id),
 KEY idx_numbering_regulatory_reversal(tenant_id,reversal_of_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE numbering_regulatory_governance (
 id BIGINT NOT NULL AUTO_INCREMENT,tenant_id VARCHAR(64) NOT NULL,ledger_entry_id BIGINT NOT NULL,
 action_type VARCHAR(16) NOT NULL,status VARCHAR(16) NOT NULL,reason VARCHAR(500) NOT NULL,
 request_id VARCHAR(128) NOT NULL,requested_by VARCHAR(128) NOT NULL,requested_at DATETIME(6) NOT NULL,
 approved_by VARCHAR(128) NULL,decided_at DATETIME(6) NULL,result_ledger_entry_id BIGINT NULL,
 PRIMARY KEY(id),UNIQUE KEY uk_numbering_regulatory_governance_request(tenant_id,request_id),
 KEY idx_numbering_regulatory_governance_pending(tenant_id,status,requested_at),
 KEY idx_numbering_regulatory_governance_entry(tenant_id,ledger_entry_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
