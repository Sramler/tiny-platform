SET FOREIGN_KEY_CHECKS=0;

CREATE TABLE `account_baseline_head` (
  `family` varchar(32) COLLATE utf8mb4_bin NOT NULL,
  `scope_type` varchar(16) COLLATE utf8mb4_bin NOT NULL,
  `revision` bigint NOT NULL,
  `digest` char(64) COLLATE utf8mb4_bin NOT NULL,
  `enabled` tinyint(1) NOT NULL,
  PRIMARY KEY (`family`,`scope_type`),
  CONSTRAINT `account_baseline_head_chk_1` CHECK ((`scope_type` in (_utf8mb4'PLATFORM',_utf8mb4'TENANT'))),
  CONSTRAINT `account_baseline_head_chk_2` CHECK ((`revision` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE `account_baseline_rule` (
  `family` varchar(32) COLLATE utf8mb4_bin NOT NULL,
  `scope_type` varchar(16) COLLATE utf8mb4_bin NOT NULL,
  `action` varchar(128) COLLATE utf8mb4_bin NOT NULL,
  `resource_type` varchar(128) COLLATE utf8mb4_bin NOT NULL,
  `condition_document` longtext COLLATE utf8mb4_bin NOT NULL,
  `revision` bigint NOT NULL,
  PRIMARY KEY (`family`,`scope_type`,`action`),
  KEY `fk_account_baseline_action` (`action`),
  CONSTRAINT `fk_account_baseline_action` FOREIGN KEY (`action`) REFERENCES `operation_definition` (`action`) ON DELETE RESTRICT,
  CONSTRAINT `account_baseline_rule_chk_1` CHECK ((`scope_type` in (_utf8mb4'PLATFORM',_utf8mb4'TENANT'))),
  CONSTRAINT `account_baseline_rule_chk_2` CHECK ((`revision` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE `account_page_grant_backfill_receipt` (
  `role_id` bigint NOT NULL,
  `menu_id` bigint NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`role_id`,`menu_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `account_password_migration_receipt` (
  `credential_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `previous_realm` varchar(64) NOT NULL,
  `previous_generation` bigint NOT NULL,
  `material_sha256` char(64) NOT NULL,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`credential_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `account_workbench_requirement_receipt` (
  `requirement_id` bigint NOT NULL,
  `original_document` json NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`requirement_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `api_dependency_semantics_receipt` (
  `migration_id` varchar(96) COLLATE utf8mb4_bin NOT NULL,
  `owner_kind` varchar(16) COLLATE utf8mb4_bin NOT NULL,
  `owner_id` bigint NOT NULL,
  `api_endpoint_id` bigint NOT NULL,
  `before_document` json NOT NULL,
  `after_document` json NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`migration_id`,`owner_kind`,`owner_id`,`api_endpoint_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE `api_endpoint` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID，NULL=平台模板',
  `resource_level` varchar(16) NOT NULL DEFAULT 'TENANT' COMMENT '模板层级：PLATFORM/TENANT',
  `name` varchar(100) NOT NULL COMMENT '接口内部名',
  `title` varchar(100) NOT NULL DEFAULT '' COMMENT '接口标题',
  `uri` varchar(200) NOT NULL DEFAULT '' COMMENT 'API 路径模板',
  `method` varchar(10) NOT NULL DEFAULT '' COMMENT 'HTTP 方法',
  `permission` varchar(100) DEFAULT NULL,
  `required_permission_id` bigint DEFAULT NULL COMMENT '显式绑定的 permission.id',
  `enabled` tinyint(1) NOT NULL DEFAULT '1' COMMENT '启用状态',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` bigint DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `updated_by` bigint DEFAULT NULL COMMENT '更新人',
  `requirements_revision` bigint NOT NULL DEFAULT '0',
  `uri_shape` varchar(200) NOT NULL DEFAULT '',
  PRIMARY KEY (`id`),
  KEY `idx_api_endpoint_tenant_uri_method` (`tenant_id`,`uri`,`method`),
  KEY `idx_api_endpoint_required_permission` (`required_permission_id`),
  KEY `idx_api_endpoint_owner_name` (`tenant_id`,`name`),
  KEY `idx_api_endpoint_owner_method_shape` (`tenant_id`,`method`,`uri_shape`),
  CONSTRAINT `fk_api_endpoint_required_permission` FOREIGN KEY (`required_permission_id`) REFERENCES `permission` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='API 端点载体表';

CREATE TABLE `api_endpoint_permission_requirement` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID，NULL=平台模板',
  `api_endpoint_id` bigint NOT NULL COMMENT '载体接口ID',
  `requirement_group` int NOT NULL DEFAULT '0' COMMENT '组合组号；0=与 required_permission_id 对齐的兼容组',
  `sort_order` int NOT NULL DEFAULT '1' COMMENT '组内排序',
  `permission_id` bigint NOT NULL COMMENT '命中的 permission.id',
  `negated` tinyint(1) NOT NULL DEFAULT '0' COMMENT '是否为排除条件',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` bigint DEFAULT NULL,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `updated_by` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_api_endpoint_permission_requirement_rule` (`api_endpoint_id`,`requirement_group`,`sort_order`,`permission_id`,`negated`),
  KEY `idx_api_endpoint_permission_requirement_endpoint` (`api_endpoint_id`),
  KEY `idx_api_endpoint_permission_requirement_permission` (`permission_id`),
  CONSTRAINT `fk_api_endpoint_permission_requirement_endpoint` FOREIGN KEY (`api_endpoint_id`) REFERENCES `api_endpoint` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_api_endpoint_permission_requirement_permission` FOREIGN KEY (`permission_id`) REFERENCES `permission` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='接口载体组合权限需求';

CREATE TABLE `api_resource_binding` (
  `id` bigint NOT NULL,
  `binding_id` varchar(100) COLLATE utf8mb4_bin NOT NULL,
  `http_method` varchar(10) COLLATE utf8mb4_bin NOT NULL,
  `route_template` varchar(255) COLLATE utf8mb4_bin NOT NULL,
  `variable_types` varchar(1000) COLLATE utf8mb4_bin NOT NULL,
  `tenant_execution_point` varchar(150) COLLATE utf8mb4_bin NOT NULL,
  `platform_execution_point` varchar(150) COLLATE utf8mb4_bin NOT NULL,
  `resource_expression` varchar(255) COLLATE utf8mb4_bin NOT NULL,
  `scope` varchar(32) COLLATE utf8mb4_bin NOT NULL,
  `credential_admission` varchar(32) COLLATE utf8mb4_bin NOT NULL,
  `usage_contract` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT '',
  `usage_target_path` varchar(255) COLLATE utf8mb4_bin NOT NULL DEFAULT '',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_api_resource_binding_route` (`http_method`,`route_template`),
  KEY `idx_api_binding_platform_point` (`platform_execution_point`,`id`),
  KEY `idx_api_binding_tenant_point` (`tenant_execution_point`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE `api_resource_execution` (
  `binding_row_id` bigint NOT NULL,
  `command_key` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `tenant_execution_point` varchar(150) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `platform_execution_point` varchar(150) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  PRIMARY KEY (`binding_row_id`,`command_key`),
  UNIQUE KEY `uk_api_execution_tenant` (`binding_row_id`,`tenant_execution_point`),
  UNIQUE KEY `uk_api_execution_platform` (`binding_row_id`,`platform_execution_point`),
  CONSTRAINT `fk_api_execution_binding` FOREIGN KEY (`binding_row_id`) REFERENCES `api_resource_binding` (`id`) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE `authorization_audit_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID（平台级事件可为NULL）',
  `event_type` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '事件类型：ROLE_ASSIGNMENT_GRANT/REVOKE, DATA_SCOPE_UPSERT/DELETE, CONSTRAINT_RULE_UPSERT/DELETE, ORG_UNIT_CREATE/UPDATE/DELETE, USER_UNIT_ASSIGN/REMOVE, CONSTRAINT_VIOLATION 等',
  `actor_user_id` bigint DEFAULT NULL COMMENT '执行操作的用户ID',
  `target_user_id` bigint DEFAULT NULL COMMENT '受影响的用户ID（如被赋权/撤权用户）',
  `scope_type` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '作用域类型：PLATFORM/TENANT/ORG/DEPT',
  `scope_id` bigint DEFAULT NULL COMMENT '作用域ID',
  `role_id` bigint DEFAULT NULL COMMENT '涉及的角色ID',
  `module` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '涉及的业务模块（数据范围事件时使用）',
  `resource_permission` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '涉及的权限标识符',
  `event_detail` json DEFAULT NULL COMMENT '事件详细信息（JSON，包含变更前后值等）',
  `result` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'SUCCESS' COMMENT '操作结果：SUCCESS/DENIED/ERROR',
  `result_reason` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '结果原因（如拒绝原因、错误信息）',
  `ip_address` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '操作者IP地址',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_aal_tenant_event` (`tenant_id`,`event_type`,`created_at`),
  KEY `idx_aal_actor` (`actor_user_id`,`created_at`),
  KEY `idx_aal_target` (`target_user_id`,`created_at`),
  KEY `idx_aal_created` (`created_at`),
  KEY `idx_aal_scope_retention` (`tenant_id`,`created_at`,`id`),
  KEY `idx_aal_summary` (`event_type`,`result`,`tenant_id`,`result_reason`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='授权审计日志表（Phase5）';

CREATE TABLE `demo_export_usage` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `usage_date` date NOT NULL COMMENT '用量日期',
  `product_code` varchar(64) NOT NULL COMMENT '产品编码',
  `product_name` varchar(128) NOT NULL COMMENT '产品名称',
  `plan_tier` varchar(32) NOT NULL DEFAULT 'standard' COMMENT '套餐档位',
  `region` varchar(64) DEFAULT NULL COMMENT '区域/可用区',
  `usage_qty` decimal(18,4) NOT NULL COMMENT '用量数量（支持小数）',
  `unit` varchar(32) NOT NULL COMMENT '用量单位，例如 GB、req',
  `unit_price` decimal(12,4) NOT NULL COMMENT '单价',
  `amount` decimal(14,4) NOT NULL COMMENT '小计金额',
  `currency` varchar(3) NOT NULL,
  `tax_rate` decimal(5,4) DEFAULT '0.0000' COMMENT '税率，如 0.0600=6%',
  `is_billable` tinyint(1) NOT NULL DEFAULT '1' COMMENT '是否计费',
  `status` varchar(20) NOT NULL DEFAULT 'UNBILLED' COMMENT '状态：UNBILLED/BILLED/ADJUSTED',
  `metadata` json DEFAULT NULL COMMENT '扩展信息（JSON）',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `description` text,
  `priority` varchar(20) DEFAULT 'MEDIUM',
  `tags` json DEFAULT NULL,
  `usage_time` time DEFAULT NULL,
  `quality_score` int DEFAULT NULL,
  `discount_percentage` decimal(5,2) DEFAULT '0.00',
  `category_path` varchar(200) DEFAULT NULL,
  `department_id` bigint DEFAULT NULL,
  `customer_name` varchar(128) DEFAULT NULL,
  `theme_color` varchar(7) DEFAULT '#1890ff',
  `api_key` varchar(128) DEFAULT NULL,
  `search_keyword` varchar(128) DEFAULT NULL,
  `start_date` date DEFAULT NULL,
  `end_date` date DEFAULT NULL,
  `selected_features` json DEFAULT NULL,
  `min_value` decimal(18,4) DEFAULT NULL,
  `max_value` decimal(18,4) DEFAULT NULL,
  `start_time` time DEFAULT NULL,
  `end_time` time DEFAULT NULL,
  `payment_method` varchar(32) DEFAULT NULL,
  `notes` text,
  `attachment_info` json DEFAULT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `pbac_revision` bigint NOT NULL DEFAULT '1',
  `generation_id` char(36) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `generation_lease_token` bigint DEFAULT NULL,
  `pbac_generation_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_demo_usage_product` (`product_code`),
  KEY `idx_demo_usage_status` (`status`),
  KEY `idx_demo_usage_tenant_date` (`tenant_id`,`usage_date`),
  KEY `idx_demo_usage_tenant_id` (`tenant_id`,`id`),
  KEY `idx_demo_usage_generation` (`generation_id`,`generation_lease_token`,`id`),
  CONSTRAINT `fk_demo_usage_generation` FOREIGN KEY (`generation_id`) REFERENCES `native_demo_usage_generation` (`id`),
  CONSTRAINT `ck_demo_usage_generation_binding` CHECK ((((`generation_id` is null) and (`generation_lease_token` is null) and (`pbac_generation_hash` is null)) or ((`generation_id` is not null) and (`generation_lease_token` > 0) and (`pbac_generation_hash` is not null) and regexp_like(`pbac_generation_hash`,_utf8mb4'^[a-f0-9]{64}$'))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='导出教学示例表：用量/账单型数据';

CREATE TABLE `dict_item` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) DEFAULT NULL,
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `description` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `dict_type_id` bigint NOT NULL,
  `enabled` bit(1) NOT NULL,
  `ext_attrs` json DEFAULT NULL,
  `label` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `sort_order` int NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `is_builtin` bit(1) NOT NULL,
  `updated_at` datetime(6) DEFAULT NULL,
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `value` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `created_by_user_id` bigint DEFAULT NULL,
  `baseline_item_id` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_dict_overlay_tenant_baseline` (`tenant_id`,`baseline_item_id`),
  UNIQUE KEY `uk_dict_type_value_tenant` (`dict_type_id`,((case when (`baseline_item_id` is null) then coalesce(`tenant_id`,0) else NULL end)),`value`),
  KEY `idx_dict_type_id` (`dict_type_id`),
  KEY `idx_tenant_id` (`tenant_id`),
  KEY `idx_value` (`value`),
  KEY `idx_enabled` (`enabled`),
  KEY `idx_sort_order` (`sort_order`),
  KEY `fk_dict_item_baseline` (`baseline_item_id`),
  CONSTRAINT `fk_dict_item_baseline` FOREIGN KEY (`baseline_item_id`) REFERENCES `dict_item` (`id`) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT `FKjld3d2k4ap5lmg137axsc9r8m` FOREIGN KEY (`dict_type_id`) REFERENCES `dict_type` (`id`),
  CONSTRAINT `ck_dict_baseline_owner` CHECK (((`tenant_id` is not null) or (`baseline_item_id` is null)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE `dict_type` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `category_id` bigint DEFAULT NULL,
  `created_at` datetime(6) DEFAULT NULL,
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `description` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `dict_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `dict_name` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `enabled` bit(1) NOT NULL,
  `ext_attrs` json DEFAULT NULL,
  `sort_order` int NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `is_builtin` bit(1) NOT NULL,
  `builtin_locked` bit(1) NOT NULL,
  `updated_at` datetime(6) DEFAULT NULL,
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `created_by_user_id` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_dict_type_tenant_code` ((coalesce(`tenant_id`,0)),`dict_code`),
  KEY `idx_tenant_id` (`tenant_id`),
  KEY `idx_dict_code` (`dict_code`),
  KEY `idx_category_id` (`category_id`),
  KEY `idx_enabled` (`enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE `document_number_allocation` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) NOT NULL,
  `rule_code` varchar(64) NOT NULL,
  `rule_version` int NOT NULL,
  `request_id` varchar(128) NOT NULL,
  `request_fingerprint` char(64) NOT NULL,
  `business_type` varchar(64) NOT NULL,
  `business_id` varchar(128) DEFAULT NULL,
  `document_number` varchar(128) NOT NULL,
  `sequence_value` bigint NOT NULL,
  `period_key` varchar(32) NOT NULL,
  `partition_key` varchar(128) NOT NULL DEFAULT '',
  `status` varchar(16) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `bound_at` datetime(6) DEFAULT NULL,
  `expires_at` datetime(6) DEFAULT NULL,
  `terminal_at` datetime(6) DEFAULT NULL,
  `terminal_reason` varchar(500) DEFAULT NULL,
  `active_business_key` varchar(193) GENERATED ALWAYS AS ((case when ((`status` in (_utf8mb4'RESERVED',_utf8mb4'BOUND')) and (`business_id` is not null)) then concat(`business_type`,_utf8mb4':',`business_id`) else NULL end)) STORED,
  `source_type` varchar(16) NOT NULL DEFAULT 'AUTO',
  `call_entry` varchar(32) NOT NULL DEFAULT 'LEGACY',
  `actor_id` varchar(128) DEFAULT NULL,
  `correlation_id` varchar(128) DEFAULT NULL,
  `node_id` varchar(128) NOT NULL DEFAULT 'legacy',
  `duplicate_policy` varchar(32) NOT NULL DEFAULT 'REJECT',
  `unique_document_number` varchar(128) GENERATED ALWAYS AS ((case when (`duplicate_policy` = _utf8mb4'ALLOW_WITHIN_SCOPE') then NULL else `document_number` end)) STORED,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_document_number_allocation_request` (`tenant_id`,`rule_code`,`request_id`),
  UNIQUE KEY `uk_document_number_allocation_active_business` (`tenant_id`,`active_business_key`),
  UNIQUE KEY `uk_document_number_allocation_policy_number` (`tenant_id`,`unique_document_number`),
  KEY `idx_document_number_allocation_expiry` (`tenant_id`,`status`,`expires_at`),
  KEY `idx_document_number_allocation_source` (`tenant_id`,`source_type`,`created_at`),
  KEY `idx_numbering_allocation_invocation` (`tenant_id`,`call_entry`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `document_number_allocation_history` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) NOT NULL,
  `allocation_id` bigint NOT NULL,
  `source_status` varchar(16) DEFAULT NULL,
  `target_status` varchar(16) NOT NULL,
  `request_id` varchar(128) NOT NULL,
  `request_fingerprint` char(64) NOT NULL,
  `reason` varchar(500) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_document_number_history_request` (`tenant_id`,`allocation_id`,`request_id`),
  KEY `idx_document_number_history_allocation` (`tenant_id`,`allocation_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `document_number_replacement` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) NOT NULL,
  `original_allocation_id` bigint NOT NULL,
  `replacement_allocation_id` bigint NOT NULL,
  `request_id` varchar(128) NOT NULL,
  `request_fingerprint` char(64) NOT NULL,
  `reason` varchar(500) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_document_number_replacement_original` (`tenant_id`,`original_allocation_id`),
  UNIQUE KEY `uk_document_number_replacement_new` (`tenant_id`,`replacement_allocation_id`),
  UNIQUE KEY `uk_document_number_replacement_request` (`tenant_id`,`request_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `document_number_rule` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) DEFAULT NULL,
  `rule_code` varchar(64) NOT NULL,
  `current_version_id` bigint DEFAULT NULL,
  `status` varchar(16) NOT NULL,
  `lock_version` bigint NOT NULL DEFAULT '0',
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `normalized_tenant_id` varchar(64) GENERATED ALWAYS AS (coalesce(`tenant_id`,_utf8mb4'__PLATFORM_TEMPLATE__')) STORED,
  `source_template_rule_id` bigint DEFAULT NULL,
  `source_template_version_id` bigint DEFAULT NULL,
  `source_template_digest` char(64) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_document_number_rule_scope_code` (`normalized_tenant_id`,`rule_code`),
  UNIQUE KEY `uk_numbering_template_source` (`tenant_id`,`source_template_rule_id`),
  KEY `fk_numbering_template_rule` (`source_template_rule_id`),
  KEY `fk_numbering_template_version` (`source_template_version_id`),
  CONSTRAINT `fk_numbering_template_rule` FOREIGN KEY (`source_template_rule_id`) REFERENCES `document_number_rule` (`id`),
  CONSTRAINT `fk_numbering_template_version` FOREIGN KEY (`source_template_version_id`) REFERENCES `document_number_rule_version` (`id`),
  CONSTRAINT `ck_numbering_template_source` CHECK ((((`source_template_rule_id` is null) and (`source_template_version_id` is null) and (`source_template_digest` is null)) or ((`tenant_id` is not null) and (`source_template_rule_id` is not null) and (`source_template_version_id` is not null) and (`source_template_digest` is not null))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `document_number_rule_element` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) DEFAULT NULL,
  `rule_version_id` bigint NOT NULL,
  `element_key` varchar(64) NOT NULL,
  `order_no` int NOT NULL,
  `element_type` varchar(24) NOT NULL,
  `literal_value` varchar(256) DEFAULT NULL,
  `source_ref` varchar(128) DEFAULT NULL,
  `format_pattern` varchar(64) DEFAULT NULL,
  `element_length` int DEFAULT NULL,
  `separator_before` varchar(8) DEFAULT NULL,
  `separator_after` varchar(8) DEFAULT NULL,
  `padding_direction` varchar(16) DEFAULT NULL,
  `padding_char` varchar(1) DEFAULT NULL,
  `overflow_policy` varchar(24) DEFAULT NULL,
  `default_value` varchar(128) DEFAULT NULL,
  `sequence_partition_flag` tinyint(1) NOT NULL DEFAULT '0',
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_document_number_rule_element_key` (`tenant_id`,`rule_version_id`,`element_key`),
  UNIQUE KEY `uk_document_number_rule_element_order` (`tenant_id`,`rule_version_id`,`order_no`),
  KEY `idx_document_number_rule_element_version` (`tenant_id`,`rule_version_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `document_number_rule_version` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) DEFAULT NULL,
  `rule_id` bigint NOT NULL,
  `version_no` int NOT NULL,
  `pattern` varchar(256) NOT NULL,
  `reset_cycle` varchar(16) NOT NULL,
  `timezone` varchar(64) NOT NULL,
  `initial_value` bigint NOT NULL DEFAULT '1',
  `step_value` int NOT NULL DEFAULT '1',
  `max_value` bigint DEFAULT NULL,
  `allowed_variables` varchar(1000) NOT NULL DEFAULT '',
  `status` varchar(16) NOT NULL,
  `published_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `encoding_mode` varchar(24) NOT NULL DEFAULT 'AUTO',
  `duplicate_policy` varchar(32) NOT NULL DEFAULT 'REJECT',
  `gap_policy` varchar(32) NOT NULL DEFAULT 'ALLOW_WITH_AUDIT',
  `synchronization_policy` varchar(32) NOT NULL DEFAULT 'SNAPSHOT_ON_GENERATE',
  `identifier_flag` tinyint(1) NOT NULL DEFAULT '1',
  `version_lock` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_document_number_rule_version` (`tenant_id`,`rule_id`,`version_no`),
  KEY `idx_document_number_rule_version_rule` (`tenant_id`,`rule_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `export_demo_order` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `order_no` varchar(64) NOT NULL COMMENT '订单号',
  `customer_name` varchar(100) NOT NULL COMMENT '客户名称',
  `product_name` varchar(100) NOT NULL COMMENT '产品名称',
  `quantity` int NOT NULL DEFAULT '1' COMMENT '数量',
  `amount` decimal(12,2) NOT NULL COMMENT '订单金额',
  `status` varchar(20) NOT NULL COMMENT '状态：PENDING/PAID/SHIPPED/CLOSED',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_export_demo_order_no` (`order_no`),
  KEY `idx_export_demo_order_status` (`status`),
  KEY `idx_export_demo_order_created` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='导出模块示例用订单表';

CREATE TABLE `export_demo_record` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `biz_key` varchar(64) NOT NULL COMMENT '业务键/UUID',
  `name` varchar(100) NOT NULL COMMENT '姓名/标题',
  `age` int DEFAULT NULL COMMENT '整数类型',
  `score` decimal(10,2) DEFAULT NULL COMMENT '定点数',
  `ratio` double DEFAULT NULL COMMENT '浮点数',
  `is_active` tinyint(1) NOT NULL DEFAULT '1' COMMENT '布尔',
  `created_date` date DEFAULT NULL COMMENT '日期',
  `created_time` time DEFAULT NULL COMMENT '时间',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '日期时间',
  `remark` text COMMENT '长文本',
  `tags` json DEFAULT NULL COMMENT 'JSON 标签',
  `meta` json DEFAULT NULL COMMENT 'JSON 元数据',
  `status` varchar(20) NOT NULL DEFAULT 'NEW' COMMENT '状态字符串',
  `amount_cents` bigint DEFAULT NULL COMMENT '大整数',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_export_demo_record_biz_key` (`biz_key`),
  KEY `idx_export_demo_record_status` (`status`),
  KEY `idx_export_demo_record_created` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='导出模块示例表（类型覆盖）';

CREATE TABLE `export_task` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `task_id` varchar(64) NOT NULL COMMENT '任务唯一ID（UUID）',
  `user_id` varchar(64) NOT NULL COMMENT '任务发起用户ID',
  `username` varchar(128) DEFAULT NULL COMMENT '任务发起用户名（可选）',
  `status` varchar(20) NOT NULL DEFAULT 'PENDING' COMMENT '状态：PENDING/RUNNING/SUCCESS/FAILED/CANCELED',
  `progress` int DEFAULT '0' COMMENT '导出进度 0~100（动态更新）',
  `total_rows` bigint DEFAULT NULL COMMENT '总行数（可为 NULL 表示未知或估算值）',
  `processed_rows` bigint DEFAULT '0' COMMENT '已处理行数（Slice/Iterator 用这个）',
  `sheet_count` int DEFAULT '1' COMMENT '总 Sheet 数（用于多Sheet导出）',
  `file_path` varchar(512) DEFAULT NULL COMMENT '导出文件本地路径（或 OSS 对象key）',
  `download_url` varchar(1024) DEFAULT NULL COMMENT '可选：文件下载URL（通常是 OSS 预签名URL）',
  `error_msg` text COMMENT '错误信息（失败时记录）',
  `error_code` varchar(64) DEFAULT NULL COMMENT '错误编码（可选，便于分类统计）',
  `query_params` json DEFAULT NULL COMMENT '导出查询参数（JSON 持久化，用于审计和重跑）',
  `worker_id` varchar(64) DEFAULT NULL COMMENT '执行任务的 worker 实例ID',
  `attempt` int NOT NULL DEFAULT '0' COMMENT '任务尝试次数',
  `last_heartbeat` datetime DEFAULT NULL COMMENT '最近心跳时间（检测僵尸任务）',
  `expire_at` datetime DEFAULT NULL COMMENT '文件失效时间（定时清理任务用）',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '任务创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '任务更新时间',
  `tenant_id` bigint DEFAULT NULL COMMENT '导出任务所属租户',
  `file_size_bytes` bigint DEFAULT NULL COMMENT '导出文件大小（字节）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `task_id` (`task_id`),
  KEY `idx_user` (`user_id`),
  KEY `idx_status` (`status`),
  KEY `idx_created_at` (`created_at`),
  KEY `idx_expire_at` (`expire_at`),
  KEY `idx_export_task_user` (`user_id`),
  KEY `idx_export_task_status` (`status`),
  KEY `idx_export_task_created_at` (`created_at`),
  KEY `idx_export_task_expire_at` (`expire_at`),
  KEY `idx_export_task_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='导出任务表';

CREATE TABLE `http_request_log` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增ID',
  `trace_id` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `span_id` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `request_id` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `client_request_id` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `trace_source` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT 'trace_id 来源（header/query/fallback/generated）',
  `service_name` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '服务名，如 user-service',
  `env` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '环境：dev/test/pre/prod',
  `module` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '业务模块/分组，如 order/payment',
  `user_id` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '用户ID（若未登录则空）',
  `tenant_id` bigint unsigned DEFAULT NULL COMMENT '租户ID（多租户场景）',
  `issuer` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '当前 OAuth issuer（若适用）',
  `client_ip` varchar(45) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '客户端IP（支持 IPv6）',
  `host` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '请求的 Host/域名',
  `user_agent` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT 'User-Agent（建议截断）',
  `http_version` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT 'HTTP/1.1, HTTP/2 等',
  `method` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'GET/POST/PUT/DELETE 等',
  `path_template` varchar(256) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '路径模板，如 /orders/{id}',
  `raw_path` varchar(1024) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '原始请求路径，如 /orders/123?x=1',
  `query_string` varchar(1024) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '原始 query string（脱敏/限长）',
  `request_size` bigint DEFAULT NULL COMMENT '请求体大小（字节）',
  `response_size` bigint DEFAULT NULL COMMENT '响应体大小（字节）',
  `status` int DEFAULT NULL,
  `success` tinyint(1) NOT NULL DEFAULT '1' COMMENT '是否成功：1=成功，0=失败',
  `duration_ms` int DEFAULT NULL COMMENT '耗时（毫秒）',
  `error` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '错误摘要（message），不要存堆栈',
  `request_body` mediumtext CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci COMMENT '请求体（按需开启；脱敏+限长）',
  `response_body` mediumtext CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci COMMENT '响应体（按需开启；脱敏+限长）',
  `request_at` timestamp NOT NULL COMMENT '请求发生时间',
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '日志写入时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_request_id` (`request_id`),
  KEY `idx_created_at` (`created_at`),
  KEY `idx_service_env_created` (`service_name`,`env`,`created_at`),
  KEY `idx_path_template_created` (`path_template`,`created_at`),
  KEY `idx_user_created` (`user_id`,`created_at`),
  KEY `idx_status_created` (`status`,`created_at`),
  KEY `idx_trace` (`trace_id`),
  KEY `idx_request_at` (`request_at`),
  KEY `idx_tenant_created` (`tenant_id`,`created_at`),
  KEY `idx_issuer_created` (`issuer`,`created_at`),
  KEY `idx_trace_source_created` (`trace_source`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='HTTP 请求/响应日志（面向数据分析，body 可选，注意脱敏与限长）';

CREATE TABLE `menu` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `component` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `hidden` bit(1) NOT NULL,
  `icon` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `keep_alive` bit(1) NOT NULL,
  `name` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `parent_id` bigint DEFAULT NULL,
  `path` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `permission` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `redirect` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `show_icon` bit(1) NOT NULL,
  `sort` int NOT NULL,
  `title` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID，NULL=平台模板',
  `resource_level` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'TENANT' COMMENT '模板层级：PLATFORM/TENANT',
  `required_permission_id` bigint DEFAULT NULL COMMENT '显式绑定的 permission.id',
  `type` tinyint NOT NULL DEFAULT '1' COMMENT '菜单类型：0-目录，1-菜单',
  `enabled` tinyint(1) NOT NULL DEFAULT '1' COMMENT '启用状态',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` bigint DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `updated_by` bigint DEFAULT NULL COMMENT '更新人',
  `dependency_revision` bigint NOT NULL DEFAULT '0',
  `dependency_declared` tinyint(1) NOT NULL DEFAULT '0',
  `requirements_revision` bigint NOT NULL DEFAULT '0',
  `presentation` varchar(16) COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'PAGE',
  `usage_reference_revision` bigint NOT NULL DEFAULT '0',
  `content_page_id` bigint DEFAULT NULL COMMENT '独立页面内容来源，空值沿用入口自身内容',
  PRIMARY KEY (`id`),
  KEY `idx_menu_tenant_parent_sort` (`tenant_id`,`parent_id`,`sort`),
  KEY `idx_menu_required_permission` (`required_permission_id`),
  KEY `idx_menu_type` (`type`),
  KEY `idx_menu_owner_name` (`tenant_id`,`name`),
  KEY `idx_menu_owner_path` (`tenant_id`,`path`),
  KEY `idx_menu_parent_id` (`parent_id`,`id`),
  KEY `idx_menu_content_page` (`content_page_id`,`id`),
  CONSTRAINT `fk_menu_content_page` FOREIGN KEY (`content_page_id`) REFERENCES `menu` (`id`),
  CONSTRAINT `fk_menu_required_permission` FOREIGN KEY (`required_permission_id`) REFERENCES `permission` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE `menu_api_dependency` (
  `menu_id` bigint NOT NULL,
  `api_endpoint_id` bigint NOT NULL,
  `dependency_purpose` varchar(32) NOT NULL DEFAULT 'LEGACY',
  `authorization_relation` varchar(32) NOT NULL DEFAULT 'INDEPENDENT_ACTION',
  `business_action` varchar(128) DEFAULT NULL,
  `execution_point` varchar(150) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  PRIMARY KEY (`menu_id`,`api_endpoint_id`),
  KEY `fk_menu_dependency_api` (`api_endpoint_id`),
  CONSTRAINT `fk_menu_dependency_api` FOREIGN KEY (`api_endpoint_id`) REFERENCES `api_endpoint` (`id`) ON DELETE RESTRICT,
  CONSTRAINT `fk_menu_dependency_owner` FOREIGN KEY (`menu_id`) REFERENCES `menu` (`id`) ON DELETE RESTRICT,
  CONSTRAINT `ck_menu_api_dependency_action` CHECK (((`dependency_purpose` = _utf8mb4'LEGACY') or (`business_action` is not null))),
  CONSTRAINT `ck_menu_api_dependency_purpose` CHECK ((`dependency_purpose` in (_utf8mb4'EXECUTE',_utf8mb4'AUXILIARY_READ',_utf8mb4'REFERENCE_QUERY',_utf8mb4'VALIDATION',_utf8mb4'REFRESH',_utf8mb4'LEGACY'))),
  CONSTRAINT `ck_menu_api_dependency_relation` CHECK ((`authorization_relation` in (_utf8mb4'CURRENT_ACTION',_utf8mb4'INDEPENDENT_ACTION')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `menu_function_module_binding` (
  `resource_level` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `route_path` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
  `module_code` varchar(96) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `entry_kind` varchar(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  PRIMARY KEY (`resource_level`,`route_path`),
  KEY `ix_menu_module_code` (`module_code`),
  CONSTRAINT `fk_menu_product_module` FOREIGN KEY (`module_code`) REFERENCES `product_function_module` (`module_code`),
  CONSTRAINT `ck_menu_module_entry` CHECK ((`entry_kind` in (_utf8mb4'DIRECT',_utf8mb4'REFERENCE'))),
  CONSTRAINT `ck_menu_module_scope` CHECK ((`resource_level` in (_utf8mb4'PLATFORM',_utf8mb4'TENANT')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='各作用域的产品路由与共享功能模块';

CREATE TABLE `menu_permission_requirement` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID，NULL=平台模板',
  `menu_id` bigint NOT NULL COMMENT '载体菜单ID',
  `requirement_group` int NOT NULL DEFAULT '0' COMMENT '组合组号；0=与 required_permission_id 对齐的兼容组',
  `sort_order` int NOT NULL DEFAULT '1' COMMENT '组内排序',
  `permission_id` bigint NOT NULL COMMENT '命中的 permission.id',
  `negated` tinyint(1) NOT NULL DEFAULT '0' COMMENT '是否为排除条件',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` bigint DEFAULT NULL,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `updated_by` bigint DEFAULT NULL,
  `fixed_grant_condition` mediumtext,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_menu_permission_requirement_rule` (`menu_id`,`requirement_group`,`sort_order`,`permission_id`,`negated`),
  KEY `idx_menu_permission_requirement_menu` (`menu_id`),
  KEY `idx_menu_permission_requirement_permission` (`permission_id`),
  CONSTRAINT `fk_menu_permission_requirement_menu` FOREIGN KEY (`menu_id`) REFERENCES `menu` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_menu_permission_requirement_permission` FOREIGN KEY (`permission_id`) REFERENCES `permission` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='菜单载体组合权限需求';

CREATE TABLE `menu_usage_reference` (
  `source_menu_id` bigint NOT NULL,
  `target_menu_id` bigint NOT NULL,
  `api_endpoint_id` bigint NOT NULL,
  `usage_kind` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `created_by` bigint DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`source_menu_id`,`target_menu_id`,`api_endpoint_id`,`usage_kind`),
  KEY `idx_menu_usage_target` (`target_menu_id`,`source_menu_id`),
  KEY `idx_menu_usage_api` (`api_endpoint_id`,`source_menu_id`),
  CONSTRAINT `fk_menu_usage_api` FOREIGN KEY (`api_endpoint_id`) REFERENCES `api_endpoint` (`id`),
  CONSTRAINT `fk_menu_usage_source` FOREIGN KEY (`source_menu_id`) REFERENCES `menu` (`id`),
  CONSTRAINT `fk_menu_usage_target` FOREIGN KEY (`target_menu_id`) REFERENCES `menu` (`id`),
  CONSTRAINT `ck_menu_usage_distinct` CHECK ((`source_menu_id` <> `target_menu_id`)),
  CONSTRAINT `ck_menu_usage_kind` CHECK ((`usage_kind` = _utf8mb4'REFERENCE_PICKER'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE `native_demo_cleanup_recovery_receipt` (
  `command_id` char(36) NOT NULL,
  `generation_id` char(36) NOT NULL,
  `operator_identity` varchar(255) NOT NULL,
  `ticket` varchar(255) NOT NULL,
  `target_sha256` char(64) NOT NULL,
  `runtime_sha256` char(64) NOT NULL,
  `plan_sha256` char(64) NOT NULL,
  `result_document` json NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`command_id`),
  KEY `idx_demo_cleanup_recovery_generation` (`generation_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `native_demo_generation_retry_receipt` (
  `command_id` char(36) NOT NULL,
  `generation_id` char(36) NOT NULL,
  `actor_id` bigint NOT NULL,
  `scope_type` varchar(16) NOT NULL,
  `scope_id` bigint DEFAULT NULL,
  `generation_revision` bigint NOT NULL,
  `before_dispatch_revision` bigint NOT NULL,
  `after_dispatch_revision` bigint NOT NULL,
  `delegation_id` char(36) NOT NULL,
  `input_hash` char(64) NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`command_id`),
  KEY `idx_demo_retry_generation` (`generation_id`),
  CONSTRAINT `chk_demo_retry_revision` CHECK (((`generation_revision` > 0) and (`before_dispatch_revision` >= 0) and (`after_dispatch_revision` = (`before_dispatch_revision` + 1)))),
  CONSTRAINT `chk_demo_retry_scope` CHECK ((((`scope_type` = _utf8mb4'PLATFORM') and (`scope_id` is null)) or ((`scope_type` = _utf8mb4'TENANT') and (`scope_id` > 0))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `native_demo_usage_command_receipt` (
  `scope_key` varchar(64) NOT NULL,
  `actor_id` bigint NOT NULL,
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `verb` varchar(24) NOT NULL,
  `input_hash` char(64) NOT NULL,
  `source_hash` char(64) NOT NULL,
  `result_revision` varchar(24) NOT NULL,
  `affected_ids` json NOT NULL,
  `result_document` json NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`scope_key`,`actor_id`,`command_id`),
  CONSTRAINT `ck_native_demo_receipt_actor` CHECK ((`actor_id` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `native_demo_usage_generation` (
  `id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `subject_id` bigint NOT NULL,
  `scope_type` varchar(16) NOT NULL,
  `scope_id` bigint DEFAULT NULL,
  `scope_key` varchar(64) NOT NULL,
  `input_document` json NOT NULL,
  `input_hash` char(64) NOT NULL,
  `definition_hash` char(64) NOT NULL,
  `expected_rows` bigint NOT NULL,
  `first_row_id` bigint NOT NULL,
  `last_row_id` bigint NOT NULL,
  `staged_rows` bigint NOT NULL DEFAULT '0',
  `status` varchar(16) NOT NULL,
  `revision` bigint NOT NULL DEFAULT '1',
  `delegation_id` char(36) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `authority_until` datetime(6) DEFAULT NULL,
  `lease_owner` char(36) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `lease_token` bigint NOT NULL DEFAULT '0',
  `lease_until` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `dispatch_state` varchar(16) NOT NULL DEFAULT 'READY',
  `dispatch_revision` bigint NOT NULL DEFAULT '0',
  `dispatch_attempts` bigint NOT NULL DEFAULT '0',
  `dispatch_reason` varchar(64) DEFAULT NULL,
  `dispatch_next_at` datetime(6) DEFAULT NULL,
  `dispatch_last_failure_at` datetime(6) DEFAULT NULL,
  `reservation_expires_at` datetime(6) DEFAULT NULL,
  `reservation_source_hash` char(64) DEFAULT NULL,
  `reservation_release_epoch` bigint DEFAULT NULL,
  `cleanup_state` varchar(16) NOT NULL DEFAULT 'READY',
  `cleanup_revision` bigint NOT NULL DEFAULT '0',
  `cleanup_attempts` bigint NOT NULL DEFAULT '0',
  `cleanup_reason` varchar(64) DEFAULT NULL,
  `cleanup_next_at` datetime(6) DEFAULT NULL,
  `cleanup_last_failure_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `command_id` (`command_id`),
  KEY `idx_native_demo_generation_dispatch` (`status`,`authority_until`,`id`),
  KEY `idx_native_demo_generation_scope` (`scope_type`,`scope_id`,`subject_id`,`status`,`id`),
  KEY `fk_native_demo_generation_delegation` (`delegation_id`),
  KEY `idx_demo_dispatch_due` (`dispatch_state`,`dispatch_next_at`,`status`),
  KEY `idx_native_demo_reservation_expiry` (`status`,`reservation_expires_at`,`id`),
  KEY `idx_demo_cleanup_due` (`cleanup_state`,`cleanup_next_at`,`status`),
  CONSTRAINT `fk_native_demo_generation_delegation` FOREIGN KEY (`delegation_id`) REFERENCES `pbac_delegation` (`id`),
  CONSTRAINT `chk_demo_cleanup_revision` CHECK (((`cleanup_revision` >= 0) and (`cleanup_attempts` >= 0))),
  CONSTRAINT `chk_demo_cleanup_state` CHECK ((`cleanup_state` in (_utf8mb4'READY',_utf8mb4'RETRY',_utf8mb4'BLOCKED'))),
  CONSTRAINT `chk_demo_dispatch_revision` CHECK (((`dispatch_revision` >= 0) and (`dispatch_attempts` >= 0))),
  CONSTRAINT `chk_demo_dispatch_state` CHECK ((`dispatch_state` in (_utf8mb4'READY',_utf8mb4'RETRY',_utf8mb4'BLOCKED'))),
  CONSTRAINT `ck_native_demo_generation_progress` CHECK (((`subject_id` > 0) and (`expected_rows` between 1 and 10000) and (`staged_rows` between 0 and `expected_rows`) and (`first_row_id` > 0) and (`last_row_id` >= `first_row_id`) and (((`last_row_id` - `first_row_id`) + 1) = `expected_rows`) and (`revision` > 0) and (`lease_token` >= 0))),
  CONSTRAINT `ck_native_demo_generation_scope` CHECK ((((`scope_type` = _utf8mb4'PLATFORM') and (`scope_id` is null) and (`scope_key` = _utf8mb4'PLATFORM')) or ((`scope_type` = _utf8mb4'TENANT') and (`scope_id` > 0) and (`scope_key` = concat(_utf8mb4'TENANT:',`scope_id`))))),
  CONSTRAINT `ck_native_demo_generation_state` CHECK ((`status` in (_utf8mb4'PREPARING',_utf8mb4'PENDING',_utf8mb4'RUNNING',_utf8mb4'PUBLISHED',_utf8mb4'FAILED',_utf8mb4'EXPIRED',_utf8mb4'CANCELLED'))),
  CONSTRAINT `ck_native_demo_reservation` CHECK ((((`reservation_expires_at` is null) and (`reservation_source_hash` is null) and (`reservation_release_epoch` is null)) or ((`reservation_expires_at` is not null) and (`reservation_expires_at` > `created_at`) and (`reservation_source_hash` is not null) and (char_length(`reservation_source_hash`) = 64) and (`reservation_release_epoch` is not null) and (`reservation_release_epoch` > 0))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `native_demo_usage_id_sequence` (
  `singleton` tinyint NOT NULL,
  `next_id` bigint NOT NULL,
  PRIMARY KEY (`singleton`),
  CONSTRAINT `ck_native_demo_sequence` CHECK (((`singleton` = 1) and (`next_id` > 0)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `native_demo_usage_prepared_budget` (
  `id` tinyint NOT NULL,
  PRIMARY KEY (`id`),
  CONSTRAINT `ck_native_demo_preview_budget` CHECK ((`id` = 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `native_demo_usage_prepared_command` (
  `id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `subject_id` bigint NOT NULL,
  `scope_type` varchar(16) NOT NULL,
  `scope_id` bigint DEFAULT NULL,
  `scope_key` varchar(64) NOT NULL,
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `verb` varchar(16) NOT NULL,
  `input_document` json NOT NULL,
  `input_hash` char(64) NOT NULL,
  `source_hash` char(64) NOT NULL,
  `release_epoch` bigint NOT NULL,
  `expires_at` datetime(6) NOT NULL,
  `retain_until` datetime(6) NOT NULL,
  `status` varchar(16) NOT NULL DEFAULT 'READY',
  `result_document` json DEFAULT NULL,
  `revision` bigint NOT NULL DEFAULT '1',
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_native_demo_prepared_command` (`scope_key`,`subject_id`,`command_id`),
  KEY `idx_native_demo_prepared_expiry` (`status`,`expires_at`,`id`),
  CONSTRAINT `ck_native_demo_prepared_scope` CHECK (((`subject_id` > 0) and (((`scope_type` = _utf8mb4'PLATFORM') and (`scope_id` is null) and (`scope_key` = _utf8mb4'PLATFORM')) or ((`scope_type` = _utf8mb4'TENANT') and (`scope_id` > 0) and (`scope_key` = concat(_utf8mb4'TENANT:',`scope_id`)))))),
  CONSTRAINT `ck_native_demo_prepared_state` CHECK (((`status` in (_utf8mb4'READY',_utf8mb4'CONSUMED')) and (`verb` in (_utf8mb4'create',_utf8mb4'update',_utf8mb4'delete',_utf8mb4'clear',_utf8mb4'generate')) and (`release_epoch` > 0) and (`revision` > 0) and (`expires_at` > `created_at`) and (`retain_until` >= `expires_at`)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `navigation_cleanup_receipt` (
  `menu_id` bigint NOT NULL,
  `original_document` json NOT NULL,
  `reason` varchar(128) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`menu_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `numbering_business_relation` (
  `id` varchar(36) NOT NULL,
  `tenant_id` varchar(64) NOT NULL,
  `relation_type` varchar(24) NOT NULL,
  `source_type` varchar(64) NOT NULL,
  `source_id` varchar(128) NOT NULL,
  `target_type` varchar(64) NOT NULL,
  `target_id` varchar(128) NOT NULL,
  `metadata_json` json NOT NULL,
  `request_id` varchar(128) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `created_by_user_id` bigint DEFAULT NULL,
  `request_fingerprint` char(64) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_numbering_relation_request` (`tenant_id`,`request_id`),
  UNIQUE KEY `uk_numbering_relation_edge` (`tenant_id`,`relation_type`,`source_type`,`source_id`,`target_type`,`target_id`),
  KEY `idx_numbering_relation_target` (`tenant_id`,`target_type`,`target_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `numbering_external_identifier` (
  `id` varchar(36) NOT NULL,
  `tenant_id` varchar(64) NOT NULL,
  `aggregate_type` varchar(64) NOT NULL,
  `aggregate_id` varchar(128) NOT NULL,
  `external_system` varchar(64) NOT NULL,
  `external_type` varchar(64) NOT NULL,
  `external_number` varchar(256) NOT NULL,
  `metadata_json` json NOT NULL,
  `request_id` varchar(128) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `created_by_user_id` bigint DEFAULT NULL,
  `request_fingerprint` char(64) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_numbering_external_request` (`tenant_id`,`request_id`),
  UNIQUE KEY `uk_numbering_external_value` (`tenant_id`,`external_system`,`external_type`,`external_number`),
  KEY `idx_numbering_external_aggregate` (`tenant_id`,`aggregate_type`,`aggregate_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `numbering_monthly_usage` (
  `tenant_id` varchar(64) NOT NULL,
  `usage_month` char(7) NOT NULL,
  `allocation_count` bigint NOT NULL DEFAULT '0',
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`tenant_id`,`usage_month`),
  KEY `idx_numbering_monthly_usage_month` (`usage_month`,`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `numbering_outbox_event` (
  `id` varchar(36) NOT NULL,
  `tenant_id` varchar(64) NOT NULL,
  `event_type` varchar(64) NOT NULL,
  `aggregate_type` varchar(64) NOT NULL,
  `aggregate_id` varchar(128) NOT NULL,
  `payload_json` json NOT NULL,
  `request_id` varchar(128) NOT NULL,
  `status` varchar(16) NOT NULL,
  `attempts` int NOT NULL DEFAULT '0',
  `occurred_at` datetime(6) NOT NULL,
  `available_at` datetime(6) NOT NULL,
  `lease_owner` varchar(128) DEFAULT NULL,
  `lease_until` datetime(6) DEFAULT NULL,
  `published_at` datetime(6) DEFAULT NULL,
  `last_error` varchar(500) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_numbering_outbox_request` (`tenant_id`,`event_type`,`request_id`),
  KEY `idx_numbering_outbox_delivery` (`status`,`available_at`,`lease_until`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `numbering_plan_quota` (
  `plan_code` varchar(64) NOT NULL,
  `rule_limit` int NOT NULL,
  `monthly_allocation_limit` bigint NOT NULL,
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`plan_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `numbering_publication_authorization` (
  `schedule_id` bigint NOT NULL,
  `delegation_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `input_hash` char(64) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`schedule_id`),
  UNIQUE KEY `delegation_id` (`delegation_id`),
  CONSTRAINT `fk_numbering_publication_delegation` FOREIGN KEY (`delegation_id`) REFERENCES `pbac_delegation` (`id`),
  CONSTRAINT `fk_numbering_publication_schedule` FOREIGN KEY (`schedule_id`) REFERENCES `numbering_rule_publication_schedule` (`id`),
  CONSTRAINT `ck_numbering_publication_hash` CHECK (regexp_like(`input_hash`,_utf8mb4'^[a-f0-9]{64}$'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `numbering_regulatory_audit` (
  `tenant_id` varchar(64) NOT NULL,
  `audit_sequence` bigint NOT NULL,
  `event_type` varchar(64) NOT NULL,
  `subject_type` varchar(32) NOT NULL,
  `subject_id` varchar(128) NOT NULL,
  `request_id` varchar(128) NOT NULL,
  `actor_id` varchar(128) NOT NULL,
  `occurred_at` datetime(6) NOT NULL,
  `previous_hash` char(64) NOT NULL,
  `record_hash` char(64) NOT NULL,
  `archive_status` varchar(16) NOT NULL,
  `archive_batch_id` varchar(64) DEFAULT NULL,
  `archived_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`tenant_id`,`audit_sequence`),
  UNIQUE KEY `uk_numbering_regulatory_audit_hash` (`tenant_id`,`record_hash`),
  KEY `idx_numbering_regulatory_audit_subject` (`tenant_id`,`subject_type`,`subject_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `numbering_regulatory_audit_head` (
  `tenant_id` varchar(64) NOT NULL,
  `last_sequence` bigint NOT NULL,
  `last_hash` char(64) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `numbering_regulatory_governance` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) NOT NULL,
  `ledger_entry_id` bigint NOT NULL,
  `action_type` varchar(16) NOT NULL,
  `status` varchar(16) NOT NULL,
  `reason` varchar(500) NOT NULL,
  `request_id` varchar(128) NOT NULL,
  `requested_by` varchar(128) NOT NULL,
  `requested_at` datetime(6) NOT NULL,
  `approved_by` varchar(128) DEFAULT NULL,
  `decided_at` datetime(6) DEFAULT NULL,
  `result_ledger_entry_id` bigint DEFAULT NULL,
  `decision_request_id` varchar(128) DEFAULT NULL,
  `decision_reason` varchar(500) DEFAULT NULL,
  `requested_by_user_id` bigint DEFAULT NULL,
  `approved_by_user_id` bigint DEFAULT NULL,
  `request_fingerprint` char(64) DEFAULT NULL,
  `decision_fingerprint` char(64) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_numbering_regulatory_governance_request` (`tenant_id`,`request_id`),
  UNIQUE KEY `uk_numbering_regulatory_decision_request` (`tenant_id`,`decision_request_id`),
  KEY `idx_numbering_regulatory_governance_pending` (`tenant_id`,`status`,`requested_at`),
  KEY `idx_numbering_regulatory_governance_entry` (`tenant_id`,`ledger_entry_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `numbering_regulatory_ledger` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) NOT NULL,
  `allocation_id` bigint NOT NULL,
  `number_value` varchar(256) NOT NULL,
  `rule_code` varchar(64) NOT NULL,
  `ledger_book` varchar(64) NOT NULL,
  `fiscal_period` varchar(16) NOT NULL,
  `business_type` varchar(64) NOT NULL,
  `business_id` varchar(128) NOT NULL,
  `status` varchar(16) NOT NULL,
  `reversal_of_id` bigint DEFAULT NULL,
  `request_id` varchar(128) NOT NULL,
  `posted_by` varchar(128) NOT NULL,
  `posted_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `posted_by_user_id` bigint DEFAULT NULL,
  `request_fingerprint` char(64) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_numbering_regulatory_allocation` (`tenant_id`,`allocation_id`),
  UNIQUE KEY `uk_numbering_regulatory_request` (`tenant_id`,`request_id`),
  KEY `idx_numbering_regulatory_period` (`tenant_id`,`ledger_book`,`fiscal_period`,`id`),
  KEY `idx_numbering_regulatory_reversal` (`tenant_id`,`reversal_of_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `numbering_reservation_expiry_lease` (
  `tenant_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `lease_version` bigint NOT NULL DEFAULT '0',
  `lease_until` datetime(6) DEFAULT NULL,
  `next_scan_at` datetime(6) NOT NULL,
  `attempts` bigint NOT NULL DEFAULT '0',
  `last_error` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`tenant_id`),
  KEY `idx_numbering_expiry_lease_due` (`next_scan_at`,`lease_until`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE `numbering_rule_administration_audit` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `rule_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `version_no` int DEFAULT NULL,
  `action` varchar(40) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `reason` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `before_snapshot` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci,
  `after_snapshot` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci,
  `call_entry` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `actor_id` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `correlation_id` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `node_id` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_numbering_rule_audit_query` (`tenant_id`,`rule_code`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE `numbering_rule_publication_schedule` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) NOT NULL,
  `rule_code` varchar(64) NOT NULL,
  `version_no` int NOT NULL,
  `expected_lock_version` bigint NOT NULL,
  `publish_at` datetime(6) NOT NULL,
  `status` varchar(16) NOT NULL,
  `attempts` int NOT NULL DEFAULT '0',
  `lease_until` datetime(6) DEFAULT NULL,
  `last_error` varchar(500) DEFAULT NULL,
  `completed_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `requested_by_user_id` bigint DEFAULT NULL,
  `lease_token` char(32) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_numbering_publication_version` (`tenant_id`,`rule_code`,`version_no`),
  KEY `idx_numbering_publication_due` (`status`,`publish_at`,`lease_until`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `numbering_tenant_subscription` (
  `tenant_id` varchar(64) NOT NULL,
  `plan_code` varchar(64) NOT NULL,
  `rule_limit_override` int DEFAULT NULL,
  `monthly_allocation_limit_override` bigint DEFAULT NULL,
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`tenant_id`),
  KEY `idx_numbering_subscription_plan` (`plan_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `oauth2_authorization` (
  `id` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '主键，唯一标识一条授权记录',
  `registered_client_id` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '关联的客户端 ID，对应 oauth2_registered_client 表的 id',
  `principal_name` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '授权用户的用户名（主体名）',
  `authorization_grant_type` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '授权类型，例如 authorization_code、password、client_credentials、refresh_token',
  `authorized_scopes` varchar(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '授权范围（scope），以空格或逗号分隔',
  `attributes` blob COMMENT '附加属性（序列化 Map），包含上下文元信息等',
  `state` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT 'OAuth2 授权码流程中的 state 参数',
  `authorization_code_value` blob COMMENT '授权码（authorization_code）的值（已加密或序列化）',
  `authorization_code_issued_at` timestamp NULL DEFAULT NULL COMMENT '授权码签发时间',
  `authorization_code_expires_at` timestamp NULL DEFAULT NULL COMMENT '授权码过期时间',
  `authorization_code_metadata` blob COMMENT '授权码元数据',
  `access_token_value` blob COMMENT '访问令牌（access_token）的值',
  `access_token_issued_at` timestamp NULL DEFAULT NULL COMMENT '访问令牌签发时间',
  `access_token_expires_at` timestamp NULL DEFAULT NULL COMMENT '访问令牌过期时间',
  `access_token_metadata` blob COMMENT '访问令牌元数据（如 IP、User-Agent）',
  `access_token_type` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '访问令牌类型，通常为 Bearer',
  `access_token_scopes` varchar(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '访问令牌的作用域',
  `oidc_id_token_value` blob COMMENT 'OpenID Connect 的 ID Token 值',
  `oidc_id_token_issued_at` timestamp NULL DEFAULT NULL COMMENT 'ID Token 的签发时间',
  `oidc_id_token_expires_at` timestamp NULL DEFAULT NULL COMMENT 'ID Token 的过期时间',
  `oidc_id_token_metadata` blob COMMENT 'ID Token 元数据',
  `refresh_token_value` blob COMMENT '刷新令牌（refresh_token）的值',
  `refresh_token_issued_at` timestamp NULL DEFAULT NULL COMMENT '刷新令牌签发时间',
  `refresh_token_expires_at` timestamp NULL DEFAULT NULL COMMENT '刷新令牌过期时间',
  `refresh_token_metadata` blob COMMENT '刷新令牌元数据',
  `user_code_value` blob COMMENT '用户码（用于设备码授权流程）',
  `user_code_issued_at` timestamp NULL DEFAULT NULL COMMENT '用户码签发时间',
  `user_code_expires_at` timestamp NULL DEFAULT NULL COMMENT '用户码过期时间',
  `user_code_metadata` blob COMMENT '用户码元数据',
  `device_code_value` blob COMMENT '设备码（device_code）的值',
  `device_code_issued_at` timestamp NULL DEFAULT NULL COMMENT '设备码签发时间',
  `device_code_expires_at` timestamp NULL DEFAULT NULL COMMENT '设备码过期时间',
  `device_code_metadata` blob COMMENT '设备码元数据',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='OAuth2 授权信息表，存储所有类型的令牌和元信息';

CREATE TABLE `oauth2_authorization_consent` (
  `registered_client_id` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '客户端 ID，对应 oauth2_registered_client 表的主键 ID',
  `principal_name` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '用户主体名称（用户名）',
  `authorities` varchar(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '用户授予客户端的权限列表（通常为 scope），逗号分隔',
  PRIMARY KEY (`registered_client_id`,`principal_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='OAuth2 授权同意记录表，记录用户对客户端的 scope 授权情况';

CREATE TABLE `oauth2_registered_client` (
  `id` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '主键 ID，唯一标识客户端（UUID）',
  `client_id` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '客户端 ID，客户端登录时使用',
  `client_id_issued_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '客户端 ID 签发时间',
  `client_secret` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '客户端密钥（可为 null，视认证方式而定）',
  `client_secret_expires_at` timestamp NULL DEFAULT NULL COMMENT '客户端密钥过期时间（可为空）',
  `client_name` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '客户端名称，用于展示给用户识别',
  `client_authentication_methods` varchar(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '客户端认证方式，逗号分隔（如 client_secret_basic）',
  `authorization_grant_types` varchar(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '支持的授权模式，如 authorization_code,password,refresh_token',
  `redirect_uris` varchar(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '授权成功后的回调地址（多个用逗号分隔）',
  `post_logout_redirect_uris` varchar(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '退出登录后的回调地址（多个用逗号分隔）',
  `scopes` varchar(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '支持的授权范围 scope（多个用逗号分隔）',
  `client_settings` varchar(2000) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '客户端配置项（JSON 字符串），如 require-authorization-consent 等',
  `token_settings` varchar(2000) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '令牌配置项（JSON 字符串），如 accessToken TTL、refreshToken 是否可复用等',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='OAuth2 客户端注册信息表，存储所有已注册客户端的认证和授权配置信息';

CREATE TABLE `oidc_subject_binding` (
  `issuer_key` varbinary(2048) NOT NULL,
  `user_id` bigint NOT NULL,
  `subject_key` varbinary(255) NOT NULL,
  `source_kind` varchar(32) NOT NULL,
  `evidence_ref` varchar(255) NOT NULL,
  PRIMARY KEY (`issuer_key`,`user_id`),
  UNIQUE KEY `uk_oidc_public_subject` (`issuer_key`,`subject_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `oidc_subject_cutover` (
  `id` int NOT NULL,
  `existing_user_through` bigint NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `oidc_subject_new_issuer` (
  `issuer_key` varbinary(2048) NOT NULL,
  `evidence_ref` varchar(255) NOT NULL,
  PRIMARY KEY (`issuer_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `operation_configuration_head` (
  `id` bigint NOT NULL,
  `revision` bigint NOT NULL,
  `digest` char(64) COLLATE utf8mb4_bin NOT NULL,
  `enabled` tinyint(1) NOT NULL,
  PRIMARY KEY (`id`),
  CONSTRAINT `operation_configuration_head_chk_1` CHECK ((`id` = 1)),
  CONSTRAINT `operation_configuration_head_chk_2` CHECK ((`revision` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE `operation_configuration_migration_receipt` (
  `migration_id` varchar(100) COLLATE utf8mb4_bin NOT NULL,
  `document` longtext COLLATE utf8mb4_bin NOT NULL,
  `document_sha256` char(64) COLLATE utf8mb4_bin NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`migration_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE `operation_configuration_publication_receipt` (
  `epoch` bigint NOT NULL,
  `document` longtext COLLATE utf8mb4_bin NOT NULL,
  `document_sha256` char(64) COLLATE utf8mb4_bin NOT NULL,
  `proposer_id` varchar(128) COLLATE utf8mb4_bin NOT NULL,
  `approver_id` varchar(128) COLLATE utf8mb4_bin NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`epoch`),
  CONSTRAINT `fk_operation_configuration_publication` FOREIGN KEY (`epoch`) REFERENCES `pbac_policy_release` (`epoch`) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE `operation_definition` (
  `action` varchar(128) COLLATE utf8mb4_bin NOT NULL,
  `resource_type` varchar(128) COLLATE utf8mb4_bin NOT NULL,
  `attribute_document` json NOT NULL,
  `tenant_template_allowed` tinyint(1) NOT NULL,
  `revision` bigint NOT NULL,
  `field_capabilities_document` json DEFAULT NULL,
  PRIMARY KEY (`action`),
  CONSTRAINT `operation_definition_chk_1` CHECK ((`revision` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE `operation_execution_binding` (
  `execution_point` varchar(150) COLLATE utf8mb4_bin NOT NULL,
  `action` varchar(128) COLLATE utf8mb4_bin NOT NULL,
  `revision` bigint NOT NULL,
  PRIMARY KEY (`execution_point`),
  KEY `ix_operation_execution_binding_action` (`action`),
  CONSTRAINT `fk_operation_binding_definition` FOREIGN KEY (`action`) REFERENCES `operation_definition` (`action`) ON DELETE RESTRICT,
  CONSTRAINT `operation_execution_binding_chk_1` CHECK ((`revision` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE `operation_verification_challenge` (
  `nonce` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `subject_id` bigint NOT NULL,
  `expires_at` datetime(6) NOT NULL,
  `consumed` tinyint(1) NOT NULL DEFAULT '0',
  PRIMARY KEY (`nonce`),
  KEY `ix_operation_verification_challenge_subject` (`subject_id`,`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE `operation_verification_policy` (
  `scope_owner_id` bigint NOT NULL,
  `action` varchar(150) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `revision` bigint NOT NULL DEFAULT '0',
  `verification_required` tinyint(1) NOT NULL DEFAULT '0',
  `accepted_methods` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT '',
  `max_age_seconds` int NOT NULL DEFAULT '0',
  `updated_by` bigint NOT NULL,
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`scope_owner_id`,`action`),
  CONSTRAINT `ck_operation_verification` CHECK ((((`verification_required` = false) and (`accepted_methods` = _utf8mb4'') and (`max_age_seconds` = 0)) or ((`verification_required` = true) and (`accepted_methods` in (_utf8mb4'PASSWORD',_utf8mb4'TOTP',_utf8mb4'PASSWORD,TOTP')) and (`max_age_seconds` between 30 and 1800))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE `organization_affiliation` (
  `tenant_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `unit_id` bigint NOT NULL,
  `revision` bigint NOT NULL,
  `administrative_primary` tinyint(1) NOT NULL,
  `status` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `joined_at` datetime(6) NOT NULL,
  `left_at` datetime(6) DEFAULT NULL,
  `active_primary_user` bigint GENERATED ALWAYS AS ((case when ((`administrative_primary` = 1) and (`status` = _ascii'ACTIVE')) then `user_id` else NULL end)) STORED,
  PRIMARY KEY (`tenant_id`,`user_id`,`unit_id`),
  UNIQUE KEY `uk_affiliation_primary` (`tenant_id`,`active_primary_user`),
  KEY `ix_affiliation_unit` (`tenant_id`,`unit_id`,`user_id`),
  KEY `fk_affiliation_account` (`user_id`),
  KEY `fk_affiliation_unit` (`unit_id`),
  CONSTRAINT `fk_affiliation_account` FOREIGN KEY (`user_id`) REFERENCES `user` (`id`),
  CONSTRAINT `fk_affiliation_tenant` FOREIGN KEY (`tenant_id`) REFERENCES `tenant` (`id`),
  CONSTRAINT `fk_affiliation_unit` FOREIGN KEY (`unit_id`) REFERENCES `organization_unit` (`id`),
  CONSTRAINT `chk_affiliation_revision` CHECK ((`revision` > 0)),
  CONSTRAINT `chk_affiliation_state` CHECK (((`status` in (_utf8mb4'ACTIVE',_utf8mb4'INACTIVE')) and ((`status` = _utf8mb4'ACTIVE') or (`administrative_primary` = 0))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `organization_affiliation_conversion_receipt` (
  `source_row_id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `unit_id` bigint NOT NULL,
  `source_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `conversion_command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `converted_at` datetime(6) NOT NULL,
  PRIMARY KEY (`source_row_id`),
  UNIQUE KEY `uk_affiliation_source_target` (`tenant_id`,`user_id`,`unit_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `organization_affiliation_receipt` (
  `tenant_id` bigint NOT NULL,
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `actor_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `unit_id` bigint NOT NULL,
  `payload` varchar(96) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `result_revision` bigint NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`tenant_id`,`command_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `organization_definition_receipt` (
  `tenant_id` bigint NOT NULL,
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `actor_id` bigint NOT NULL,
  `action_code` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `target_id` varchar(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `payload_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `result_id` varchar(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `result_revision` varchar(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`tenant_id`,`command_id`),
  CONSTRAINT `fk_organization_definition_receipt_tenant` FOREIGN KEY (`tenant_id`) REFERENCES `tenant` (`id`),
  CONSTRAINT `chk_organization_definition_receipt_action` CHECK ((`action_code` in (_utf8mb4'create',_utf8mb4'update',_utf8mb4'delete')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `organization_unit` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `tenant_id` bigint NOT NULL COMMENT '租户ID，组织树严格租户隔离',
  `parent_id` bigint DEFAULT NULL COMMENT '上级节点ID，根节点为 NULL',
  `unit_type` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '节点类型：ORG 组织 / DEPT 部门',
  `code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '编码，租户内唯一',
  `name` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '显示名称',
  `sort_order` int NOT NULL DEFAULT '0' COMMENT '同级排序序号',
  `status` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/DISABLED',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `revision` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_org_unit_tenant_code` (`tenant_id`,`code`),
  KEY `idx_org_unit_parent` (`tenant_id`,`parent_id`),
  KEY `idx_org_unit_type` (`tenant_id`,`unit_type`),
  CONSTRAINT `chk_org_unit_type` CHECK ((`unit_type` in (_utf8mb4'ORG',_utf8mb4'DEPT'))),
  CONSTRAINT `chk_organization_definition_revision` CHECK ((`revision` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='组织/部门树表（Phase3）';

CREATE TABLE `pbac_authorization_source_revision` (
  `source_kind` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `source_id` bigint NOT NULL,
  `generation` bigint NOT NULL,
  PRIMARY KEY (`source_kind`,`source_id`),
  CONSTRAINT `pbac_authorization_source_revision_chk_1` CHECK ((`generation` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_avatar_command_receipt` (
  `command_id` char(36) NOT NULL,
  `subject_id` bigint NOT NULL,
  `scope_type` varchar(16) NOT NULL,
  `scope_key` varchar(40) NOT NULL,
  `action` varchar(128) NOT NULL,
  `user_id` bigint NOT NULL,
  `payload_sha256` char(64) NOT NULL,
  `result_revision` bigint NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`command_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_avatar_legacy_retirement` (
  `user_id` bigint NOT NULL,
  `original_sha256` char(64) NOT NULL,
  `original_size_bytes` bigint NOT NULL,
  `disposition` varchar(64) NOT NULL,
  `recorded_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_avatar_prepared_budget` (
  `singleton` tinyint NOT NULL,
  PRIMARY KEY (`singleton`),
  CONSTRAINT `ck_avatar_preview_singleton` CHECK ((`singleton` = 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_avatar_prepared_command` (
  `preview_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `subject_id` bigint NOT NULL,
  `scope_type` varchar(16) NOT NULL,
  `scope_id` bigint DEFAULT NULL,
  `action` varchar(128) NOT NULL,
  `input_sha256` char(64) NOT NULL,
  `avatar_revision` bigint NOT NULL,
  `profile_revision` bigint NOT NULL,
  `source_sha256` char(64) NOT NULL,
  `release_epoch` bigint NOT NULL,
  `expires_at` datetime(6) NOT NULL,
  `retain_until` datetime(6) NOT NULL,
  `status` varchar(16) NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`preview_id`),
  UNIQUE KEY `command_id` (`command_id`),
  KEY `idx_avatar_prepared_actor` (`subject_id`,`status`,`expires_at`),
  CONSTRAINT `ck_avatar_prepared_scope` CHECK (((`subject_id` > 0) and (((`scope_type` = _utf8mb4'PLATFORM') and (`scope_id` is null)) or ((`scope_type` = _utf8mb4'TENANT') and (`scope_id` > 0))))),
  CONSTRAINT `ck_avatar_prepared_state` CHECK (((`status` in (_utf8mb4'PREPARED',_utf8mb4'COMMITTED')) and (`avatar_revision` >= 0) and (`profile_revision` > 0) and (`release_epoch` > 0) and (`expires_at` > `created_at`) and (`retain_until` >= `expires_at`)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_conversion_batch_receipt` (
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `operator_subject_id` bigint DEFAULT NULL,
  `operator_identity` varchar(128) DEFAULT NULL,
  `environment_name` varchar(80) NOT NULL,
  `database_name` varchar(64) NOT NULL,
  `source_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `pre_fence_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `catalog_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `plan_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `runtime_validation_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `write_freeze_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `post_source_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `post_fence_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `post_navigation_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `audit_document` json NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`command_id`),
  CONSTRAINT `pbac_conversion_batch_receipt_chk_1` CHECK ((((`operator_subject_id` is not null) and (`operator_subject_id` > 0) and (`operator_identity` is null)) or ((`operator_subject_id` is null) and (`operator_identity` is not null) and (char_length(`operator_identity`) > 0))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_conversion_carrier_receipt` (
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `carrier_namespace` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `carrier_id` bigint NOT NULL,
  `scope_owner_id` bigint NOT NULL,
  `disposition` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `original_source_document` json NOT NULL,
  PRIMARY KEY (`command_id`,`carrier_namespace`,`carrier_id`),
  CONSTRAINT `pbac_conversion_carrier_receipt_ibfk_1` FOREIGN KEY (`command_id`) REFERENCES `pbac_conversion_batch_receipt` (`command_id`),
  CONSTRAINT `ck_pbac_carrier_disposition` CHECK ((`disposition` in (_utf8mb4'CONDITIONAL',_utf8mb4'RETIRE_NO_ALLOW',_utf8mb4'STRUCTURAL_DIRECTORY',_utf8mb4'AUTHENTICATION_PROTOCOL'))),
  CONSTRAINT `pbac_conversion_carrier_receipt_chk_1` CHECK ((`carrier_namespace` in (_ascii'menu',_ascii'ui_action',_ascii'api_endpoint'))),
  CONSTRAINT `pbac_conversion_carrier_receipt_chk_3` CHECK (((`carrier_id` > 0) and (`scope_owner_id` >= 0)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_conversion_grant_lineage` (
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `source_relation_id` bigint NOT NULL,
  `source_permission_id` bigint NOT NULL,
  `source_role_id` bigint NOT NULL,
  `scope_owner_id` bigint NOT NULL,
  `source_generation` bigint NOT NULL,
  `target_role_permission_id` bigint NOT NULL,
  `target_permission_id` bigint NOT NULL,
  `target_action` varchar(160) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `target_generation` bigint NOT NULL,
  `condition_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `original_source_document` json NOT NULL,
  PRIMARY KEY (`command_id`,`source_relation_id`,`target_action`),
  CONSTRAINT `pbac_conversion_grant_lineage_ibfk_1` FOREIGN KEY (`command_id`) REFERENCES `pbac_conversion_batch_receipt` (`command_id`),
  CONSTRAINT `pbac_conversion_grant_lineage_chk_1` CHECK (((`source_relation_id` > 0) and (`source_permission_id` > 0) and (`source_role_id` > 0))),
  CONSTRAINT `pbac_conversion_grant_lineage_chk_2` CHECK (((`scope_owner_id` >= 0) and (`source_generation` > 0))),
  CONSTRAINT `pbac_conversion_grant_lineage_chk_3` CHECK (((`target_role_permission_id` > 0) and (`target_permission_id` > 0) and (`target_generation` > 0)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_conversion_lock` (
  `id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  CONSTRAINT `pbac_conversion_lock_chk_1` CHECK ((`id` = 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_conversion_navigation_receipt` (
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `requirement_id` bigint NOT NULL,
  `menu_id` bigint NOT NULL,
  `scope_owner_id` bigint NOT NULL,
  `source_permission_id` bigint NOT NULL,
  `target_permission_id` bigint NOT NULL,
  `original_group` int NOT NULL,
  `original_negated` tinyint(1) NOT NULL,
  `original_source_document` json NOT NULL,
  PRIMARY KEY (`command_id`,`requirement_id`),
  CONSTRAINT `pbac_conversion_navigation_receipt_ibfk_1` FOREIGN KEY (`command_id`) REFERENCES `pbac_conversion_batch_receipt` (`command_id`),
  CONSTRAINT `pbac_conversion_navigation_receipt_chk_1` CHECK (((`requirement_id` > 0) and (`menu_id` > 0) and (`scope_owner_id` >= 0))),
  CONSTRAINT `pbac_conversion_navigation_receipt_chk_2` CHECK (((`source_permission_id` > 0) and (`target_permission_id` > 0) and (`original_group` >= 0)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_conversion_retirement_receipt` (
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `source_permission_id` bigint NOT NULL,
  `source_relation_id` bigint NOT NULL,
  `scope_owner_id` bigint NOT NULL,
  `original_source_document` json NOT NULL,
  `disposition_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  PRIMARY KEY (`command_id`,`source_permission_id`,`source_relation_id`),
  CONSTRAINT `pbac_conversion_retirement_receipt_ibfk_1` FOREIGN KEY (`command_id`) REFERENCES `pbac_conversion_batch_receipt` (`command_id`),
  CONSTRAINT `pbac_conversion_retirement_receipt_chk_1` CHECK (((`source_permission_id` > 0) and (`source_relation_id` > 0) and (`scope_owner_id` >= 0)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_delegation` (
  `id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `parent_id` char(36) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `source_proof` mediumtext NOT NULL,
  `token_security_version` varchar(128) NOT NULL,
  `token_not_before` datetime(6) NOT NULL,
  `authenticated_until` datetime(6) NOT NULL,
  `expires_at` datetime(6) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `delegation_purpose` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'INTERACTIVE',
  `consent_until` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `command_id` (`command_id`),
  KEY `parent_id` (`parent_id`),
  CONSTRAINT `pbac_delegation_ibfk_1` FOREIGN KEY (`parent_id`) REFERENCES `pbac_delegation` (`id`),
  CONSTRAINT `chk_pbac_delegation_purpose_deadline` CHECK ((((`delegation_purpose` = _utf8mb4'INTERACTIVE') and (`consent_until` is null) and (`expires_at` <= `authenticated_until`)) or ((`delegation_purpose` = _utf8mb4'AUTO_SCHEDULE') and (`consent_until` is not null) and (`expires_at` <= `consent_until`) and (`consent_until` <= (`created_at` + interval 30 day)))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_delegation_claim` (
  `delegation_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `position_no` int NOT NULL,
  `subject_id` bigint NOT NULL,
  `scope_type` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `scope_id` bigint DEFAULT NULL,
  `action_code` varchar(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `resource_type` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `resource_id` varchar(128) NOT NULL,
  `resource_revision` varchar(19) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `input_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  PRIMARY KEY (`delegation_id`,`position_no`),
  CONSTRAINT `pbac_delegation_claim_ibfk_1` FOREIGN KEY (`delegation_id`) REFERENCES `pbac_delegation` (`id`),
  CONSTRAINT `pbac_delegation_claim_chk_1` CHECK (((`position_no` >= 0) and (`position_no` < 2048))),
  CONSTRAINT `pbac_delegation_claim_chk_2` CHECK ((((`scope_type` = _utf8mb4'PLATFORM') and (`scope_id` is null)) or ((`scope_type` = _utf8mb4'TENANT') and (`scope_id` > 0))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_export_artifact` (
  `id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `job_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `lease_token` bigint NOT NULL,
  `state` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `expected_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `expected_size` bigint NOT NULL,
  `chunk_count` int NOT NULL DEFAULT '0',
  `stored_bytes` bigint NOT NULL DEFAULT '0',
  `manifest_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `expires_at` datetime(6) NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  KEY `idx_pbac_export_artifact_job` (`job_id`),
  KEY `idx_pbac_export_artifact_expiry` (`expires_at`,`state`),
  CONSTRAINT `fk_pbac_export_artifact_job` FOREIGN KEY (`job_id`) REFERENCES `pbac_export_job` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_pbac_export_artifact_budget` CHECK (((`expected_size` > 0) and (`expected_size` <= 1073741824) and (`stored_bytes` >= 0) and (`stored_bytes` <= `expected_size`) and (`chunk_count` >= 0) and (`chunk_count` <= 1024))),
  CONSTRAINT `ck_pbac_export_artifact_state` CHECK ((`state` in (_utf8mb4'STAGING',_utf8mb4'SEALED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_export_artifact_chunk` (
  `artifact_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `sequence_no` int NOT NULL,
  `sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `payload` mediumblob NOT NULL,
  PRIMARY KEY (`artifact_id`,`sequence_no`),
  CONSTRAINT `fk_pbac_export_artifact_chunk` FOREIGN KEY (`artifact_id`) REFERENCES `pbac_export_artifact` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_pbac_export_chunk_budget` CHECK (((`sequence_no` >= 0) and (`sequence_no` < 1024) and (length(`payload`) > 0) and (length(`payload`) <= 1048576)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_export_capacity` (
  `slot_key` varchar(96) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  PRIMARY KEY (`slot_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_export_dataset_watermark` (
  `dataset` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `scope_key` varchar(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `revision` bigint NOT NULL,
  PRIMARY KEY (`dataset`,`scope_key`),
  CONSTRAINT `ck_pbac_export_watermark_dataset` CHECK ((`dataset` in (_utf8mb4'user',_utf8mb4'demo_export_usage'))),
  CONSTRAINT `ck_pbac_export_watermark_revision` CHECK ((`revision` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_export_download` (
  `id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `job_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `subject_id` bigint NOT NULL,
  `scope_type` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `scope_id` bigint DEFAULT NULL,
  `delegation_id` char(36) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `status` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `descriptor_document` json NOT NULL,
  `verification_document` json DEFAULT NULL,
  `verified_until` datetime(6) DEFAULT NULL,
  `first_output_at` datetime(6) DEFAULT NULL,
  `artifact_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `input_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `expires_at` datetime(6) NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  KEY `idx_pbac_export_download_job` (`job_id`,`created_at`),
  KEY `fk_pbac_export_download_delegate` (`delegation_id`),
  CONSTRAINT `fk_pbac_export_download_delegate` FOREIGN KEY (`delegation_id`) REFERENCES `pbac_delegation` (`id`),
  CONSTRAINT `fk_pbac_export_download_job` FOREIGN KEY (`job_id`) REFERENCES `pbac_export_job` (`id`),
  CONSTRAINT `ck_pbac_export_download_scope` CHECK ((((`scope_type` = _utf8mb4'PLATFORM') and (`scope_id` is null)) or ((`scope_type` = _utf8mb4'TENANT') and (`scope_id` > 0)))),
  CONSTRAINT `ck_pbac_export_download_status` CHECK ((`status` in (_utf8mb4'PREPARING',_utf8mb4'READY',_utf8mb4'VERIFIED',_utf8mb4'EXPIRED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_export_job` (
  `id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `subject_id` bigint NOT NULL,
  `scope_type` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `scope_id` bigint DEFAULT NULL,
  `scope_key` varchar(32) GENERATED ALWAYS AS (if((`scope_type` = _ascii'PLATFORM'),_utf8mb4'PLATFORM',concat(_utf8mb4'TENANT:',`scope_id`))) STORED,
  `storage_reservation_bytes` bigint NOT NULL,
  `request_document` json NOT NULL,
  `request_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `execution_document` json NOT NULL,
  `input_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `delegation_id` char(36) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `status` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `lease_owner` char(36) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `lease_token` bigint NOT NULL DEFAULT '0',
  `lease_until` datetime(6) DEFAULT NULL,
  `authority_until` datetime(6) DEFAULT NULL,
  `file_key` char(36) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `file_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `file_size` bigint DEFAULT NULL,
  `manifest_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `row_count` bigint NOT NULL DEFAULT '0',
  `error_code` varchar(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `expires_at` datetime(6) NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  `dispatch_revision` bigint NOT NULL DEFAULT '0',
  `dispatch_blocked` tinyint(1) NOT NULL DEFAULT '0',
  `dispatch_reason` varchar(64) DEFAULT NULL,
  `dispatch_next_at` datetime(6) DEFAULT NULL,
  `retention_revision` bigint NOT NULL DEFAULT '0',
  `retention_blocked` tinyint(1) NOT NULL DEFAULT '0',
  `retention_reason` varchar(64) DEFAULT NULL,
  `retention_next_at` datetime(6) DEFAULT NULL,
  `origin_traceparent` varchar(55) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pbac_export_command` (`command_id`),
  KEY `idx_pbac_export_recovery` (`status`,`lease_until`,`created_at`),
  KEY `idx_pbac_export_scope` (`scope_type`,`scope_id`,`subject_id`,`created_at`),
  KEY `fk_pbac_export_delegation` (`delegation_id`),
  KEY `idx_pbac_export_dispatch_due` (`status`,`dispatch_blocked`,`dispatch_next_at`),
  KEY `idx_pbac_export_retention_due` (`retention_blocked`,`retention_next_at`,`status`),
  CONSTRAINT `fk_pbac_export_delegation` FOREIGN KEY (`delegation_id`) REFERENCES `pbac_delegation` (`id`),
  CONSTRAINT `ck_pbac_export_scope` CHECK ((((`scope_type` = _ascii'PLATFORM') and (`scope_id` is null)) or ((`scope_type` = _ascii'TENANT') and (`scope_id` > 0)))),
  CONSTRAINT `ck_pbac_export_status` CHECK ((`status` in (_ascii'PREPARING',_ascii'PENDING',_ascii'RUNNING',_ascii'PUBLISHED',_ascii'FAILED',_ascii'EXPIRED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_export_manifest` (
  `job_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `sheet_no` int NOT NULL,
  `position_no` bigint NOT NULL,
  `row_id` bigint NOT NULL,
  `row_revision` bigint NOT NULL,
  `row_valid_until` datetime(6) DEFAULT NULL,
  `row_digest` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `lease_token` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`job_id`,`sheet_no`,`position_no`),
  UNIQUE KEY `uk_pbac_export_manifest_row` (`job_id`,`sheet_no`,`row_id`),
  CONSTRAINT `fk_pbac_export_manifest_sheet` FOREIGN KEY (`job_id`, `sheet_no`) REFERENCES `pbac_export_sheet` (`job_id`, `sheet_no`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_export_prepared_budget` (
  `id` tinyint NOT NULL,
  PRIMARY KEY (`id`),
  CONSTRAINT `ck_export_prepared_budget` CHECK ((`id` = 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_export_prepared_command` (
  `id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `subject_id` bigint NOT NULL,
  `scope_type` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `scope_id` bigint DEFAULT NULL,
  `scope_key` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `mode` varchar(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `reserved_job_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `input_document` json NOT NULL,
  `input_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `source_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `release_epoch` bigint NOT NULL,
  `expires_at` datetime(6) NOT NULL,
  `retain_until` datetime(6) NOT NULL,
  `status` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `result_document` json DEFAULT NULL,
  `revision` bigint NOT NULL DEFAULT '1',
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `command_id` (`command_id`),
  UNIQUE KEY `reserved_job_id` (`reserved_job_id`),
  KEY `ix_export_prepared_actor` (`subject_id`,`retain_until`),
  CONSTRAINT `ck_export_prepared_scope` CHECK (((`subject_id` > 0) and (((`scope_type` = _utf8mb4'PLATFORM') and (`scope_id` is null) and (`scope_key` = _utf8mb4'PLATFORM')) or ((`scope_type` = _utf8mb4'TENANT') and (`scope_id` > 0) and (`scope_key` = concat(_utf8mb4'TENANT:',`scope_id`)))))),
  CONSTRAINT `ck_export_prepared_state` CHECK (((`mode` in (_utf8mb4'SYNC',_utf8mb4'ASYNC')) and (`release_epoch` > 0) and (`revision` > 0) and (`expires_at` > `created_at`) and (`retain_until` >= `expires_at`) and (((`status` = _utf8mb4'READY') and (`result_document` is null)) or ((`status` = _utf8mb4'CONSUMED') and (`result_document` is not null)))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_export_retention_recovery_receipt` (
  `command_id` char(36) NOT NULL,
  `job_id` char(36) NOT NULL,
  `operator_identity` varchar(255) NOT NULL,
  `ticket` varchar(255) NOT NULL,
  `target_sha256` char(64) NOT NULL,
  `runtime_sha256` char(64) NOT NULL,
  `plan_sha256` char(64) NOT NULL,
  `result_document` json NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`command_id`),
  KEY `idx_export_retention_recovery_job` (`job_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_export_row_revision` (
  `dataset` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `scope_key` varchar(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `row_id` bigint NOT NULL,
  `revision` bigint NOT NULL DEFAULT '1',
  `present` tinyint(1) NOT NULL DEFAULT '1',
  PRIMARY KEY (`dataset`,`scope_key`,`row_id`),
  CONSTRAINT `ck_pbac_export_row_dataset` CHECK ((`dataset` in (_utf8mb4'user',_utf8mb4'demo_export_usage'))),
  CONSTRAINT `ck_pbac_export_row_generation` CHECK (((`revision` > 0) and (`row_id` > 0)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_export_sheet` (
  `job_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `sheet_no` int NOT NULL,
  `dataset` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `range_document` json NOT NULL,
  `range_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `last_row_id` bigint DEFAULT NULL,
  `rows_written` bigint NOT NULL DEFAULT '0',
  `complete` tinyint(1) NOT NULL DEFAULT '0',
  `lease_token` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`job_id`,`sheet_no`),
  CONSTRAINT `fk_pbac_export_sheet` FOREIGN KEY (`job_id`) REFERENCES `pbac_export_job` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_first_policy_intent` (
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `operator_identity` varchar(160) NOT NULL,
  `environment_name` varchar(80) NOT NULL,
  `database_name` varchar(64) NOT NULL,
  `namespace_name` varchar(80) NOT NULL,
  `deployment_uid` varchar(80) NOT NULL,
  `change_ticket_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `intent_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `source_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `source_fence_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `workload_source_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `catalog_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `schema_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `write_freeze_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `platform_constraints_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `candidate_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `approval_review_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `runtime_validation_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `status` varchar(16) NOT NULL,
  `published_epoch` bigint NOT NULL,
  `audit_document` longtext NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`command_id`),
  CONSTRAINT `ck_first_policy_epoch` CHECK ((`published_epoch` = 1)),
  CONSTRAINT `ck_first_policy_status` CHECK ((`status` in (_utf8mb4'APPROVED',_utf8mb4'COMMITTED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_governance_reviewer_upgrade` (
  `role_id` bigint NOT NULL,
  `base_epoch` bigint NOT NULL,
  `result_epoch` bigint NOT NULL,
  `base_digest` char(64) NOT NULL,
  `result_digest` char(64) NOT NULL,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`role_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_grant_condition` (
  `role_permission_id` bigint NOT NULL,
  `condition_document` text NOT NULL,
  `revision` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`role_permission_id`),
  CONSTRAINT `pbac_grant_condition_ibfk_1` FOREIGN KEY (`role_permission_id`) REFERENCES `role_permission` (`id`) ON DELETE CASCADE,
  CONSTRAINT `pbac_grant_condition_chk_1` CHECK (json_valid(`condition_document`)),
  CONSTRAINT `pbac_grant_condition_chk_2` CHECK ((`revision` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_grant_condition_batch_receipt` (
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `subject_id` bigint NOT NULL,
  `scope_owner_id` bigint NOT NULL,
  `role_id` bigint NOT NULL,
  `payload_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`command_id`),
  CONSTRAINT `pbac_grant_condition_batch_receipt_chk_1` CHECK (((`subject_id` > 0) and (`scope_owner_id` >= 0) and (`role_id` > 0)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_grant_condition_receipt` (
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `subject_id` bigint NOT NULL,
  `scope_owner_id` bigint NOT NULL,
  `role_id` bigint NOT NULL,
  `permission_id` bigint NOT NULL,
  `payload_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `role_permission_id` bigint NOT NULL,
  `result_revision` bigint NOT NULL,
  `result_generation` bigint NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`command_id`),
  CONSTRAINT `pbac_grant_condition_receipt_chk_1` CHECK (((`subject_id` > 0) and (`scope_owner_id` >= 0) and (`role_id` > 0) and (`permission_id` > 0))),
  CONSTRAINT `pbac_grant_condition_receipt_chk_2` CHECK (((`result_revision` >= 0) and (`result_generation` > 0)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_grant_limit_receipt` (
  `receipt_id` varchar(128) NOT NULL,
  `document` text NOT NULL,
  `document_sha256` char(64) NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`receipt_id`),
  CONSTRAINT `fk_grant_limit_activation_receipt` FOREIGN KEY (`receipt_id`) REFERENCES `pbac_source_authorization_receipt` (`receipt_id`) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_human_policy_governance_lifecycle_receipt` (
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `provision_command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `role_id` bigint NOT NULL,
  `assignment_id` bigint NOT NULL,
  `role_code` varchar(128) NOT NULL,
  `operation` varchar(6) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `intent_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `source_before_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `operator_identity` varchar(100) NOT NULL,
  `result_document` json NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`command_id`),
  KEY `ix_policy_governance_revoked_role` (`role_id`,`operation`),
  KEY `ix_policy_governance_revoked_code` (`role_code`,`operation`),
  CONSTRAINT `pbac_human_policy_governance_lifecycle_receipt_chk_1` CHECK ((`operation` in (_utf8mb4'RENEW',_utf8mb4'REVOKE')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_human_policy_governance_receipt` (
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `intent_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `snapshot_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `plan_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `operator_identity` varchar(100) NOT NULL,
  `target_document` json NOT NULL,
  `result_document` json NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`command_id`),
  CONSTRAINT `pbac_human_policy_governance_receipt_chk_1` CHECK (json_valid(`target_document`)),
  CONSTRAINT `pbac_human_policy_governance_receipt_chk_2` CHECK (json_valid(`result_document`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_human_self_entitlement_receipt` (
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `intent_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `snapshot_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `plan_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `operator_identity` varchar(100) NOT NULL,
  `target_document` json NOT NULL,
  `result_document` json NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`command_id`),
  CONSTRAINT `pbac_human_self_entitlement_receipt_chk_1` CHECK (json_valid(`target_document`)),
  CONSTRAINT `pbac_human_self_entitlement_receipt_chk_2` CHECK (json_valid(`result_document`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_identity_command_receipt` (
  `command_id` char(36) NOT NULL,
  `subject_id` bigint NOT NULL,
  `scope_type` varchar(16) NOT NULL,
  `scope_key` varchar(40) NOT NULL,
  `operation_kind` varchar(40) NOT NULL,
  `target_user_id` bigint NOT NULL,
  `payload_sha256` char(64) NOT NULL,
  `result_revision` bigint NOT NULL,
  `result_credential_id` bigint DEFAULT NULL,
  `result_credential_generation` bigint DEFAULT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `result_enrollment_id` char(36) DEFAULT NULL,
  PRIMARY KEY (`command_id`),
  CONSTRAINT `chk_identity_receipt_revision` CHECK ((`result_revision` > 0)),
  CONSTRAINT `chk_identity_receipt_scope` CHECK ((`scope_type` in (_utf8mb4'PLATFORM',_utf8mb4'TENANT')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_identity_migration_receipt` (
  `migration_key` varchar(80) NOT NULL,
  `record_kind` varchar(24) NOT NULL,
  `subject_id` bigint NOT NULL,
  `source_relation_id` bigint NOT NULL,
  `target_scope_key` varchar(40) NOT NULL,
  `target_revision` bigint NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`migration_key`,`record_kind`,`subject_id`,`target_scope_key`,`source_relation_id`),
  CONSTRAINT `chk_identity_migration_revision` CHECK ((`target_revision` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_initial_role_transition` (
  `subject_id` bigint NOT NULL,
  `command_id` char(36) NOT NULL,
  `operator_identity` varchar(100) NOT NULL,
  `ticket` varchar(200) NOT NULL,
  `server_uuid` char(36) NOT NULL,
  `plan_sha256` char(64) NOT NULL,
  `source_role_id` bigint NOT NULL,
  `target_role_id` bigint NOT NULL,
  `source_assignment_id` bigint NOT NULL,
  `target_assignment_id` bigint NOT NULL,
  `policy_epoch` bigint NOT NULL,
  `policy_digest` char(64) NOT NULL,
  `result_document` json NOT NULL,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`subject_id`),
  UNIQUE KEY `command_id` (`command_id`),
  CONSTRAINT `pbac_initial_role_transition_chk_1` CHECK ((`source_role_id` <> `target_role_id`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_member_read_carrier_migration` (
  `api_endpoint_id` bigint NOT NULL,
  `endpoint_document` json NOT NULL,
  `requirements_document` json NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`api_endpoint_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_navigation_policy_upgrade` (
  `id` bigint NOT NULL,
  `base_epoch` bigint NOT NULL,
  `result_epoch` bigint NOT NULL,
  `base_digest` char(64) NOT NULL,
  `result_digest` char(64) NOT NULL,
  `changed_actions` varchar(512) NOT NULL,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_oauth_client_format_migration_receipt` (
  `registered_client_id` varchar(100) NOT NULL,
  `before_settings_sha256` char(64) NOT NULL,
  `after_settings_sha256` char(64) NOT NULL,
  `reason` varchar(128) NOT NULL,
  `migrated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`registered_client_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_platform_create_initialization` (
  `initialization_key` varchar(64) NOT NULL,
  `command_id` char(36) NOT NULL,
  `operator_identity` varchar(100) NOT NULL,
  `ticket` varchar(200) NOT NULL,
  `plan_sha256` char(64) NOT NULL,
  `server_uuid` char(36) NOT NULL,
  `subject_id` bigint NOT NULL,
  `role_id` bigint NOT NULL,
  `role_permission_id` bigint NOT NULL,
  `base_epoch` bigint NOT NULL,
  `result_epoch` bigint NOT NULL,
  `result_digest` char(64) NOT NULL,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`initialization_key`),
  UNIQUE KEY `command_id` (`command_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_platform_delete_initialization` (
  `initialization_key` varchar(100) NOT NULL,
  `command_id` char(36) NOT NULL,
  `operator_identity` varchar(100) NOT NULL,
  `ticket` varchar(200) NOT NULL,
  `plan_sha256` char(64) NOT NULL,
  `server_uuid` varchar(64) NOT NULL,
  `subject_id` bigint NOT NULL,
  `role_id` bigint NOT NULL,
  `permission_id` bigint NOT NULL,
  `ui_action_id` bigint NOT NULL,
  `role_permission_id` bigint NOT NULL,
  `policy_epoch` bigint NOT NULL,
  `policy_digest` char(64) NOT NULL,
  `result_navigation_revision` bigint NOT NULL,
  `result_menu_version` bigint NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`initialization_key`),
  UNIQUE KEY `command_id` (`command_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_platform_user_delete_receipt` (
  `command_id` char(36) NOT NULL,
  `subject_id` bigint NOT NULL,
  `payload_sha256` char(64) NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`command_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_policy_consumer` (
  `consumer_id` varchar(96) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `epoch` bigint NOT NULL,
  PRIMARY KEY (`consumer_id`),
  CONSTRAINT `chk_pbac_consumer_epoch` CHECK ((`epoch` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_policy_governance_recovery_receipt` (
  `recovery_key` varchar(100) NOT NULL,
  `command_id` char(36) NOT NULL,
  `operator_identity` varchar(100) NOT NULL,
  `ticket` varchar(200) NOT NULL,
  `plan_sha256` char(64) NOT NULL,
  `server_uuid` varchar(64) NOT NULL,
  `base_epoch` bigint NOT NULL,
  `candidate_sha256` char(64) NOT NULL,
  `provision_command_id` char(36) NOT NULL,
  `proposer_subject_id` bigint NOT NULL,
  `reviewer_subject_id` bigint NOT NULL,
  `expires_at` datetime(6) NOT NULL,
  `result_document` json NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`recovery_key`),
  UNIQUE KEY `command_id` (`command_id`),
  UNIQUE KEY `provision_command_id` (`provision_command_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_policy_head` (
  `id` int NOT NULL,
  `epoch` bigint NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_policy_proposal` (
  `id` varchar(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `base_epoch` bigint NOT NULL,
  `document` longblob NOT NULL,
  `digest` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `proposed_by` bigint NOT NULL,
  `status` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `expires_at` datetime(6) NOT NULL,
  `approved_by` bigint DEFAULT NULL,
  `approved_epoch` bigint DEFAULT NULL,
  `approved_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_pbac_proposal_page` (`created_at`,`id`),
  KEY `idx_pbac_proposal_pending` (`proposed_by`,`status`,`expires_at`),
  CONSTRAINT `chk_pbac_proposal_epoch` CHECK ((`base_epoch` > 0)),
  CONSTRAINT `chk_pbac_proposal_state` CHECK ((((`status` = _utf8mb4'PENDING') and (`approved_by` is null) and (`approved_epoch` is null) and (`approved_at` is null)) or ((`status` = _utf8mb4'APPLIED') and (`approved_by` is not null) and (`approved_by` <> `proposed_by`) and (`approved_epoch` is not null) and (`approved_epoch` = (`base_epoch` + 1)) and (`approved_at` is not null)))),
  CONSTRAINT `chk_pbac_proposal_window` CHECK ((`created_at` < `expires_at`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_policy_proposal_original_proof` (
  `proposal_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `subject_id` bigint NOT NULL,
  `proof_document` mediumblob NOT NULL,
  `proof_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `original_until` datetime(6) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`proposal_id`),
  CONSTRAINT `fk_policy_proposal_original` FOREIGN KEY (`proposal_id`) REFERENCES `pbac_policy_proposal` (`id`),
  CONSTRAINT `chk_policy_proposal_original_time` CHECK ((`original_until` > `created_at`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_policy_release` (
  `epoch` bigint NOT NULL,
  `document` longblob NOT NULL,
  `digest` varchar(64) NOT NULL,
  `actor_id` varchar(128) NOT NULL,
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`epoch`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_role_reviewer_initialization` (
  `initialization_key` varchar(64) NOT NULL,
  `command_id` char(36) NOT NULL,
  `operator_identity` varchar(100) NOT NULL,
  `ticket` varchar(200) NOT NULL,
  `plan_sha256` char(64) NOT NULL,
  `server_uuid` char(36) NOT NULL,
  `reviewer_id` bigint NOT NULL,
  `requester_id` bigint DEFAULT NULL,
  `role_id` bigint NOT NULL,
  `assignment_id` bigint NOT NULL,
  `plan_document` json NOT NULL,
  `base_epoch` bigint NOT NULL,
  `result_epoch` bigint NOT NULL,
  `result_digest` char(64) NOT NULL,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`initialization_key`),
  UNIQUE KEY `command_id` (`command_id`),
  UNIQUE KEY `role_id` (`role_id`),
  CONSTRAINT `pbac_role_reviewer_initialization_chk_1` CHECK ((`reviewer_id` <> `requester_id`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_role_reviewer_maintenance` (
  `initialization_command_id` char(36) NOT NULL,
  `operation` varchar(64) NOT NULL,
  `operator_identity` varchar(100) NOT NULL,
  `ticket` varchar(200) NOT NULL,
  `source_id` bigint NOT NULL,
  `base_epoch` bigint NOT NULL,
  `result_epoch` bigint NOT NULL,
  `result_digest` char(64) NOT NULL,
  `runtime_digest` char(64) NOT NULL,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`initialization_command_id`,`operation`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_session_cutover_receipt` (
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `intent_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `operator_identity` varchar(160) NOT NULL,
  `database_name` varchar(64) NOT NULL,
  `deployment_uid` varchar(80) NOT NULL,
  `source_snapshot_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `receipt_document` longtext NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`command_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_source_authorization` (
  `role_permission_id` bigint NOT NULL,
  `receipt_id` varchar(128) NOT NULL,
  `binding_generation` bigint NOT NULL,
  `condition_generation` bigint NOT NULL,
  `condition_revision` bigint NOT NULL,
  `condition_sha256` char(64) NOT NULL,
  `scope_kind` varchar(16) NOT NULL,
  `scope_id` varchar(64) NOT NULL,
  `action` varchar(160) NOT NULL,
  `resource_type` varchar(128) NOT NULL,
  `authorization_document` longtext NOT NULL,
  `authorization_sha256` char(64) NOT NULL,
  `activated_epoch` bigint NOT NULL,
  `provenance_kind` varchar(32) NOT NULL,
  `provenance_id` varchar(128) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`role_permission_id`),
  KEY `fk_source_authorization_receipt` (`receipt_id`),
  CONSTRAINT `fk_source_authorization_binding` FOREIGN KEY (`role_permission_id`) REFERENCES `role_permission` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_source_authorization_receipt` FOREIGN KEY (`receipt_id`) REFERENCES `pbac_source_authorization_receipt` (`receipt_id`),
  CONSTRAINT `pbac_source_authorization_chk_1` CHECK (((`binding_generation` > 0) and (`condition_generation` > 0) and (`condition_revision` >= 0))),
  CONSTRAINT `pbac_source_authorization_chk_2` CHECK ((`scope_kind` in (_utf8mb4'PLATFORM',_utf8mb4'TENANT')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_source_authorization_migration` (
  `id` bigint NOT NULL,
  `database_name` varchar(64) NOT NULL,
  `server_uuid` varchar(64) NOT NULL,
  `base_epoch` bigint NOT NULL,
  `base_digest` char(64) NOT NULL,
  `result_epoch` bigint NOT NULL,
  `result_digest` char(64) NOT NULL,
  `retired_policy_ids_sha256` char(64) NOT NULL,
  `source_inventory_sha256` char(64) NOT NULL,
  `source_count` bigint NOT NULL,
  `activated_count` bigint NOT NULL,
  `native_count` bigint NOT NULL,
  `receipt_document` longtext NOT NULL,
  `receipt_sha256` char(64) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_source_authorization_receipt` (
  `receipt_id` varchar(128) NOT NULL,
  `role_permission_id` bigint NOT NULL,
  `binding_generation` bigint NOT NULL,
  `condition_generation` bigint NOT NULL,
  `condition_revision` bigint NOT NULL,
  `condition_sha256` char(64) NOT NULL,
  `scope_kind` varchar(16) NOT NULL,
  `scope_id` varchar(64) NOT NULL,
  `action` varchar(160) NOT NULL,
  `resource_type` varchar(128) NOT NULL,
  `authorization_document` longtext NOT NULL,
  `authorization_sha256` char(64) NOT NULL,
  `activated_epoch` bigint NOT NULL,
  `provenance_kind` varchar(32) NOT NULL,
  `provenance_id` varchar(128) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`receipt_id`),
  KEY `ix_source_authorization_receipt_source` (`role_permission_id`),
  CONSTRAINT `pbac_source_authorization_receipt_chk_1` CHECK (((`binding_generation` > 0) and (`condition_generation` > 0) and (`condition_revision` >= 0))),
  CONSTRAINT `pbac_source_authorization_receipt_chk_2` CHECK ((`scope_kind` in (_utf8mb4'PLATFORM',_utf8mb4'TENANT')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_tenant_baseline` (
  `tenant_id` bigint NOT NULL,
  `template_id` bigint NOT NULL,
  `template_version` int NOT NULL,
  `template_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `source_snapshot` mediumtext NOT NULL,
  `result_snapshot` mediumtext NOT NULL,
  `issuer_id` bigint NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`tenant_id`),
  KEY `template_id` (`template_id`),
  CONSTRAINT `pbac_tenant_baseline_ibfk_1` FOREIGN KEY (`tenant_id`) REFERENCES `tenant` (`id`),
  CONSTRAINT `pbac_tenant_baseline_ibfk_2` FOREIGN KEY (`template_id`) REFERENCES `workflow_governance_asset` (`id`),
  CONSTRAINT `pbac_tenant_baseline_chk_1` CHECK ((`template_version` > 0)),
  CONSTRAINT `pbac_tenant_baseline_chk_2` CHECK ((`issuer_id` > 0)),
  CONSTRAINT `pbac_tenant_baseline_chk_3` CHECK (json_valid(`source_snapshot`)),
  CONSTRAINT `pbac_tenant_baseline_chk_4` CHECK (json_valid(`result_snapshot`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_tenant_policy_initialization` (
  `tenant_id` bigint NOT NULL,
  `epoch` bigint NOT NULL,
  `digest` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `actor_id` varchar(64) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`tenant_id`),
  CONSTRAINT `pbac_tenant_policy_initialization_chk_1` CHECK (((`tenant_id` > 0) and (`epoch` > 0)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_tenant_provision_credential` (
  `handle` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `subject_id` bigint NOT NULL,
  `definition_id` varchar(255) NOT NULL,
  `request_id` varchar(128) NOT NULL,
  `tenant_code` varchar(64) NOT NULL,
  `password_hash` varchar(512) NOT NULL,
  `expires_at` timestamp(6) NOT NULL,
  `consumed_request_id` bigint DEFAULT NULL,
  `consumed_tenant_id` bigint DEFAULT NULL,
  PRIMARY KEY (`handle`),
  CONSTRAINT `chk_pbac_provision_credential_consumed` CHECK ((((`consumed_request_id` is null) and (`consumed_tenant_id` is null)) or ((`consumed_request_id` > 0) and (`consumed_tenant_id` > 0)))),
  CONSTRAINT `chk_pbac_provision_credential_subject` CHECK ((`subject_id` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_tenant_provision_intent` (
  `request_id` bigint NOT NULL,
  `subject_id` bigint NOT NULL,
  `definition_id` varchar(255) NOT NULL,
  `input_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `tenant_code` varchar(64) NOT NULL,
  `template_id` bigint NOT NULL,
  `template_version` int NOT NULL,
  `template_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `revision` bigint NOT NULL DEFAULT '0',
  `result_tenant_id` bigint DEFAULT NULL,
  `result_json` mediumtext,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`request_id`),
  KEY `template_id` (`template_id`),
  KEY `result_tenant_id` (`result_tenant_id`),
  KEY `pbac_tenant_provision_code` (`tenant_code`),
  CONSTRAINT `pbac_tenant_provision_intent_ibfk_1` FOREIGN KEY (`request_id`) REFERENCES `workflow_business_request` (`id`),
  CONSTRAINT `pbac_tenant_provision_intent_ibfk_2` FOREIGN KEY (`template_id`) REFERENCES `workflow_governance_asset` (`id`),
  CONSTRAINT `pbac_tenant_provision_intent_ibfk_3` FOREIGN KEY (`result_tenant_id`) REFERENCES `tenant` (`id`),
  CONSTRAINT `pbac_tenant_provision_intent_chk_1` CHECK ((`subject_id` > 0)),
  CONSTRAINT `pbac_tenant_provision_intent_chk_2` CHECK ((`template_version` > 0)),
  CONSTRAINT `pbac_tenant_provision_intent_chk_3` CHECK ((`revision` >= 0)),
  CONSTRAINT `pbac_tenant_provision_intent_chk_4` CHECK ((((`result_tenant_id` is null) and (`result_json` is null) and (`revision` = 0)) or ((`result_tenant_id` is not null) and (`result_json` is not null) and (`revision` = 1)))),
  CONSTRAINT `pbac_tenant_provision_intent_chk_5` CHECK (((`result_json` is null) or json_valid(`result_json`)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_totp_enrollment` (
  `id` char(36) NOT NULL,
  `subject_id` bigint NOT NULL,
  `scope_type` varchar(16) NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `scope_key` varchar(40) GENERATED ALWAYS AS ((case when (`scope_type` = _utf8mb4'TENANT') then concat(_utf8mb4'TENANT:',`tenant_id`) else _utf8mb4'PLATFORM' end)) STORED,
  `pending_key` varchar(40) GENERATED ALWAYS AS ((case when (`status` = _utf8mb4'PENDING') then _utf8mb4'ACCOUNT' else NULL end)) STORED,
  `revision` bigint NOT NULL,
  `status` varchar(16) NOT NULL,
  `secret_material` json NOT NULL,
  `base_credential_id` bigint DEFAULT NULL,
  `base_credential_generation` bigint NOT NULL,
  `expires_at` datetime(6) NOT NULL,
  `failed_attempts` int NOT NULL DEFAULT '0',
  `last_failed_at` datetime(6) DEFAULT NULL,
  `locked_until` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_totp_pending_owner` (`subject_id`,`pending_key`),
  KEY `idx_totp_enrollment_scope` (`subject_id`,`scope_key`,`created_at`),
  KEY `fk_totp_enrollment_tenant` (`tenant_id`),
  CONSTRAINT `fk_totp_enrollment_tenant` FOREIGN KEY (`tenant_id`) REFERENCES `tenant` (`id`),
  CONSTRAINT `fk_totp_enrollment_user` FOREIGN KEY (`subject_id`) REFERENCES `user` (`id`),
  CONSTRAINT `ck_totp_enrollment_base` CHECK ((((`base_credential_id` is null) and (`base_credential_generation` = 0)) or ((`base_credential_id` is not null) and (`base_credential_generation` > 0)))),
  CONSTRAINT `ck_totp_enrollment_revision` CHECK (((`revision` > 0) and (`failed_attempts` >= 0) and (`base_credential_generation` >= 0))),
  CONSTRAINT `ck_totp_enrollment_scope` CHECK ((((`scope_type` = _utf8mb4'TENANT') and (`tenant_id` is not null) and (`tenant_id` > 0)) or ((`scope_type` = _utf8mb4'PLATFORM') and (`tenant_id` is null)))),
  CONSTRAINT `ck_totp_enrollment_status` CHECK ((`status` in (_utf8mb4'PENDING',_utf8mb4'ACTIVATED',_utf8mb4'CANCELLED',_utf8mb4'EXPIRED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_verification_convergence_receipt` (
  `id` varchar(128) NOT NULL,
  `database_name` varchar(64) NOT NULL,
  `server_uuid` varchar(64) NOT NULL,
  `base_epoch` bigint NOT NULL,
  `result_epoch` bigint NOT NULL,
  `receipt_document` longtext NOT NULL,
  `receipt_sha256` char(64) NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_workload_governance_receipt` (
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `principal_id` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `verb` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `input_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `approved_plan_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `result_revision` bigint NOT NULL,
  `result_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`command_id`),
  KEY `principal_id` (`principal_id`),
  CONSTRAINT `pbac_workload_governance_receipt_ibfk_1` FOREIGN KEY (`principal_id`) REFERENCES `pbac_workload_principal` (`principal_id`),
  CONSTRAINT `pbac_workload_governance_receipt_chk_1` CHECK (((`verb` in (_utf8mb4'ROTATE',_utf8mb4'RENEW',_utf8mb4'REVOKE')) and (`result_revision` > 1)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_workload_grant` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `principal_id` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `scope_type` varchar(16) NOT NULL,
  `scope_id` bigint DEFAULT NULL,
  `normalized_scope_id` bigint GENERATED ALWAYS AS (coalesce(`scope_id`,0)) STORED,
  `action` varchar(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `resource_type` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `condition_document` json NOT NULL,
  `starts_at` datetime(6) NOT NULL,
  `ends_at` datetime(6) NOT NULL,
  `revision` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  KEY `idx_pbac_workload_action` (`principal_id`,`scope_type`,`normalized_scope_id`,`action`),
  CONSTRAINT `pbac_workload_grant_ibfk_1` FOREIGN KEY (`principal_id`) REFERENCES `pbac_workload_principal` (`principal_id`),
  CONSTRAINT `pbac_workload_grant_chk_1` CHECK ((((`scope_type` = _utf8mb4'PLATFORM') and (`scope_id` is null)) or ((`scope_type` = _utf8mb4'TENANT') and (`scope_id` > 0)))),
  CONSTRAINT `pbac_workload_grant_chk_2` CHECK (((`starts_at` < `ends_at`) and (`revision` >= 0)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_workload_principal` (
  `principal_id` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `credential_digest` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `enabled` tinyint(1) NOT NULL DEFAULT '0',
  `revision` bigint NOT NULL DEFAULT '0',
  `expires_at` datetime(6) NOT NULL,
  PRIMARY KEY (`principal_id`),
  CONSTRAINT `pbac_workload_principal_chk_1` CHECK ((`revision` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_workload_source` (
  `source_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `principal_id` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `generation` bigint NOT NULL,
  `credential_digest` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `starts_at` datetime(6) NOT NULL,
  `ends_at` datetime(6) NOT NULL,
  `status` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `revision` bigint NOT NULL,
  `approval_receipt_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `definition_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `revoked_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`source_id`),
  UNIQUE KEY `uk_workload_source_generation` (`principal_id`,`generation`),
  UNIQUE KEY `uk_workload_source_approval` (`approval_receipt_id`),
  UNIQUE KEY `uk_workload_source_head_target` (`principal_id`,`source_id`,`generation`),
  CONSTRAINT `fk_workload_source_approval` FOREIGN KEY (`approval_receipt_id`) REFERENCES `pbac_workload_source_approval_receipt` (`receipt_id`),
  CONSTRAINT `pbac_workload_source_ibfk_1` FOREIGN KEY (`principal_id`) REFERENCES `pbac_workload_principal` (`principal_id`),
  CONSTRAINT `pbac_workload_source_chk_1` CHECK (((`generation` > 0) and (`revision` > 0) and (`starts_at` < `ends_at`))),
  CONSTRAINT `pbac_workload_source_chk_2` CHECK ((((`status` = _ascii'ACTIVE') and (`revoked_at` is null) and (`revision` = 1)) or ((`status` = _ascii'REVOKED') and (`revoked_at` is not null) and (`revision` = 2))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_workload_source_approval_receipt` (
  `receipt_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `proposal_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `source_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `proposer_id` bigint NOT NULL,
  `approver_id` bigint NOT NULL,
  `definition_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `policy_epoch` bigint NOT NULL,
  `approval_evidence` json NOT NULL,
  `evidence_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `approved_at` datetime(6) NOT NULL,
  PRIMARY KEY (`receipt_id`),
  UNIQUE KEY `proposal_id` (`proposal_id`),
  UNIQUE KEY `source_id` (`source_id`),
  CONSTRAINT `fk_workload_receipt_proposal` FOREIGN KEY (`proposal_id`) REFERENCES `pbac_workload_source_proposal` (`proposal_id`),
  CONSTRAINT `ck_workload_independent_approval` CHECK (((`proposer_id` <> `approver_id`) and (`policy_epoch` > 0)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_workload_source_grant` (
  `source_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `ordinal` int NOT NULL,
  `scope_type` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `scope_id` bigint DEFAULT NULL,
  `action` varchar(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `resource_type` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `condition_document` json NOT NULL,
  PRIMARY KEY (`source_id`,`ordinal`),
  CONSTRAINT `pbac_workload_source_grant_ibfk_1` FOREIGN KEY (`source_id`) REFERENCES `pbac_workload_source` (`source_id`),
  CONSTRAINT `pbac_workload_source_grant_chk_1` CHECK (((`ordinal` >= 0) and (`ordinal` < 128))),
  CONSTRAINT `pbac_workload_source_grant_chk_2` CHECK ((((`scope_type` = _utf8mb4'PLATFORM') and (`scope_id` is null)) or ((`scope_type` = _utf8mb4'TENANT') and (`scope_id` > 0))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_workload_source_head` (
  `principal_id` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `current_source_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `current_generation` bigint NOT NULL,
  `revision` bigint NOT NULL,
  PRIMARY KEY (`principal_id`),
  KEY `principal_id` (`principal_id`,`current_source_id`,`current_generation`),
  CONSTRAINT `pbac_workload_source_head_ibfk_1` FOREIGN KEY (`principal_id`, `current_source_id`, `current_generation`) REFERENCES `pbac_workload_source` (`principal_id`, `source_id`, `generation`),
  CONSTRAINT `pbac_workload_source_head_chk_1` CHECK (((`current_generation` > 0) and (`revision` > 0)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_workload_source_proposal` (
  `proposal_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `principal_id` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `source_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `expected_head_revision` bigint NOT NULL,
  `policy_epoch` bigint NOT NULL,
  `proposer_id` bigint NOT NULL,
  `definition_document` json NOT NULL,
  `definition_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `original_evidence` json NOT NULL,
  `evidence_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `proposed_at` datetime(6) NOT NULL,
  `expires_at` datetime(6) NOT NULL,
  PRIMARY KEY (`proposal_id`),
  UNIQUE KEY `source_id` (`source_id`),
  KEY `fk_workload_proposal_principal` (`principal_id`),
  CONSTRAINT `fk_workload_proposal_principal` FOREIGN KEY (`principal_id`) REFERENCES `pbac_workload_principal` (`principal_id`),
  CONSTRAINT `ck_workload_proposal_window` CHECK (((`expected_head_revision` >= 0) and (`policy_epoch` > 0) and (`proposed_at` < `expires_at`)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pbac_workload_source_revocation_receipt` (
  `receipt_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `source_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `principal_id` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `generation` bigint NOT NULL,
  `expected_revision` bigint NOT NULL,
  `actor_id` bigint NOT NULL,
  `reason` varchar(500) NOT NULL,
  `original_evidence` json NOT NULL,
  `evidence_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `revoked_at` datetime(6) NOT NULL,
  PRIMARY KEY (`receipt_id`),
  UNIQUE KEY `source_id` (`source_id`),
  CONSTRAINT `fk_workload_revocation_source` FOREIGN KEY (`source_id`) REFERENCES `pbac_workload_source` (`source_id`),
  CONSTRAINT `ck_workload_revocation_revision` CHECK (((`generation` > 0) and (`expected_revision` = 1)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `permission` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `permission_code` varchar(128) NOT NULL COMMENT '权限编码（来源于 resource.permission）',
  `permission_name` varchar(255) NOT NULL COMMENT '权限名称',
  `module_code` varchar(64) DEFAULT NULL COMMENT '模块编码（permission_code 第一段）',
  `action_code` varchar(64) DEFAULT NULL COMMENT '动作编码（permission_code 最后一段）',
  `permission_type` varchar(32) NOT NULL DEFAULT 'OTHER' COMMENT '权限类型（治理属性）',
  `description` varchar(255) DEFAULT NULL COMMENT '描述',
  `enabled` tinyint(1) NOT NULL DEFAULT '1' COMMENT '启用标志',
  `built_in_flag` tinyint(1) NOT NULL DEFAULT '0' COMMENT '内置标志',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID，NULL=平台模板',
  `created_by` bigint DEFAULT NULL COMMENT '创建人',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_by` bigint DEFAULT NULL COMMENT '更新人',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `normalized_tenant_id` bigint GENERATED ALWAYS AS (ifnull(`tenant_id`,0)) STORED COMMENT '归一化租户ID',
  `definition_revision` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_permission_tenant_code` (`normalized_tenant_id`,`permission_code`),
  KEY `idx_permission_code` (`permission_code`),
  KEY `idx_permission_tenant_id` (`tenant_id`),
  KEY `idx_permission_module_code` (`module_code`),
  KEY `idx_permission_enabled` (`enabled`),
  CONSTRAINT `chk_permission_definition_revision` CHECK ((`definition_revision` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='权限主数据表';

CREATE TABLE `platform_builtin_identity_definition` (
  `purpose_key` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `role_code` varchar(100) NOT NULL,
  `default_username` varchar(100) NOT NULL,
  `display_name` varchar(64) NOT NULL,
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `revision` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`purpose_key`),
  CONSTRAINT `platform_builtin_identity_definition_chk_1` CHECK ((`revision` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `platform_builtin_identity_receipt` (
  `purpose_key` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `command_id` char(36) NOT NULL,
  `provision_command_id` char(36) NOT NULL,
  `subject_id` bigint NOT NULL,
  `username` varchar(100) NOT NULL,
  `user_code` varchar(100) NOT NULL,
  `role_id` bigint NOT NULL,
  `definition_revision` bigint NOT NULL,
  `operator_identity` varchar(255) NOT NULL,
  `ticket` varchar(200) NOT NULL,
  `plan_sha256` char(64) NOT NULL,
  `runtime_sha256` char(64) NOT NULL,
  `server_uuid` char(36) NOT NULL,
  `created_at` timestamp(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`purpose_key`),
  UNIQUE KEY `command_id` (`command_id`),
  UNIQUE KEY `provision_command_id` (`provision_command_id`),
  UNIQUE KEY `subject_id` (`subject_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `platform_role_assignment_request` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `target_user_id` bigint NOT NULL COMMENT '目标平台用户',
  `role_id` bigint NOT NULL COMMENT '平台角色 id',
  `action_type` varchar(16) NOT NULL COMMENT 'GRANT/REVOKE',
  `status` varchar(16) NOT NULL COMMENT 'PENDING/REJECTED/CANCELED/APPLIED/FAILED',
  `pending_request_key` varchar(128) GENERATED ALWAYS AS ((case when (`status` = _utf8mb4'PENDING') then concat(`target_user_id`,_utf8mb4':',`role_id`,_utf8mb4':',`action_type`) else NULL end)) STORED COMMENT '待审批重复提交防护键',
  `requested_by` bigint NOT NULL COMMENT '申请人用户 id',
  `requested_at` datetime NOT NULL COMMENT '申请时间',
  `reviewed_by` bigint DEFAULT NULL COMMENT '审批人用户 id',
  `reviewed_at` datetime DEFAULT NULL COMMENT '审批时间',
  `reason` varchar(256) DEFAULT NULL COMMENT '申请说明',
  `review_comment` varchar(256) DEFAULT NULL COMMENT '审批意见',
  `applied_at` datetime DEFAULT NULL COMMENT '成功写入 role_assignment 时间',
  `apply_error` text COMMENT '写入失败原因（FAILED）',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `requested_end_time` datetime DEFAULT NULL COMMENT 'Immutable requested grant expiry in the configured stored time zone; null preserves an unbounded request',
  `target_assignment_id` bigint DEFAULT NULL,
  `target_assignment_revision` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_prar_pending_request` (`pending_request_key`),
  KEY `idx_prar_target_status` (`target_user_id`,`status`),
  KEY `idx_prar_role` (`role_id`),
  KEY `idx_prar_status_requested` (`status`,`requested_at`),
  CONSTRAINT `ck_platform_request_exact_revocation` CHECK ((((`target_assignment_id` is null) and (`target_assignment_revision` is null)) or ((`target_assignment_id` is not null) and (`target_assignment_revision` is not null) and (`target_assignment_id` > 0) and (`target_assignment_revision` > 0) and (`action_type` = _utf8mb4'REVOKE') and (`requested_end_time` is null)))),
  CONSTRAINT `ck_platform_role_request_expiry` CHECK (((`requested_end_time` is null) or ((cast(`action_type` as char charset binary) = cast(_utf8mb4'GRANT' as char charset binary)) and (`requested_end_time` > `requested_at`))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='平台角色赋权审批请求';

CREATE TABLE `platform_user_profile` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `status` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'ACTIVE',
  `display_name` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `revision` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_platform_user_profile_user` (`user_id`),
  KEY `idx_platform_user_profile_status` (`status`),
  CONSTRAINT `fk_platform_user_profile_user` FOREIGN KEY (`user_id`) REFERENCES `user` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `process_model` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '流程模型ID',
  `model_key` varchar(128) NOT NULL COMMENT '流程模型业务 key，对应 BPMN process id',
  `name` varchar(200) NOT NULL COMMENT '流程模型名称',
  `description` text COMMENT '流程模型描述',
  `scope_type` varchar(16) NOT NULL COMMENT '作用域：PLATFORM/TENANT',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID，PLATFORM 为空，TENANT 为当前 active tenant',
  `normalized_tenant_id` bigint GENERATED ALWAYS AS (ifnull(`tenant_id`,0)) STORED COMMENT '归一化租户键，避免 MySQL UNIQUE NULL 语义松散',
  `status` varchar(32) NOT NULL DEFAULT 'DRAFT' COMMENT '模型状态：DRAFT/VALIDATED/DEPLOYED/ARCHIVED',
  `version` int NOT NULL DEFAULT '1' COMMENT '模型版本',
  `bpmn_xml` longtext NOT NULL COMMENT 'BPMN XML',
  `svg` longtext COMMENT '设计器 SVG 快照',
  `validation_status` varchar(32) NOT NULL DEFAULT 'NOT_VALIDATED' COMMENT '校验状态：NOT_VALIDATED/PASSED/FAILED',
  `validation_summary` text COMMENT '最近一次校验摘要',
  `deployment_id` varchar(128) DEFAULT NULL COMMENT '最近一次部署ID',
  `process_definition_id` varchar(255) DEFAULT NULL COMMENT '最近一次流程定义ID',
  `process_definition_key` varchar(128) DEFAULT NULL COMMENT '最近一次流程定义 key',
  `process_definition_version` int DEFAULT NULL COMMENT '最近一次流程定义版本',
  `created_by` varchar(128) DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` varchar(128) DEFAULT NULL,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deployed_by` varchar(128) DEFAULT NULL,
  `deployed_at` datetime DEFAULT NULL,
  `lock_version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_process_model_scope_key_version` (`scope_type`,`normalized_tenant_id`,`model_key`,`version`),
  KEY `idx_process_model_scope_updated` (`scope_type`,`normalized_tenant_id`,`updated_at`),
  KEY `idx_process_model_deployment` (`deployment_id`),
  CONSTRAINT `chk_process_model_scope_tenant` CHECK ((((`scope_type` = _utf8mb4'PLATFORM') and (`tenant_id` is null)) or ((`scope_type` = _utf8mb4'TENANT') and (`tenant_id` is not null)))),
  CONSTRAINT `chk_process_model_scope_type` CHECK ((`scope_type` in (_utf8mb4'PLATFORM',_utf8mb4'TENANT'))),
  CONSTRAINT `chk_process_model_status` CHECK ((`status` in (_utf8mb4'DRAFT',_utf8mb4'VALIDATED',_utf8mb4'DEPLOYED',_utf8mb4'ARCHIVED'))),
  CONSTRAINT `chk_process_model_validation_status` CHECK ((`validation_status` in (_utf8mb4'NOT_VALIDATED',_utf8mb4'PASSED',_utf8mb4'FAILED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='流程设计态模型';

CREATE TABLE `product_function_module` (
  `module_code` varchar(96) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `module_name` varchar(100) NOT NULL,
  PRIMARY KEY (`module_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='产品共享功能模块';

CREATE TABLE `QRTZ_BLOB_TRIGGERS` (
  `SCHED_NAME` varchar(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '调度器名称',
  `TRIGGER_NAME` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Trigger 名称',
  `TRIGGER_GROUP` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Trigger 组名',
  `BLOB_DATA` blob COMMENT '序列化的 Trigger 数据',
  PRIMARY KEY (`SCHED_NAME`,`TRIGGER_NAME`,`TRIGGER_GROUP`),
  KEY `IDX_QRTZ_BLOB_TRIGGERS` (`SCHED_NAME`,`TRIGGER_NAME`,`TRIGGER_GROUP`),
  CONSTRAINT `QRTZ_BLOB_TRIGGERS_IBFK_1` FOREIGN KEY (`SCHED_NAME`, `TRIGGER_NAME`, `TRIGGER_GROUP`) REFERENCES `QRTZ_TRIGGERS` (`SCHED_NAME`, `TRIGGER_NAME`, `TRIGGER_GROUP`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Quartz Blob 触发器表';

CREATE TABLE `QRTZ_CALENDARS` (
  `SCHED_NAME` varchar(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '调度器名称',
  `CALENDAR_NAME` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '日历名称',
  `CALENDAR` blob NOT NULL COMMENT '序列化的日历对象',
  PRIMARY KEY (`SCHED_NAME`,`CALENDAR_NAME`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Quartz 日历表';

CREATE TABLE `QRTZ_CRON_TRIGGERS` (
  `SCHED_NAME` varchar(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '调度器名称',
  `TRIGGER_NAME` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Trigger 名称',
  `TRIGGER_GROUP` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Trigger 组名',
  `CRON_EXPRESSION` varchar(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Cron 表达式',
  `TIME_ZONE_ID` varchar(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '时区 ID',
  PRIMARY KEY (`SCHED_NAME`,`TRIGGER_NAME`,`TRIGGER_GROUP`),
  CONSTRAINT `QRTZ_CRON_TRIGGERS_IBFK_1` FOREIGN KEY (`SCHED_NAME`, `TRIGGER_NAME`, `TRIGGER_GROUP`) REFERENCES `QRTZ_TRIGGERS` (`SCHED_NAME`, `TRIGGER_NAME`, `TRIGGER_GROUP`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Quartz Cron 触发器表';

CREATE TABLE `QRTZ_FIRED_TRIGGERS` (
  `SCHED_NAME` varchar(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '调度器名称',
  `ENTRY_ID` varchar(95) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '条目 ID（唯一标识）',
  `TRIGGER_NAME` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Trigger 名称',
  `TRIGGER_GROUP` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Trigger 组名',
  `INSTANCE_NAME` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '调度器实例名称',
  `FIRED_TIME` bigint NOT NULL COMMENT '触发时间（时间戳）',
  `SCHED_TIME` bigint NOT NULL COMMENT '计划执行时间（时间戳）',
  `PRIORITY` int NOT NULL COMMENT '优先级',
  `STATE` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '状态（ACQUIRED/EXECUTING/COMPLETE/BLOCKED/ERROR）',
  `JOB_NAME` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '关联的 Job 名称',
  `JOB_GROUP` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '关联的 Job 组名',
  `IS_NONCONCURRENT` varchar(1) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '是否非并发（Y/N）',
  `REQUESTS_RECOVERY` varchar(1) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '是否请求恢复（Y/N）',
  PRIMARY KEY (`SCHED_NAME`,`ENTRY_ID`),
  KEY `IDX_QRTZ_FT_TRIG_INST_NAME` (`SCHED_NAME`,`INSTANCE_NAME`),
  KEY `IDX_QRTZ_FT_INST_JOB_REQ_RCVRY` (`SCHED_NAME`,`INSTANCE_NAME`,`REQUESTS_RECOVERY`),
  KEY `IDX_QRTZ_FT_J_G` (`SCHED_NAME`,`JOB_NAME`,`JOB_GROUP`),
  KEY `IDX_QRTZ_FT_JG` (`SCHED_NAME`,`JOB_GROUP`),
  KEY `IDX_QRTZ_FT_T_G` (`SCHED_NAME`,`TRIGGER_NAME`,`TRIGGER_GROUP`),
  KEY `IDX_QRTZ_FT_TG` (`SCHED_NAME`,`TRIGGER_GROUP`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Quartz 正在执行的触发器表';

CREATE TABLE `QRTZ_JOB_DETAILS` (
  `SCHED_NAME` varchar(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '调度器名称',
  `JOB_NAME` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Job 名称',
  `JOB_GROUP` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Job 组名',
  `DESCRIPTION` varchar(250) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'Job 描述',
  `JOB_CLASS_NAME` varchar(250) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Job 实现类全限定名',
  `IS_DURABLE` varchar(1) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '是否持久化（Y/N）',
  `IS_NONCONCURRENT` varchar(1) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '是否非并发（Y/N）',
  `IS_UPDATE_DATA` varchar(1) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '是否更新数据（Y/N）',
  `REQUESTS_RECOVERY` varchar(1) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '是否请求恢复（Y/N）',
  `JOB_DATA` blob COMMENT 'Job 数据（BLOB）',
  PRIMARY KEY (`SCHED_NAME`,`JOB_NAME`,`JOB_GROUP`),
  KEY `IDX_QRTZ_J_REQ_RECOVERY` (`SCHED_NAME`,`REQUESTS_RECOVERY`),
  KEY `IDX_QRTZ_J_GRP` (`SCHED_NAME`,`JOB_GROUP`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Quartz Job 详情表';

CREATE TABLE `QRTZ_LOCKS` (
  `SCHED_NAME` varchar(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '调度器名称',
  `LOCK_NAME` varchar(40) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '锁名称',
  PRIMARY KEY (`SCHED_NAME`,`LOCK_NAME`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Quartz 锁表（集群模式）';

CREATE TABLE `QRTZ_PAUSED_TRIGGER_GRPS` (
  `SCHED_NAME` varchar(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '调度器名称',
  `TRIGGER_GROUP` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Trigger 组名',
  PRIMARY KEY (`SCHED_NAME`,`TRIGGER_GROUP`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Quartz 暂停的触发器组表';

CREATE TABLE `QRTZ_SCHEDULER_STATE` (
  `SCHED_NAME` varchar(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '调度器名称',
  `INSTANCE_NAME` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '调度器实例名称',
  `LAST_CHECKIN_TIME` bigint NOT NULL COMMENT '最后检查时间（时间戳）',
  `CHECKIN_INTERVAL` bigint NOT NULL COMMENT '检查间隔（毫秒）',
  PRIMARY KEY (`SCHED_NAME`,`INSTANCE_NAME`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Quartz 调度器状态表（集群模式）';

CREATE TABLE `QRTZ_SIMPLE_TRIGGERS` (
  `SCHED_NAME` varchar(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '调度器名称',
  `TRIGGER_NAME` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Trigger 名称',
  `TRIGGER_GROUP` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Trigger 组名',
  `REPEAT_COUNT` bigint NOT NULL COMMENT '重复次数（-1 表示无限）',
  `REPEAT_INTERVAL` bigint NOT NULL COMMENT '重复间隔（毫秒）',
  `TIMES_TRIGGERED` bigint NOT NULL COMMENT '已触发次数',
  PRIMARY KEY (`SCHED_NAME`,`TRIGGER_NAME`,`TRIGGER_GROUP`),
  CONSTRAINT `QRTZ_SIMPLE_TRIGGERS_IBFK_1` FOREIGN KEY (`SCHED_NAME`, `TRIGGER_NAME`, `TRIGGER_GROUP`) REFERENCES `QRTZ_TRIGGERS` (`SCHED_NAME`, `TRIGGER_NAME`, `TRIGGER_GROUP`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Quartz 简单触发器表';

CREATE TABLE `QRTZ_SIMPROP_TRIGGERS` (
  `SCHED_NAME` varchar(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '调度器名称',
  `TRIGGER_NAME` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Trigger 名称',
  `TRIGGER_GROUP` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Trigger 组名',
  `STR_PROP_1` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '字符串属性 1',
  `STR_PROP_2` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '字符串属性 2',
  `STR_PROP_3` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '字符串属性 3',
  `INT_PROP_1` int DEFAULT NULL COMMENT '整数属性 1',
  `INT_PROP_2` int DEFAULT NULL COMMENT '整数属性 2',
  `LONG_PROP_1` bigint DEFAULT NULL COMMENT '长整数属性 1',
  `LONG_PROP_2` bigint DEFAULT NULL COMMENT '长整数属性 2',
  `DEC_PROP_1` decimal(13,4) DEFAULT NULL COMMENT '小数属性 1',
  `DEC_PROP_2` decimal(13,4) DEFAULT NULL COMMENT '小数属性 2',
  `BOOL_PROP_1` varchar(1) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '布尔属性 1',
  `BOOL_PROP_2` varchar(1) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '布尔属性 2',
  PRIMARY KEY (`SCHED_NAME`,`TRIGGER_NAME`,`TRIGGER_GROUP`),
  CONSTRAINT `QRTZ_SIMPROP_TRIGGERS_IBFK_1` FOREIGN KEY (`SCHED_NAME`, `TRIGGER_NAME`, `TRIGGER_GROUP`) REFERENCES `QRTZ_TRIGGERS` (`SCHED_NAME`, `TRIGGER_NAME`, `TRIGGER_GROUP`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Quartz 属性触发器表';

CREATE TABLE `QRTZ_TRIGGERS` (
  `SCHED_NAME` varchar(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '调度器名称',
  `TRIGGER_NAME` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Trigger 名称',
  `TRIGGER_GROUP` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Trigger 组名',
  `JOB_NAME` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '关联的 Job 名称',
  `JOB_GROUP` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '关联的 Job 组名',
  `DESCRIPTION` varchar(250) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'Trigger 描述',
  `NEXT_FIRE_TIME` bigint DEFAULT NULL COMMENT '下次触发时间（时间戳）',
  `PREV_FIRE_TIME` bigint DEFAULT NULL COMMENT '上次触发时间（时间戳）',
  `PRIORITY` int DEFAULT NULL COMMENT '优先级',
  `TRIGGER_STATE` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Trigger 状态（WAITING/ACQUIRED/EXECUTING/COMPLETE/PAUSED/BLOCKED/ERROR/DELETED）',
  `TRIGGER_TYPE` varchar(8) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'Trigger 类型（CRON/SIMPLE/BLOB）',
  `START_TIME` bigint NOT NULL COMMENT '开始时间（时间戳）',
  `END_TIME` bigint DEFAULT NULL COMMENT '结束时间（时间戳）',
  `CALENDAR_NAME` varchar(190) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '关联的日历名称',
  `MISFIRE_INSTR` smallint DEFAULT NULL COMMENT 'Misfire 策略',
  `JOB_DATA` blob COMMENT 'Trigger 数据（BLOB）',
  PRIMARY KEY (`SCHED_NAME`,`TRIGGER_NAME`,`TRIGGER_GROUP`),
  KEY `IDX_QRTZ_T_J` (`SCHED_NAME`,`JOB_NAME`,`JOB_GROUP`),
  KEY `IDX_QRTZ_T_JG` (`SCHED_NAME`,`JOB_GROUP`),
  KEY `IDX_QRTZ_T_C` (`SCHED_NAME`,`CALENDAR_NAME`),
  KEY `IDX_QRTZ_T_G` (`SCHED_NAME`,`TRIGGER_GROUP`),
  KEY `IDX_QRTZ_T_STATE` (`SCHED_NAME`,`TRIGGER_STATE`),
  KEY `IDX_QRTZ_T_N_STATE` (`SCHED_NAME`,`TRIGGER_NAME`,`TRIGGER_GROUP`,`TRIGGER_STATE`),
  KEY `IDX_QRTZ_T_N_G_STATE` (`SCHED_NAME`,`TRIGGER_GROUP`,`TRIGGER_STATE`),
  KEY `IDX_QRTZ_T_NEXT_FIRE_TIME` (`SCHED_NAME`,`NEXT_FIRE_TIME`),
  KEY `IDX_QRTZ_T_NFT_ST` (`SCHED_NAME`,`TRIGGER_STATE`,`NEXT_FIRE_TIME`),
  KEY `IDX_QRTZ_T_NFT_MISFIRE` (`SCHED_NAME`,`MISFIRE_INSTR`,`NEXT_FIRE_TIME`),
  KEY `IDX_QRTZ_T_NFT_ST_MISFIRE` (`SCHED_NAME`,`MISFIRE_INSTR`,`NEXT_FIRE_TIME`,`TRIGGER_STATE`),
  KEY `IDX_QRTZ_T_NFT_ST_MISFIRE_GRP` (`SCHED_NAME`,`MISFIRE_INSTR`,`NEXT_FIRE_TIME`,`TRIGGER_GROUP`,`TRIGGER_STATE`),
  CONSTRAINT `QRTZ_TRIGGERS_IBFK_1` FOREIGN KEY (`SCHED_NAME`, `JOB_NAME`, `JOB_GROUP`) REFERENCES `QRTZ_JOB_DETAILS` (`SCHED_NAME`, `JOB_NAME`, `JOB_GROUP`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Quartz Trigger 表';

CREATE TABLE `resource_backup` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '资源ID',
  `name` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '资源名称',
  `path` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '资源路径（如 /api/user/add）',
  `method` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT 'HTTP方法（如GET、POST）',
  `type` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '资源类型（如MENU, BUTTON, API）',
  `parent_id` bigint DEFAULT NULL COMMENT '父资源ID，用于菜单树',
  `sort` int DEFAULT '0' COMMENT '排序号',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='资源表';

CREATE TABLE `resource_carrier_archive` (
  `carrier_namespace` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL,
  `carrier_id` bigint NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `resource_level` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL,
  `original_document` json NOT NULL,
  `proof_document` json NOT NULL,
  `reason` varchar(100) COLLATE utf8mb4_unicode_ci NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`carrier_namespace`,`carrier_id`),
  CONSTRAINT `ck_carrier_archive_namespace` CHECK ((`carrier_namespace` in (_utf8mb4'menu',_utf8mb4'ui_action',_utf8mb4'api_endpoint')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `resource_dependency_prune_receipt` (
  `migration_id` varchar(120) COLLATE utf8mb4_unicode_ci NOT NULL,
  `menu_id` bigint NOT NULL,
  `api_endpoint_id` bigint NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `resource_level` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL,
  `original_document` json NOT NULL,
  `proof_document` json NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`migration_id`,`menu_id`,`api_endpoint_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `resource_field_display` (
  `resource_type` varchar(100) NOT NULL,
  `field_key` varchar(100) NOT NULL,
  `display_name` varchar(200) NOT NULL,
  PRIMARY KEY (`resource_type`,`field_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Business field presentation only; does not grant field access';

CREATE TABLE `resource_lineage_repair_receipt` (
  `carrier_type` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL,
  `carrier_id` bigint NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `resource_level` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL,
  `original_document` json NOT NULL,
  `reason` varchar(160) COLLATE utf8mb4_unicode_ci NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`carrier_type`,`carrier_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `resource_operation_lock` (
  `scope_owner_id` bigint NOT NULL,
  `action` varchar(160) NOT NULL,
  PRIMARY KEY (`scope_owner_id`,`action`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `role` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '角色ID',
  `name` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '角色名称（用于显示，如“管理员”）\n',
  `description` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '角色描述说明\n',
  `risk_level` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'NORMAL' COMMENT 'LOW/NORMAL/HIGH/CRITICAL',
  `approval_mode` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'NONE' COMMENT 'NONE/ONE_STEP',
  `created_at` datetime DEFAULT NULL COMMENT '创建时间\n创建时间',
  `updated_at` datetime DEFAULT NULL COMMENT '更新时间\n更新时间',
  `code` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '角色标识\n',
  `enabled` tinyint(1) DEFAULT NULL COMMENT '是否启用',
  `builtin` tinyint(1) DEFAULT NULL COMMENT '是否内置角色（不可删除）\n',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID；PLATFORM 模板时为 NULL',
  `role_level` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL DEFAULT 'TENANT' COMMENT '模板层级：PLATFORM/TENANT',
  `definition_revision` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  UNIQUE KEY `name` (`name`),
  UNIQUE KEY `uk_role_tenant_code` (`tenant_id`,`code`),
  UNIQUE KEY `uk_role_tenant_name` (`tenant_id`,`name`),
  KEY `idx_role_tenant_id` (`tenant_id`),
  CONSTRAINT `fk_role_tenant` FOREIGN KEY (`tenant_id`) REFERENCES `tenant` (`id`),
  CONSTRAINT `chk_role_definition_revision` CHECK ((`definition_revision` > 0)),
  CONSTRAINT `chk_role_level_tenant` CHECK (((`role_level` <> _utf8mb4'PLATFORM') or (`tenant_id` is null))),
  CONSTRAINT `chk_role_level_tenant_id` CHECK (((`role_level` <> _utf8mb4'TENANT') or (`tenant_id` is not null)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='角色表';

CREATE TABLE `role_assignment` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `principal_type` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '主体类型：USER',
  `principal_id` bigint NOT NULL COMMENT '主体ID，第一阶段固定指向 user.id',
  `role_id` bigint NOT NULL COMMENT '角色模板ID',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID，PLATFORM 作用域下为空',
  `scope_type` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '授权作用域：PLATFORM/TENANT',
  `scope_id` bigint DEFAULT NULL COMMENT '作用域ID，TENANT 作用域下等于 tenant_id',
  `status` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE/DISABLED/EXPIRED',
  `start_time` datetime NOT NULL COMMENT '生效开始时间',
  `end_time` datetime DEFAULT NULL COMMENT '生效结束时间',
  `granted_by` bigint DEFAULT NULL COMMENT '授权人ID',
  `granted_at` datetime NOT NULL COMMENT '授权时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `normalized_tenant_id` bigint GENERATED ALWAYS AS (ifnull(`tenant_id`,0)) STORED COMMENT '用于唯一约束的归一化 tenant 键',
  `normalized_scope_id` bigint GENERATED ALWAYS AS (ifnull(`scope_id`,0)) STORED COMMENT '用于唯一约束的归一化 scope 键',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_role_assignment_scope` (`principal_type`,`principal_id`,`role_id`,`normalized_tenant_id`,`scope_type`,`normalized_scope_id`),
  KEY `idx_role_assignment_principal_active` (`principal_type`,`principal_id`,`status`,`start_time`,`end_time`),
  KEY `idx_role_assignment_role_scope` (`role_id`,`scope_type`,`tenant_id`),
  KEY `idx_role_assignment_tenant_scope` (`tenant_id`,`scope_type`,`status`),
  KEY `fk_role_assignment_user` (`principal_id`),
  KEY `idx_role_assignment_scope_subject` (`tenant_id`,`principal_type`,`principal_id`,`scope_type`,`scope_id`,`role_id`),
  CONSTRAINT `fk_role_assignment_role` FOREIGN KEY (`role_id`) REFERENCES `role` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_role_assignment_tenant` FOREIGN KEY (`tenant_id`) REFERENCES `tenant` (`id`),
  CONSTRAINT `fk_role_assignment_user` FOREIGN KEY (`principal_id`) REFERENCES `user` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_role_assignment_effective_time` CHECK (((`end_time` is null) or (`end_time` > `start_time`))),
  CONSTRAINT `chk_role_assignment_scope_platform` CHECK (((`scope_type` <> _utf8mb4'PLATFORM') or ((`tenant_id` is null) and (`scope_id` is null)))),
  CONSTRAINT `chk_role_assignment_scope_tenant` CHECK (((`scope_type` <> _utf8mb4'TENANT') or ((`tenant_id` is not null) and (`scope_id` = `tenant_id`)))),
  CONSTRAINT `chk_scope_rules` CHECK ((((`scope_type` = _utf8mb4'PLATFORM') and (`tenant_id` is null) and (`scope_id` is null)) or ((`scope_type` = _utf8mb4'TENANT') and (`tenant_id` is not null) and (`scope_id` = `tenant_id`)) or ((`scope_type` in (_utf8mb4'ORG',_utf8mb4'DEPT')) and (`tenant_id` is not null) and (`scope_id` is not null))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='角色授权关系表';

CREATE TABLE `role_cardinality` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID；平台约束记录为 tenant_id IS NULL',
  `role_id` bigint NOT NULL COMMENT '受基数限制的角色模板ID',
  `scope_type` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `max_assignments` int NOT NULL COMMENT '在给定作用域内允许的最大赋权数量，必须为正整数',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `normalized_tenant_id` bigint GENERATED ALWAYS AS (ifnull(`tenant_id`,0)) STORED COMMENT '归一化租户ID',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_role_cardinality` (`tenant_id`,`role_id`,`scope_type`),
  UNIQUE KEY `uk_role_cardinality_normalized_tenant` (`normalized_tenant_id`,`role_id`,`scope_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='角色基数限制表（Phase2 草案）';

CREATE TABLE `role_constraint_violation_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID；平台违例日志为 tenant_id IS NULL',
  `principal_type` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '授权主体类型（USER 等）',
  `principal_id` bigint DEFAULT NULL COMMENT '授权主体ID（如 user.id；role 级校验时可空）',
  `scope_type` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '作用域类型（TENANT/PLATFORM 等）',
  `scope_id` bigint DEFAULT NULL COMMENT '作用域ID（TENANT 时为 tenant_id 等）',
  `violation_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '违例类型（MUTEX/HIERARCHY/PREREQUISITE/CARDINALITY 等）',
  `violation_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '违例码（如 ROLE_CONFLICT_MUTEX）',
  `direct_role_ids` varchar(1024) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '直接授予角色ID列表（逗号分隔）',
  `effective_role_ids` varchar(1024) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '层级展开后的有效角色ID列表（逗号分隔）',
  `details` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci COMMENT '违例详情（JSON 字符串）',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_role_constraint_violation_log_tenant_created` (`tenant_id`,`created_at`),
  KEY `idx_role_constraint_violation_log_principal_created` (`principal_type`,`principal_id`,`created_at`),
  KEY `idx_role_constraint_violation_log_type_created` (`violation_type`,`created_at`),
  KEY `idx_role_constraint_violation_log_tenant_type_created` (`tenant_id`,`violation_type`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='RBAC3 角色约束违例审计（dry-run）';

CREATE TABLE `role_data_scope` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `tenant_id` bigint NOT NULL COMMENT '租户ID',
  `role_id` bigint NOT NULL COMMENT '角色ID（引用 role.id）',
  `module` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '业务模块标识：user, scheduling, dict, workflow 等',
  `scope_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'ALL/TENANT/ORG/ORG_AND_CHILD/DEPT/DEPT_AND_CHILD/SELF/CUSTOM',
  `access_type` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'READ' COMMENT '访问类型：READ 或 WRITE',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_rds_tenant_role_module_access` (`tenant_id`,`role_id`,`module`,`access_type`),
  KEY `idx_rds_tenant_module` (`tenant_id`,`module`),
  CONSTRAINT `chk_rds_access_type` CHECK ((`access_type` in (_utf8mb4'READ',_utf8mb4'WRITE'))),
  CONSTRAINT `chk_rds_scope_type` CHECK ((`scope_type` in (_utf8mb4'ALL',_utf8mb4'TENANT',_utf8mb4'ORG',_utf8mb4'ORG_AND_CHILD',_utf8mb4'DEPT',_utf8mb4'DEPT_AND_CHILD',_utf8mb4'SELF',_utf8mb4'CUSTOM')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='角色数据范围表（Phase4）';

CREATE TABLE `role_data_scope_item` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `role_data_scope_id` bigint NOT NULL COMMENT '所属数据范围规则ID（引用 role_data_scope.id）',
  `target_type` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '目标类型：ORG/DEPT/USER',
  `target_id` bigint NOT NULL COMMENT '目标实体ID（organization_unit.id 或 user.id）',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_rdsi_scope_target` (`role_data_scope_id`,`target_type`,`target_id`),
  KEY `idx_rdsi_target` (`target_type`,`target_id`),
  CONSTRAINT `chk_rdsi_target_type` CHECK ((`target_type` in (_utf8mb4'ORG',_utf8mb4'DEPT',_utf8mb4'USER')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='自定义数据范围明细表（Phase4）';

CREATE TABLE `role_hierarchy` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID；平台约束记录为 tenant_id IS NULL',
  `parent_role_id` bigint NOT NULL COMMENT '父角色模板ID（被继承方）',
  `child_role_id` bigint NOT NULL COMMENT '子角色模板ID（继承方，至少包含父角色全部权限）',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `normalized_tenant_id` bigint GENERATED ALWAYS AS (ifnull(`tenant_id`,0)) STORED COMMENT '归一化租户ID',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_role_hierarchy` (`tenant_id`,`parent_role_id`,`child_role_id`),
  UNIQUE KEY `uk_role_hierarchy_normalized_tenant` (`normalized_tenant_id`,`parent_role_id`,`child_role_id`),
  KEY `idx_role_hierarchy_tenant_child` (`tenant_id`,`child_role_id`,`parent_role_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='角色继承关系表（Phase2 草案，逻辑上要求 DAG）';

CREATE TABLE `role_mutex` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID；平台约束记录为 tenant_id IS NULL',
  `left_role_id` bigint NOT NULL COMMENT '互斥一端角色模板ID',
  `right_role_id` bigint NOT NULL COMMENT '互斥另一端角色模板ID',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `normalized_tenant_id` bigint GENERATED ALWAYS AS (ifnull(`tenant_id`,0)) STORED COMMENT '归一化租户ID',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_role_mutex` (`tenant_id`,`left_role_id`,`right_role_id`),
  UNIQUE KEY `uk_role_mutex_normalized_tenant` (`normalized_tenant_id`,`left_role_id`,`right_role_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='角色互斥关系表（Phase2 草案）';

CREATE TABLE `role_navigation_grant` (
  `role_id` bigint NOT NULL,
  `carrier_type` varchar(16) NOT NULL,
  `carrier_id` bigint NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `created_by` bigint DEFAULT NULL,
  PRIMARY KEY (`role_id`,`carrier_type`,`carrier_id`),
  KEY `idx_navigation_carrier` (`carrier_type`,`carrier_id`),
  CONSTRAINT `fk_navigation_grant_role` FOREIGN KEY (`role_id`) REFERENCES `role` (`id`) ON DELETE RESTRICT,
  CONSTRAINT `ck_navigation_carrier` CHECK ((`carrier_type` in (_utf8mb4'MENU',_utf8mb4'UI_ACTION')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `role_navigation_lineage_receipt` (
  `repair_id` varchar(96) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `role_id` bigint NOT NULL,
  `original_document` json NOT NULL,
  `replacement_document` json NOT NULL,
  `business_fingerprint` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `prior_revision` bigint NOT NULL,
  `result_revision` bigint NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`repair_id`,`role_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `role_navigation_receipt` (
  `command_id` char(36) NOT NULL,
  `role_id` bigint NOT NULL,
  `actor_id` bigint NOT NULL,
  `scope_owner_id` bigint DEFAULT NULL,
  `payload_hash` char(64) NOT NULL,
  `result_revision` bigint NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`command_id`),
  KEY `idx_navigation_receipt_role` (`role_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `role_navigation_revision` (
  `role_id` bigint NOT NULL,
  `revision` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`role_id`),
  CONSTRAINT `fk_navigation_revision_role` FOREIGN KEY (`role_id`) REFERENCES `role` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `role_permission` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `role_id` bigint NOT NULL COMMENT '角色ID',
  `permission_id` bigint NOT NULL COMMENT '权限ID',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID，NULL=平台模板',
  `created_by` bigint DEFAULT NULL COMMENT '创建人',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `normalized_tenant_id` bigint GENERATED ALWAYS AS (ifnull(`tenant_id`,0)) STORED COMMENT '归一化租户ID',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_role_permission_tenant` (`normalized_tenant_id`,`role_id`,`permission_id`),
  KEY `idx_role_permission_role_id` (`role_id`),
  KEY `idx_role_permission_permission_id` (`permission_id`),
  KEY `idx_role_permission_tenant_id` (`tenant_id`),
  KEY `idx_role_permission_tenant_role` (`tenant_id`,`role_id`),
  KEY `idx_role_permission_tenant_permission` (`tenant_id`,`permission_id`),
  CONSTRAINT `fk_role_permission_permission` FOREIGN KEY (`permission_id`) REFERENCES `permission` (`id`),
  CONSTRAINT `fk_role_permission_role` FOREIGN KEY (`role_id`) REFERENCES `role` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='角色-权限关系表';

CREATE TABLE `role_prerequisite` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID；平台约束记录为 tenant_id IS NULL',
  `role_id` bigint NOT NULL COMMENT '目标角色模板ID',
  `required_role_id` bigint NOT NULL COMMENT '先决条件角色模板ID',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `normalized_tenant_id` bigint GENERATED ALWAYS AS (ifnull(`tenant_id`,0)) STORED COMMENT '归一化租户ID',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_role_prerequisite` (`tenant_id`,`role_id`,`required_role_id`),
  UNIQUE KEY `uk_role_prerequisite_normalized_tenant` (`normalized_tenant_id`,`role_id`,`required_role_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='角色先决条件关系表（Phase2 草案）';

CREATE TABLE `runtime_version_signal` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `version_domain` varchar(64) NOT NULL COMMENT '版本域，例如 MENU_CONFIG',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID，NULL=平台/全局',
  `normalized_tenant_id` bigint GENERATED ALWAYS AS (ifnull(`tenant_id`,0)) STORED COMMENT '归一化租户键，避免 MySQL UNIQUE NULL 语义松散',
  `scope_type` varchar(32) NOT NULL DEFAULT 'TENANT' COMMENT '作用域类型：PLATFORM/TENANT/ORG/DEPT 等',
  `scope_id` bigint DEFAULT NULL COMMENT '作用域ID，平台作用域为空',
  `normalized_scope_id` bigint GENERATED ALWAYS AS (ifnull(`scope_id`,0)) STORED COMMENT '归一化作用域键，避免 MySQL UNIQUE NULL 语义松散',
  `version_value` varchar(128) NOT NULL COMMENT '当前版本值',
  `version_seq` bigint NOT NULL DEFAULT '1' COMMENT '单调递增版本序号',
  `reason` varchar(128) DEFAULT NULL COMMENT '最近一次初始化或 bump 原因',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` bigint DEFAULT NULL,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `updated_by` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_runtime_version_scope` (`version_domain`,`normalized_tenant_id`,`scope_type`,`normalized_scope_id`),
  KEY `idx_runtime_version_updated_at` (`updated_at`),
  KEY `idx_runtime_version_tenant_scope` (`normalized_tenant_id`,`scope_type`,`normalized_scope_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='运行态版本信号存储';

CREATE TABLE `scheduling_audit` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID；平台调度记录为 NULL',
  `object_type` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '对象类型，如 dag/task/task_instance/task_history',
  `object_id` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '对象ID或业务标识',
  `action` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '操作类型：CREATE/UPDATE/DELETE/TRIGGER/RETRY/CANCEL/ACTIVATE',
  `performed_by` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '执行者',
  `detail` json DEFAULT NULL COMMENT '操作详情或快照',
  `created_at` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '操作时间',
  PRIMARY KEY (`id`),
  KEY `idx_scheduling_audit_object` (`object_type`,`object_id`),
  KEY `idx_scheduling_audit_action` (`action`),
  KEY `idx_scheduling_audit_created_at` (`created_at`),
  KEY `idx_scheduling_audit_tenant_created` (`tenant_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='审计表（无外键）';

CREATE TABLE `scheduling_chain` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT 'DAG 主键ID',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID；平台调度记录为 NULL',
  `code` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'DAG 编码（租户内唯一）',
  `name` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'DAG 名称',
  `description` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci COMMENT 'DAG 描述',
  `enabled` tinyint(1) DEFAULT '1' COMMENT '是否启用该 DAG（1=启用）',
  `created_by` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '创建者',
  `created_at` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间（UTC）',
  `updated_at` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间（UTC）',
  `cron_expression` varchar(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'Cron 表达式，用于定时触发 DAG（与 Quartz 同步，重启时从本表恢复）',
  `cron_timezone` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'Cron 时区（如 Asia/Shanghai），为空则使用系统默认时区',
  `runtime_tenant_key` bigint GENERATED ALWAYS AS (coalesce(`tenant_id`,0)) STORED COMMENT '运行边界键：平台=0，租户=tenant_id',
  `execution_strategy` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'NEW',
  `misfire_strategy` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'DO_NOTHING',
  `failure_schedule_strategy` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'CONTINUE',
  `chain_params` json DEFAULT NULL,
  `parameter_strategy` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'MERGE',
  `batch_date_offset` int NOT NULL DEFAULT '0',
  `fixed_rate_seconds` int DEFAULT NULL,
  `revision` bigint NOT NULL DEFAULT '0',
  `execution_authority_until` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_scheduling_chain_tenant_code` (`tenant_id`,`code`),
  UNIQUE KEY `uk_scheduling_chain_runtime_code` (`runtime_tenant_key`,`code`),
  KEY `idx_scheduling_chain_enabled` (`enabled`),
  KEY `idx_scheduling_chain_created_at` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='DAG 表：流程元数据（无外键）';

CREATE TABLE `scheduling_chain_command` (
  `owner_key` bigint NOT NULL,
  `actor_id` bigint NOT NULL,
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `request_digest` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `action_code` varchar(128) NOT NULL,
  `target_id` bigint DEFAULT NULL,
  `result_id` bigint DEFAULT NULL,
  `result_revision` bigint DEFAULT NULL,
  `before_document` json DEFAULT NULL,
  `after_document` json DEFAULT NULL,
  `policy_epoch` bigint DEFAULT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`owner_key`,`actor_id`,`command_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `scheduling_chain_edge` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `chain_version_id` bigint NOT NULL COMMENT '引用 scheduling_dag_version.id',
  `from_node_code` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '上游节点编码',
  `to_node_code` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '下游节点编码',
  `condition` json DEFAULT NULL COMMENT '可选条件表达式 JSON',
  `created_at` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID；平台调度记录为 NULL',
  `edge_type` varchar(8) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'TASK',
  PRIMARY KEY (`id`),
  KEY `idx_scheduling_chain_edge_version` (`chain_version_id`),
  KEY `idx_scheduling_chain_edge_from` (`from_node_code`),
  KEY `idx_scheduling_chain_edge_to` (`to_node_code`),
  KEY `idx_scheduling_chain_edge_version_from_to` (`chain_version_id`,`from_node_code`,`to_node_code`),
  KEY `idx_scheduling_chain_edge_tenant_version_from_to` (`tenant_id`,`chain_version_id`,`from_node_code`,`to_node_code`),
  CONSTRAINT `ck_chain_edge_kind` CHECK ((((`edge_type` = _utf8mb4'TASK') and (`from_node_code` not in (_utf8mb4'__chain_start__',_utf8mb4'__chain_end__')) and (`to_node_code` not in (_utf8mb4'__chain_start__',_utf8mb4'__chain_end__'))) or ((`edge_type` = _utf8mb4'CONTROL') and ((`from_node_code` = _utf8mb4'__chain_start__') or (`to_node_code` = _utf8mb4'__chain_end__')))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='DAG 边表：版本级依赖关系（无外键）';

CREATE TABLE `scheduling_chain_node` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '节点主键ID',
  `chain_version_id` bigint NOT NULL COMMENT '引用 scheduling_dag_version.id（由业务保证一致性）',
  `node_code` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '版本内唯一的节点编码（用于 edges 引用）',
  `task_id` bigint DEFAULT NULL,
  `name` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '节点显示名称',
  `override_params` json DEFAULT NULL COMMENT '节点覆盖的参数（优先级高于 task.params）',
  `timeout_sec` int DEFAULT NULL COMMENT '节点级超时（秒）',
  `max_retry` int DEFAULT NULL COMMENT '节点级最大重试',
  `parallel_group` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '并行组标识（同组可并行）',
  `meta` json DEFAULT NULL COMMENT '扩展字段，供 UI 或插件存放自定义信息',
  `created_at` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID；平台调度记录为 NULL',
  `node_type` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'TASK',
  `child_version_id` bigint DEFAULT NULL,
  `control_config` json DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_scheduling_chain_task_version_node` (`chain_version_id`,`node_code`),
  KEY `idx_scheduling_chain_task_task` (`task_id`),
  KEY `idx_scheduling_chain_task_chain_version` (`chain_version_id`),
  KEY `idx_scheduling_chain_task_tenant_version_node` (`tenant_id`,`chain_version_id`,`node_code`),
  CONSTRAINT `fk_chain_node_task_reference` FOREIGN KEY (`task_id`) REFERENCES `scheduling_task` (`id`),
  CONSTRAINT `ck_chain_node_kind` CHECK ((((`node_type` = _utf8mb4'TASK') and (`task_id` is not null) and (`child_version_id` is null) and (`node_code` not in (_utf8mb4'__chain_start__',_utf8mb4'__chain_end__'))) or ((`node_type` = _utf8mb4'SUBCHAIN') and (`task_id` is null) and (`child_version_id` is not null) and (`node_code` not in (_utf8mb4'__chain_start__',_utf8mb4'__chain_end__'))) or ((`node_type` in (_utf8mb4'GATEWAY',_utf8mb4'JOIN')) and (`task_id` is null) and (`child_version_id` is null) and (`node_code` not in (_utf8mb4'__chain_start__',_utf8mb4'__chain_end__'))) or ((`node_type` = _utf8mb4'START') and (`task_id` is null) and (`node_code` = _utf8mb4'__chain_start__')) or ((`node_type` = _utf8mb4'END') and (`task_id` is null) and (`node_code` = _utf8mb4'__chain_end__'))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='DAG 节点表：版本化节点定义（无外键）';

CREATE TABLE `scheduling_chain_reconcile` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `chain_id` bigint NOT NULL,
  `definition_revision` bigint NOT NULL,
  `status` varchar(16) NOT NULL DEFAULT 'PENDING',
  `attempts` int NOT NULL DEFAULT '0',
  `next_attempt_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `applied_at` datetime(6) DEFAULT NULL,
  `last_error` varchar(64) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  KEY `ix_chain_reconcile_due` (`status`,`next_attempt_at`,`id`),
  KEY `ix_chain_reconcile_target` (`chain_id`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `scheduling_chain_run` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID，自增',
  `chain_id` bigint NOT NULL COMMENT '引用 scheduling_dag.id',
  `chain_version_id` bigint DEFAULT NULL COMMENT '引用当时使用的 scheduling_dag_version.id',
  `run_no` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '外部可见的 run 编号（幂等用）',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID；平台调度记录为 NULL',
  `trigger_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT 'MANUAL' COMMENT '触发类型：MANUAL / SCHEDULE / RETRY',
  `triggered_by` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '触发人或触发器标识',
  `status` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT 'SCHEDULED' COMMENT 'SCHEDULED/RUNNING/SUCCESS/FAILED/CANCELLED/PARTIAL_FAILED',
  `start_time` datetime DEFAULT NULL COMMENT '实际开始时间',
  `end_time` datetime DEFAULT NULL COMMENT '结束时间',
  `metrics` json DEFAULT NULL COMMENT '聚合指标（可选）',
  `created_at` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `lock_version` bigint NOT NULL DEFAULT '0',
  `failure_schedule_handled` tinyint(1) NOT NULL DEFAULT '0',
  `chain_params_snapshot` json DEFAULT NULL,
  `failure_schedule_strategy_snapshot` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'CONTINUE',
  `batch_date` date DEFAULT NULL,
  `parent_instance_id` bigint DEFAULT NULL,
  `authorization_parent_id` char(36) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `authorization_subject_id` bigint DEFAULT NULL,
  `control_state_revision` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_scheduling_chain_run_run_no` (`run_no`),
  KEY `idx_scheduling_chain_run_chain` (`chain_id`),
  KEY `idx_scheduling_chain_run_status` (`status`),
  KEY `idx_scheduling_chain_run_chain_status` (`chain_id`,`status`),
  KEY `idx_scheduling_chain_run_created_at` (`created_at`),
  KEY `idx_scheduling_chain_run_tenant_chain_status_created` (`tenant_id`,`chain_id`,`status`,`created_at`),
  KEY `idx_chain_run_parent` (`parent_instance_id`),
  CONSTRAINT `fk_chain_run_root` FOREIGN KEY (`chain_id`) REFERENCES `scheduling_chain` (`id`),
  CONSTRAINT `ck_scheduling_control_state_revision` CHECK ((`control_state_revision` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='DAG 运行实例表：记录每次 DAG 触发与运行（无外键）';

CREATE TABLE `scheduling_chain_schedule_authorization` (
  `chain_id` bigint NOT NULL,
  `version_id` bigint NOT NULL,
  `subject_id` bigint NOT NULL,
  `delegation_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  PRIMARY KEY (`chain_id`),
  KEY `version_id` (`version_id`),
  CONSTRAINT `scheduling_chain_schedule_authorization_ibfk_1` FOREIGN KEY (`chain_id`) REFERENCES `scheduling_chain` (`id`),
  CONSTRAINT `scheduling_chain_schedule_authorization_ibfk_2` FOREIGN KEY (`version_id`) REFERENCES `scheduling_chain_version` (`id`),
  CONSTRAINT `ck_scheduling_chain_schedule_subject` CHECK ((`subject_id` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `scheduling_chain_version` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '版本ID，自增',
  `chain_id` bigint NOT NULL COMMENT '引用 scheduling_dag.id（应用层保证存在）',
  `version_no` int NOT NULL DEFAULT '1' COMMENT '版本号，递增',
  `status` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT 'DRAFT' COMMENT 'DRAFT/ACTIVE/ARCHIVED',
  `definition` json DEFAULT NULL COMMENT 'JSON：包含 nodes/edges/metadata，便于回滚与预览',
  `created_by` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '版本创建者',
  `created_at` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间（UTC）',
  `activated_at` datetime DEFAULT NULL COMMENT '激活时间（若 status=ACTIVE）',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID；平台调度记录为 NULL',
  `lock_version` bigint NOT NULL DEFAULT '0',
  `active_chain_id` bigint GENERATED ALWAYS AS ((case when (`status` = _utf8mb4'ACTIVE') then `chain_id` else NULL end)) STORED,
  `published_body_revision` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_scheduling_chain_version_chain_version` (`chain_id`,`version_no`),
  UNIQUE KEY `uk_scheduling_chain_version_active_chain` (`active_chain_id`),
  KEY `idx_scheduling_chain_version_chain` (`chain_id`),
  KEY `idx_scheduling_chain_version_status` (`status`),
  KEY `idx_scheduling_chain_version_chain_status` (`chain_id`,`status`),
  KEY `idx_scheduling_chain_version_tenant_chain` (`tenant_id`,`chain_id`),
  CONSTRAINT `fk_chain_version_root` FOREIGN KEY (`chain_id`) REFERENCES `scheduling_chain` (`id`),
  CONSTRAINT `ck_chain_published_body_revision` CHECK (((`published_body_revision` is null) or (`published_body_revision` >= 0)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='DAG 版本表：用于版本化 DAG 定义（无外键）';

CREATE TABLE `scheduling_chain_version_command` (
  `owner_key` bigint NOT NULL,
  `actor_id` bigint NOT NULL,
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `request_digest` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `action_code` varchar(128) NOT NULL,
  `chain_id` bigint NOT NULL,
  `target_id` bigint DEFAULT NULL,
  `result_id` bigint DEFAULT NULL,
  `result_revision` bigint DEFAULT NULL,
  `result_chain_revision` bigint DEFAULT NULL,
  `proof_document` json DEFAULT NULL,
  `policy_epoch` bigint DEFAULT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`owner_key`,`actor_id`,`command_id`),
  KEY `ix_chain_version_command_target` (`chain_id`,`target_id`),
  CONSTRAINT `ck_chain_version_command_owner` CHECK (((`owner_key` >= 0) and (`actor_id` > 0)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `scheduling_chain_viewport` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` bigint DEFAULT NULL,
  `scope_key` bigint GENERATED ALWAYS AS (coalesce(`tenant_id`,0)) STORED,
  `user_id` varchar(128) NOT NULL,
  `chain_version_id` bigint NOT NULL,
  `viewport` json NOT NULL,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `revision` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_chain_viewport_owner` (`scope_key`,`user_id`,`chain_version_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `scheduling_chain_viewport_command` (
  `owner_key` bigint NOT NULL,
  `actor_id` bigint NOT NULL,
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `request_digest` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `chain_id` bigint NOT NULL,
  `version_id` bigint NOT NULL,
  `before_id` bigint DEFAULT NULL,
  `before_viewport` json DEFAULT NULL,
  `before_revision` bigint DEFAULT NULL,
  `after_id` bigint DEFAULT NULL,
  `after_viewport` json DEFAULT NULL,
  `result_revision` bigint DEFAULT NULL,
  `version_revision` bigint DEFAULT NULL,
  `policy_epoch` bigint DEFAULT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`owner_key`,`actor_id`,`command_id`),
  CONSTRAINT `ck_chain_viewport_command_owner` CHECK (((`owner_key` >= 0) and (`actor_id` > 0)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `scheduling_control_cleanup_diagnostic` (
  `instance_id` bigint NOT NULL,
  `parent_state_revision` bigint NOT NULL,
  `parent_run_id` bigint NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `parent_status` varchar(32) NOT NULL,
  `child_run_id` bigint NOT NULL,
  `state` varchar(16) NOT NULL DEFAULT 'READY',
  `reason` varchar(64) DEFAULT NULL,
  `revision` bigint NOT NULL DEFAULT '0',
  `attempts` int NOT NULL DEFAULT '0',
  `next_at` datetime(6) DEFAULT NULL,
  `first_failure_at` datetime(6) DEFAULT NULL,
  `last_failure_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`instance_id`,`parent_state_revision`),
  KEY `idx_control_cleanup_run` (`parent_run_id`,`parent_state_revision`,`state`,`next_at`),
  CONSTRAINT `ck_control_cleanup_parent_status` CHECK ((`parent_status` in (_utf8mb4'CANCELLED',_utf8mb4'FAILED',_utf8mb4'PARTIAL_FAILED',_utf8mb4'SUCCESS'))),
  CONSTRAINT `ck_control_cleanup_revision` CHECK (((`parent_state_revision` >= 0) and (`revision` >= 0) and (`attempts` >= 0))),
  CONSTRAINT `ck_control_cleanup_state` CHECK ((`state` in (_utf8mb4'READY',_utf8mb4'RETRY',_utf8mb4'BLOCKED',_utf8mb4'DONE')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `scheduling_cover_batch` (
  `id` char(36) NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `origin_instance_id` bigint NOT NULL,
  `subject_id` bigint NOT NULL,
  `parent_delegation_id` char(36) NOT NULL,
  `target_count` int NOT NULL,
  `phase` varchar(24) NOT NULL DEFAULT 'DRAFT',
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_cover_origin` (`origin_instance_id`),
  KEY `idx_cover_pending` (`phase`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `scheduling_cover_target` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` bigint DEFAULT NULL,
  `batch_id` char(36) NOT NULL,
  `origin_instance_id` bigint NOT NULL,
  `target_instance_id` bigint NOT NULL,
  `subject_id` bigint NOT NULL,
  `original_target_subject_id` bigint NOT NULL,
  `original_target_delegate_id` char(36) NOT NULL,
  `task_id` bigint NOT NULL,
  `attempt_no` int NOT NULL,
  `target_revision` bigint NOT NULL,
  `target_input_hash` char(64) NOT NULL,
  `target_lease_epoch` bigint NOT NULL,
  `target_physical_epoch` bigint NOT NULL,
  `target_lease_identity_hash` char(64) NOT NULL,
  `original_state` varchar(24) NOT NULL,
  `target_state` varchar(24) NOT NULL DEFAULT 'CANCELLED',
  `authorization_delegation_id` char(36) DEFAULT NULL,
  `handler_control_id` bigint DEFAULT NULL,
  `phase` varchar(24) NOT NULL DEFAULT 'DRAFT',
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_cover_batch_target` (`batch_id`,`target_instance_id`),
  KEY `idx_cover_target_phase` (`phase`,`id`),
  KEY `idx_cover_target_latest` (`target_instance_id`,`tenant_id`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `scheduling_execution_lease` (
  `instance_id` bigint NOT NULL,
  `delegation_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `workload_principal` varchar(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `worker_id` varchar(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `epoch` bigint NOT NULL,
  `valid_until_micros` bigint NOT NULL,
  `input_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  PRIMARY KEY (`instance_id`),
  CONSTRAINT `fk_scheduling_execution_lease_instance` FOREIGN KEY (`instance_id`) REFERENCES `scheduling_task_instance` (`id`),
  CONSTRAINT `ck_scheduling_execution_lease_epoch` CHECK ((`epoch` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `scheduling_execution_log` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` bigint DEFAULT NULL,
  `instance_id` bigint NOT NULL,
  `attempt_no` int NOT NULL,
  `event_code` varchar(40) NOT NULL,
  `message` text NOT NULL,
  `trace_id` varchar(64) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  KEY `idx_execution_log_scope_cursor` (`tenant_id`,`instance_id`,`attempt_no`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `scheduling_handler_control` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` bigint DEFAULT NULL,
  `scope_id` bigint GENERATED ALWAYS AS (coalesce(`tenant_id`,0)) STORED,
  `command_id` varchar(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `instance_id` bigint NOT NULL,
  `attempt_no` int NOT NULL,
  `execution_epoch` bigint NOT NULL,
  `expected_version` bigint NOT NULL,
  `action` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `phase` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `checkpoint_json` json DEFAULT NULL,
  `confirmation_reference` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `reason` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `actor` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `deadline` datetime(6) NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  `subject_id` bigint DEFAULT NULL,
  `original_state` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `target_state` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `input_binding_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `authorization_delegation_id` char(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `cover_target_id` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_handler_control_command` (`scope_id`,`command_id`),
  KEY `idx_handler_control_instance` (`tenant_id`,`instance_id`,`id`),
  KEY `idx_handler_control_pending` (`phase`,`id`),
  KEY `idx_handler_control_original_delegate` (`authorization_delegation_id`),
  KEY `idx_handler_cover_target` (`cover_target_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='任务执行控制命令账本，受理不等于停止';

CREATE TABLE `scheduling_handler_execution` (
  `instance_id` bigint NOT NULL,
  `attempt_no` int NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `handler_id` varchar(255) NOT NULL,
  `callback_hash` varchar(64) NOT NULL,
  `phase` varchar(32) NOT NULL,
  `remote_id` varchar(512) DEFAULT NULL,
  `result_json` json DEFAULT NULL,
  `error_code` varchar(128) DEFAULT NULL,
  `local_exited` tinyint(1) NOT NULL DEFAULT '0',
  `consumed` tinyint(1) NOT NULL DEFAULT '0',
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `execution_epoch` bigint NOT NULL DEFAULT '1' COMMENT '物理执行段，独立于失败尝试',
  `invocation_context` json DEFAULT NULL COMMENT '平台上下文快照，不包含回调凭证',
  `invocation_params` json DEFAULT NULL COMMENT '业务输入快照',
  `input_digest` varchar(64) DEFAULT NULL COMMENT '输入快照SHA256',
  `authorization_lease` json DEFAULT NULL,
  `reconcile_state` varchar(16) NOT NULL DEFAULT 'READY',
  `reconcile_reason` varchar(80) DEFAULT NULL,
  `reconcile_attempts` int NOT NULL DEFAULT '0',
  `reconcile_next_at` datetime(6) DEFAULT NULL,
  `reconcile_first_failure_at` datetime(6) DEFAULT NULL,
  `reconcile_last_failure_at` datetime(6) DEFAULT NULL,
  `reconcile_revision` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`instance_id`,`attempt_no`),
  KEY `idx_handler_pending` (`consumed`,`local_exited`,`updated_at`),
  KEY `idx_handler_scope` (`tenant_id`,`instance_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `scheduling_handler_result_disposition` (
  `control_id` bigint NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `scope_id` bigint GENERATED ALWAYS AS (coalesce(`tenant_id`,0)) STORED,
  `instance_id` bigint NOT NULL,
  `attempt_no` int NOT NULL,
  `execution_epoch` bigint NOT NULL,
  `request_digest` char(64) COLLATE utf8mb4_general_ci NOT NULL,
  `result_digest` char(64) COLLATE utf8mb4_general_ci NOT NULL,
  `receipt_document` longtext COLLATE utf8mb4_general_ci NOT NULL,
  `receipt_sha256` char(64) COLLATE utf8mb4_general_ci NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`control_id`),
  UNIQUE KEY `uk_handler_result_disposition` (`scope_id`,`instance_id`,`attempt_no`,`execution_epoch`),
  CONSTRAINT `fk_handler_result_disposition_control` FOREIGN KEY (`control_id`) REFERENCES `scheduling_handler_control` (`id`),
  CONSTRAINT `ck_handler_result_disposition_document` CHECK (json_valid(`receipt_document`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='Immutable result discard receipt; never evidence of physical exit or result acceptance';

CREATE TABLE `scheduling_route_stat` (
  `task_id` bigint NOT NULL,
  `worker_id` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `dispatch_count` bigint NOT NULL DEFAULT '0',
  `last_dispatch_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`task_id`,`worker_id`),
  CONSTRAINT `fk_route_stat_task` FOREIGN KEY (`task_id`) REFERENCES `scheduling_task` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `scheduling_run_control` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '控制账本ID',
  `tenant_id` bigint DEFAULT NULL COMMENT '作用域，NULL为平台',
  `scope_id` bigint GENERATED ALWAYS AS (coalesce(`tenant_id`,0)) STORED COMMENT '平台唯一约束作用域',
  `chain_run_id` bigint NOT NULL COMMENT '目标运行',
  `command_id` varchar(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '请求幂等标识',
  `action` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'PAUSE或RESUME',
  `phase` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'PAUSING或PAUSED或RESUMED',
  `reason` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '操作原因',
  `actor` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '操作身份',
  `create_time` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '受理时间',
  `update_time` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6) COMMENT '确认时间',
  `actor_user_id` bigint DEFAULT NULL,
  `expected_version` bigint DEFAULT NULL,
  `request_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_run_control_scope_command` (`scope_id`,`command_id`),
  KEY `idx_run_control_tenant_run` (`tenant_id`,`chain_run_id`,`id`),
  KEY `idx_run_control_phase` (`phase`,`id`),
  CONSTRAINT `chk_run_control_authority` CHECK ((((`actor_user_id` is null) and (`expected_version` is null) and (`request_sha256` is null)) or ((`actor_user_id` > 0) and (`expected_version` >= 0) and (`request_sha256` is not null) and (`actor_user_id` is not null) and (`expected_version` is not null))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='任务链运行排空控制账本';

CREATE TABLE `scheduling_runtime_command` (
  `scope_type` varchar(16) NOT NULL,
  `scope_id` bigint NOT NULL,
  `subject_id` bigint NOT NULL,
  `command_id` char(36) NOT NULL,
  `operation` varchar(32) NOT NULL,
  `resource_id` bigint NOT NULL,
  `input_hash` char(64) NOT NULL,
  `delegation_id` char(36) NOT NULL,
  `claims_document` json NOT NULL,
  `result_document` json NOT NULL,
  `committed_at` datetime(6) NOT NULL,
  PRIMARY KEY (`scope_type`,`scope_id`,`subject_id`,`command_id`),
  CONSTRAINT `scheduling_runtime_command_chk_1` CHECK ((((`scope_type` = _utf8mb4'PLATFORM') and (`scope_id` = 0)) or ((`scope_type` = _utf8mb4'TENANT') and (`scope_id` > 0))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `scheduling_runtime_node` (
  `application_id` varchar(64) NOT NULL,
  `worker_id` varchar(128) DEFAULT NULL,
  `snapshot` json NOT NULL,
  `heartbeat_at` datetime(6) NOT NULL,
  PRIMARY KEY (`application_id`),
  KEY `idx_runtime_heartbeat` (`heartbeat_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `scheduling_task` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID，自增',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID；平台调度记录为 NULL',
  `type_id` bigint DEFAULT NULL,
  `code` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '业务编码（租户范围内可唯一标识）',
  `name` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '任务名称，用于展示',
  `description` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci COMMENT '任务描述，说明职责、注意事项',
  `params` json DEFAULT NULL COMMENT '默认参数模板（可以被 DAG 覆盖）',
  `timeout_sec` int DEFAULT NULL COMMENT '任务超时时间（秒），若为空使用 task_type.default_timeout_sec',
  `max_retry` int DEFAULT '0' COMMENT '最大重试次数，优先使用本字段，若为 0 则使用 task_type.default_max_retry',
  `retry_policy` json DEFAULT NULL COMMENT '重试策略（JSON），例如 { "strategy":"fixed","interval_sec":60 }',
  `concurrency_policy` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT 'PARALLEL' COMMENT '并发策略：PARALLEL/SEQUENTIAL/SINGLETON/KEYED',
  `enabled` tinyint(1) DEFAULT '1' COMMENT '是否启用该任务定义',
  `created_by` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '创建者',
  `created_at` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间（UTC）',
  `updated_at` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间（UTC）',
  `runtime_tenant_key` bigint GENERATED ALWAYS AS (coalesce(`tenant_id`,0)) STORED COMMENT '运行边界键：平台=0，租户=tenant_id',
  `executor` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `param_schema` json DEFAULT NULL,
  `owner` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '业务负责人，不参与授权',
  `block_strategy` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'WAIT',
  `route_strategy` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'FIRST',
  `schedule_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'CRON' COMMENT '任务调度类型',
  `schedule_config` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT 'Cron或固定间隔秒',
  `schedule_timezone` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'Asia/Shanghai' COMMENT 'Cron时区',
  `misfire_strategy` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'DO_NOTHING' COMMENT '过期策略',
  `next_trigger_at` datetime DEFAULT NULL COMMENT '下次计划派发时间',
  `auto_schedule_enabled` tinyint(1) NOT NULL DEFAULT '0' COMMENT '仅控制自动调度，不影响手动或任务链触发',
  `revision` bigint NOT NULL DEFAULT '0',
  `execution_authority_until` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_scheduling_task_tenant_code` (`tenant_id`,`code`),
  UNIQUE KEY `uk_scheduling_task_runtime_code` (`runtime_tenant_key`,`code`),
  KEY `idx_scheduling_task_type_id` (`type_id`),
  KEY `idx_scheduling_task_enabled` (`enabled`),
  KEY `idx_scheduling_task_created_at` (`created_at`),
  KEY `idx_task_schedule_due` (`enabled`,`next_trigger_at`,`tenant_id`),
  CONSTRAINT `fk_scheduling_task_type_reference` FOREIGN KEY (`type_id`) REFERENCES `scheduling_task_type` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='任务定义表：参数化的任务实例模板（无外键）';

CREATE TABLE `scheduling_task_command` (
  `owner_key` bigint NOT NULL,
  `actor_id` bigint NOT NULL,
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `request_digest` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `action_code` varchar(128) NOT NULL,
  `target_id` bigint DEFAULT NULL,
  `result_id` bigint DEFAULT NULL,
  `result_revision` bigint DEFAULT NULL,
  `before_document` json DEFAULT NULL,
  `after_document` json DEFAULT NULL,
  `policy_epoch` bigint DEFAULT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`owner_key`,`actor_id`,`command_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `scheduling_task_history` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '历史ID，自增，不可修改',
  `task_instance_id` bigint DEFAULT NULL COMMENT '来源 scheduling_task_instance.id',
  `chain_run_id` bigint DEFAULT NULL COMMENT '所属 scheduling_dag_run.id',
  `chain_id` bigint DEFAULT NULL COMMENT '所属 scheduling_dag.id',
  `node_code` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '节点编码',
  `task_id` bigint DEFAULT NULL COMMENT '任务 ID',
  `attempt_no` int DEFAULT '1' COMMENT '执行尝试序号',
  `status` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/SUCCESS/FAILED/SKIPPED',
  `start_time` datetime DEFAULT NULL COMMENT '开始时间',
  `end_time` datetime DEFAULT NULL COMMENT '结束时间',
  `duration_ms` bigint DEFAULT NULL COMMENT '耗时毫秒',
  `params` json DEFAULT NULL COMMENT '执行参数快照',
  `result` json DEFAULT NULL COMMENT '执行结果快照',
  `error_message` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci COMMENT '错误摘要',
  `stack_trace` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci COMMENT '完整堆栈',
  `log_path` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '日志存放路径',
  `worker_id` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '执行 worker 标识',
  `created_at` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '记录时间',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID；平台调度记录为 NULL',
  PRIMARY KEY (`id`),
  KEY `idx_scheduling_task_history_task` (`task_id`),
  KEY `idx_scheduling_task_history_chainrun` (`chain_run_id`),
  KEY `idx_scheduling_task_history_status` (`status`),
  KEY `idx_scheduling_task_history_task_instance` (`task_instance_id`),
  KEY `idx_scheduling_task_history_created_at` (`created_at`),
  KEY `idx_scheduling_task_history_tenant_chainrun_created` (`tenant_id`,`chain_run_id`,`created_at`),
  CONSTRAINT `fk_task_history_task_reference` FOREIGN KEY (`task_id`) REFERENCES `scheduling_task` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='任务执行历史表（无外键）';

CREATE TABLE `scheduling_task_instance` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '实例ID，自增',
  `chain_run_id` bigint DEFAULT NULL COMMENT '所属 scheduling_dag_run.id',
  `chain_id` bigint DEFAULT NULL COMMENT '所属 scheduling_dag.id',
  `chain_version_id` bigint DEFAULT NULL COMMENT '所属 scheduling_dag_version.id',
  `node_code` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '节点编码，对应 dag_version 中的 node_code',
  `task_id` bigint DEFAULT NULL,
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID；平台调度记录为 NULL',
  `attempt_no` int DEFAULT '1' COMMENT '本次尝试序号',
  `status` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT 'PENDING' COMMENT 'PENDING/RESERVED/RUNNING/SUCCESS/FAILED/SKIPPED',
  `scheduled_at` datetime DEFAULT NULL COMMENT '计划执行时间',
  `locked_by` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '被哪个 worker 锁定',
  `lock_time` datetime DEFAULT NULL COMMENT '锁定时间',
  `next_retry_at` datetime DEFAULT NULL COMMENT '下一次重试时间',
  `params` json DEFAULT NULL COMMENT '执行参数快照',
  `result` json DEFAULT NULL COMMENT '执行结果快照',
  `created_at` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '入队时间',
  `updated_at` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `concurrency_key` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'KEYED 并发键，parallelGroup 优先否则 nodeCode 否则 TASK-<taskId>',
  `error_message` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '最近一次失败原因（如 TIMEOUT:...），仅失败/超时写入；僵尸回收据此排除超时实例',
  `execution_snapshot` json DEFAULT NULL COMMENT '入队时固化的 task/taskType 执行配置快照',
  `routed_worker_id` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `execution_active` tinyint(1) NOT NULL DEFAULT '0' COMMENT '执行线程尚未确认退出',
  `cover_requested` tinyint(1) NOT NULL DEFAULT '0' COMMENT '覆盖取消请求',
  `trigger_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `node_type` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'TASK',
  `child_run_id` bigint DEFAULT NULL,
  `authorization_delegation_id` char(36) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `authorization_subject_id` bigint DEFAULT NULL,
  `command_revision` bigint NOT NULL DEFAULT '0',
  `dispatch_state` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'READY' COMMENT 'Technical dispatch only; READY is not an authorization decision',
  `dispatch_reason` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `dispatch_revision` bigint NOT NULL DEFAULT '0',
  `dispatch_attempts` int NOT NULL DEFAULT '0',
  `dispatch_next_at` datetime(6) DEFAULT NULL,
  `dispatch_first_failure_at` datetime(6) DEFAULT NULL,
  `dispatch_last_failure_at` datetime(6) DEFAULT NULL,
  `origin_traceparent` varchar(55) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_scheduling_task_instance_status` (`status`),
  KEY `idx_scheduling_task_instance_scheduled` (`scheduled_at`),
  KEY `idx_scheduling_task_instance_task` (`task_id`),
  KEY `idx_scheduling_task_instance_node` (`node_code`),
  KEY `idx_scheduling_task_instance_chain_run` (`chain_run_id`),
  KEY `idx_scheduling_task_instance_status_scheduled` (`status`,`scheduled_at`),
  KEY `idx_scheduling_task_instance_locked_by` (`locked_by`),
  KEY `idx_scheduling_task_instance_task_concurrency_status` (`task_id`,`concurrency_key`,`status`),
  KEY `idx_scheduling_task_instance_tenant_status_scheduled` (`tenant_id`,`status`,`scheduled_at`),
  KEY `idx_task_instance_scope_created` (`tenant_id`,`created_at`,`id`),
  KEY `idx_chain_control_pending` (`node_type`,`status`,`chain_run_id`),
  KEY `idx_scheduling_dispatch_ready` (`status`,`node_type`,`dispatch_state`,`dispatch_next_at`,`scheduled_at`),
  CONSTRAINT `fk_task_instance_task_reference` FOREIGN KEY (`task_id`) REFERENCES `scheduling_task` (`id`),
  CONSTRAINT `ck_instance_node_kind` CHECK ((((`node_type` = _utf8mb4'TASK') and (`task_id` is not null)) or ((`node_type` in (_utf8mb4'SUBCHAIN',_utf8mb4'GATEWAY',_utf8mb4'JOIN')) and (`task_id` is null) and (`chain_run_id` is not null)))),
  CONSTRAINT `ck_scheduling_dispatch_revision` CHECK (((`dispatch_revision` >= 0) and (`dispatch_attempts` >= 0))),
  CONSTRAINT `ck_scheduling_dispatch_state` CHECK ((`dispatch_state` in (_utf8mb4'READY',_utf8mb4'RETRY',_utf8mb4'BLOCKED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='任务实例表：调度队列与 Worker 抢占（无外键）';

CREATE TABLE `scheduling_task_param` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `task_id` bigint NOT NULL COMMENT '引用 scheduling_task.id',
  `param_key` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '参数名',
  `param_value` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci COMMENT '参数默认值',
  `created_at` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_scheduling_task_param_task_key` (`task_id`,`param_key`),
  KEY `idx_scheduling_task_param_task` (`task_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='任务参数表（键值对形式，兼容旧系统需求）';

CREATE TABLE `scheduling_task_schedule_authorization` (
  `task_id` bigint NOT NULL,
  `subject_id` bigint NOT NULL,
  `delegation_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  PRIMARY KEY (`task_id`),
  CONSTRAINT `scheduling_task_schedule_authorization_ibfk_1` FOREIGN KEY (`task_id`) REFERENCES `scheduling_task` (`id`),
  CONSTRAINT `ck_scheduling_task_schedule_subject` CHECK ((`subject_id` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `scheduling_task_type` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID，自增',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID；平台调度记录为 NULL',
  `code` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '类型唯一编码（租户范围内唯一）',
  `name` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '类型名称，用于展示',
  `description` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci COMMENT '类型描述，说明用途与注意事项',
  `executor` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '执行器标识（如 Spring Bean 名、镜像引用、脚本路径）',
  `param_schema` json DEFAULT NULL COMMENT 'JSON Schema：参数校验规则，便于 UI 自动生成表单',
  `default_timeout_sec` int DEFAULT '0' COMMENT '默认超时时间（秒），0 表示无限制',
  `default_max_retry` int DEFAULT '0' COMMENT '默认最大重试次数，0 表示不重试',
  `enabled` tinyint(1) DEFAULT '1' COMMENT '是否启用（1=启用，0=禁用）',
  `created_by` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '创建者标识',
  `created_at` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间（UTC）',
  `updated_at` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间（UTC）',
  `runtime_tenant_key` bigint GENERATED ALWAYS AS (coalesce(`tenant_id`,0)) STORED COMMENT '运行边界键：平台=0，租户=tenant_id',
  `revision` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_scheduling_task_type_tenant_code` (`tenant_id`,`code`),
  UNIQUE KEY `uk_scheduling_task_type_runtime_code` (`runtime_tenant_key`,`code`),
  KEY `idx_scheduling_task_type_executor` (`executor`),
  KEY `idx_scheduling_task_type_enabled` (`enabled`),
  KEY `idx_scheduling_task_type_created_at` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='任务类型：定义任务能力/模板（无外键）';

CREATE TABLE `scheduling_task_type_command` (
  `owner_key` bigint NOT NULL,
  `actor_id` bigint NOT NULL,
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `request_digest` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `action_code` varchar(128) NOT NULL,
  `target_id` bigint DEFAULT NULL,
  `result_id` bigint DEFAULT NULL,
  `result_revision` bigint DEFAULT NULL,
  `before_document` json DEFAULT NULL,
  `after_document` json DEFAULT NULL,
  `policy_epoch` bigint DEFAULT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`owner_key`,`actor_id`,`command_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `scheduling_worker_node` (
  `worker_id` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `node_name` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `capabilities` json NOT NULL,
  `heartbeat_at` datetime(6) NOT NULL,
  PRIMARY KEY (`worker_id`),
  KEY `idx_worker_heartbeat` (`heartbeat_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `sequence_allocation` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) NOT NULL,
  `namespace` varchar(64) NOT NULL,
  `sequence_key` varchar(128) NOT NULL,
  `request_id` varchar(128) NOT NULL,
  `sequence_value` bigint NOT NULL,
  `period_key` varchar(32) NOT NULL,
  `partition_key` varchar(128) NOT NULL DEFAULT '',
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sequence_allocation_request` (`tenant_id`,`namespace`,`sequence_key`,`request_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `sequence_state` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` varchar(64) NOT NULL,
  `namespace` varchar(64) NOT NULL,
  `sequence_key` varchar(128) NOT NULL,
  `period_key` varchar(32) NOT NULL,
  `partition_key` varchar(128) NOT NULL DEFAULT '',
  `current_value` bigint NOT NULL,
  `version` bigint NOT NULL DEFAULT '0',
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sequence_state_scope` (`tenant_id`,`namespace`,`sequence_key`,`period_key`,`partition_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `SPRING_SESSION` (
  `PRIMARY_ID` char(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `SESSION_ID` char(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `CREATION_TIME` bigint NOT NULL,
  `LAST_ACCESS_TIME` bigint NOT NULL,
  `MAX_INACTIVE_INTERVAL` int NOT NULL,
  `EXPIRY_TIME` bigint NOT NULL,
  `PRINCIPAL_NAME` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  PRIMARY KEY (`PRIMARY_ID`),
  UNIQUE KEY `SESSION_ID` (`SESSION_ID`),
  KEY `SPRING_SESSION_IX1` (`SESSION_ID`),
  KEY `SPRING_SESSION_IX2` (`EXPIRY_TIME`),
  KEY `SPRING_SESSION_IX3` (`PRINCIPAL_NAME`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE `SPRING_SESSION_ATTRIBUTES` (
  `SESSION_PRIMARY_ID` char(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `ATTRIBUTE_NAME` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `ATTRIBUTE_BYTES` blob NOT NULL,
  PRIMARY KEY (`SESSION_PRIMARY_ID`,`ATTRIBUTE_NAME`),
  CONSTRAINT `SPRING_SESSION_ATTRIBUTES_FK` FOREIGN KEY (`SESSION_PRIMARY_ID`) REFERENCES `SPRING_SESSION` (`PRIMARY_ID`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE `standalone_role_action` (
  `permission_id` bigint NOT NULL,
  `execution_point` varchar(150) NOT NULL,
  `review_reference` varchar(255) NOT NULL,
  PRIMARY KEY (`permission_id`),
  CONSTRAINT `fk_standalone_role_action_permission` FOREIGN KEY (`permission_id`) REFERENCES `permission` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `sys_idempotent_blacklist` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `key_pattern` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'Key 或前缀模式，支持 LIKE 匹配',
  `reason` varchar(256) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '加入黑名单原因',
  `created_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_idempotent_blacklist_pattern` (`key_pattern`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='幂等黑名单，匹配的 key 将被直接拒绝';

CREATE TABLE `sys_idempotent_metric_minute` (
  `bucket_minute` datetime NOT NULL,
  `scope` varchar(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `pass_count` bigint NOT NULL DEFAULT '0',
  `hit_count` bigint NOT NULL DEFAULT '0',
  `success_count` bigint NOT NULL DEFAULT '0',
  `failure_count` bigint NOT NULL DEFAULT '0',
  `store_error_count` bigint NOT NULL DEFAULT '0',
  `validation_reject_count` bigint NOT NULL DEFAULT '0',
  `hot_count` bigint NOT NULL DEFAULT '0',
  `created_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `tenant_id` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`bucket_minute`,`tenant_id`,`scope`),
  KEY `idx_idempotent_metric_bucket` (`bucket_minute`),
  KEY `idx_idempotent_metric_scope_bucket` (`scope`,`bucket_minute`),
  KEY `idx_idempotent_metric_tenant_bucket` (`tenant_id`,`bucket_minute`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='幂等治理分钟聚合指标表';

CREATE TABLE `sys_idempotent_rule` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `scope` varchar(256) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '作用域，如 http:POST:/api/orders 或通配符',
  `scene` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '场景标识，可选',
  `biz_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT '业务编码，可选',
  `enabled` tinyint NOT NULL DEFAULT '1' COMMENT '是否启用 1=启用 0=禁用',
  `ttl_seconds` int DEFAULT NULL COMMENT 'TTL 秒数，NULL 表示使用注解默认值',
  `created_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_idempotent_rule_scope` (`scope`),
  KEY `idx_idempotent_rule_enabled` (`enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='幂等规则表，用于按 scope/scene 启用或禁用幂等保护';

CREATE TABLE `sys_idempotent_token` (
  `id` varchar(255) NOT NULL,
  `state` varchar(20) NOT NULL DEFAULT 'PENDING',
  `expire_time` datetime NOT NULL,
  `created_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_expire_time` (`expire_time`),
  KEY `idx_idempotent_state` (`state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='幂等性token表';

CREATE TABLE `tenant` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '租户ID',
  `code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户编码',
  `name` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '租户名称',
  `enabled` tinyint(1) NOT NULL DEFAULT '1' COMMENT '是否启用',
  `remark` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '备注',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted_at` timestamp NULL DEFAULT NULL COMMENT '删除时间',
  `domain` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '租户域名/访问入口',
  `plan_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '租户套餐',
  `expires_at` timestamp NULL DEFAULT NULL COMMENT '到期时间',
  `max_users` int DEFAULT NULL COMMENT '最大用户数配额',
  `max_storage_gb` int DEFAULT NULL COMMENT '存储配额(GB)',
  `contact_name` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '联系人',
  `contact_email` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '联系邮箱',
  `contact_phone` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '联系电话',
  `lifecycle_status` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'ACTIVE' COMMENT '租户生命周期状态：ACTIVE/FROZEN/DECOMMISSIONED',
  `profile_revision` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_code` (`code`),
  UNIQUE KEY `uk_tenant_domain` (`domain`),
  KEY `idx_tenant_enabled` (`enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='租户表';

CREATE TABLE `tenant_membership_delegation_receipt` (
  `receipt_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `tenant_id` bigint NOT NULL,
  `operator_id` bigint NOT NULL,
  `target_user_id` bigint NOT NULL,
  `proposer_id` bigint NOT NULL,
  `approver_id` bigint NOT NULL,
  `operator_membership_id` bigint NOT NULL,
  `assignment_id` bigint NOT NULL,
  `assignment_generation` bigint NOT NULL,
  `approved_at` datetime(6) NOT NULL,
  `expires_at` datetime(6) NOT NULL,
  PRIMARY KEY (`receipt_id`),
  UNIQUE KEY `uk_tenant_delegation_operator` (`operator_id`),
  UNIQUE KEY `uk_tenant_delegation_assignment` (`assignment_id`),
  CONSTRAINT `tenant_membership_delegation_receipt_chk_1` CHECK (((`assignment_generation` > 0) and (`approved_at` < `expires_at`))),
  CONSTRAINT `tenant_membership_delegation_receipt_chk_2` CHECK (((`proposer_id` <> `approver_id`) and (`operator_id` <> `target_user_id`) and (`proposer_id` not in (`operator_id`,`target_user_id`)) and (`approver_id` not in (`operator_id`,`target_user_id`))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `tenant_membership_delegation_revocation` (
  `receipt_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `revoked_at` datetime(6) NOT NULL,
  `revoked_by` bigint NOT NULL,
  PRIMARY KEY (`receipt_id`),
  CONSTRAINT `fk_tenant_delegation_revocation_receipt` FOREIGN KEY (`receipt_id`) REFERENCES `tenant_membership_delegation_receipt` (`receipt_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `tenant_membership_invitation` (
  `invitation_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `tenant_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `inviter_id` bigint NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `expires_at` datetime(6) NOT NULL,
  `accepted_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`invitation_id`),
  KEY `ix_membership_invitation_target` (`tenant_id`,`user_id`,`accepted_at`,`expires_at`),
  CONSTRAINT `tenant_membership_invitation_chk_1` CHECK (((`inviter_id` <> `user_id`) and (`created_at` < `expires_at`))),
  CONSTRAINT `tenant_membership_invitation_chk_2` CHECK (((`accepted_at` is null) or ((`accepted_at` >= `created_at`) and (`accepted_at` < `expires_at`))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `tenant_user` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `tenant_id` bigint NOT NULL COMMENT '租户ID',
  `user_id` bigint NOT NULL COMMENT '用户ID',
  `status` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'ACTIVE' COMMENT '成员状态：ACTIVE/INVITED/SUSPENDED/LEFT',
  `is_default` tinyint(1) NOT NULL DEFAULT '1' COMMENT '是否默认租户上下文',
  `joined_at` datetime NOT NULL COMMENT '加入租户时间',
  `left_at` datetime DEFAULT NULL COMMENT '离开租户时间',
  `last_activated_at` datetime DEFAULT NULL COMMENT '最近一次激活为当前租户的时间',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `revision` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_user_tenant_user` (`tenant_id`,`user_id`),
  KEY `idx_tenant_user_user_status` (`user_id`,`status`),
  KEY `idx_tenant_user_tenant_status` (`tenant_id`,`status`),
  CONSTRAINT `fk_tenant_user_tenant` FOREIGN KEY (`tenant_id`) REFERENCES `tenant` (`id`),
  CONSTRAINT `fk_tenant_user_user` FOREIGN KEY (`user_id`) REFERENCES `user` (`id`) ON DELETE CASCADE,
  CONSTRAINT `ck_tenant_membership_revision` CHECK ((`revision` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户-租户 membership 表';

CREATE TABLE `ui_action` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID，NULL=平台模板',
  `resource_level` varchar(16) NOT NULL DEFAULT 'TENANT' COMMENT '模板层级：PLATFORM/TENANT',
  `name` varchar(100) NOT NULL COMMENT '按钮内部名',
  `title` varchar(100) NOT NULL DEFAULT '' COMMENT '按钮标题',
  `action_key` varchar(100) NOT NULL DEFAULT '' COMMENT '前端动作标识',
  `page_path` varchar(200) NOT NULL DEFAULT '' COMMENT '所属页面路径',
  `permission` varchar(100) DEFAULT NULL,
  `required_permission_id` bigint DEFAULT NULL COMMENT '显式绑定的 permission.id',
  `parent_menu_id` bigint DEFAULT NULL COMMENT '归属菜单ID',
  `sort` int NOT NULL DEFAULT '0' COMMENT '排序',
  `enabled` tinyint(1) NOT NULL DEFAULT '1' COMMENT '启用状态',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` bigint DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `updated_by` bigint DEFAULT NULL COMMENT '更新人',
  `dependency_revision` bigint NOT NULL DEFAULT '0',
  `dependency_declared` tinyint(1) NOT NULL DEFAULT '0',
  `parent_ui_action_id` bigint DEFAULT NULL,
  `presentation_kind` varchar(16) NOT NULL DEFAULT 'UI_ACTION',
  `requirements_revision` bigint NOT NULL DEFAULT '0',
  `function_reference_scope_id` bigint GENERATED ALWAYS AS ((case when ((`resource_level` = _utf8mb4'PLATFORM') and (`tenant_id` is null)) then 0 when ((`resource_level` = _utf8mb4'TENANT') and (`tenant_id` > 0)) then `tenant_id` end)) STORED,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ui_action_function_owner` (`id`,`function_reference_scope_id`),
  KEY `idx_ui_action_tenant_parent` (`tenant_id`,`parent_menu_id`),
  KEY `idx_ui_action_required_permission` (`required_permission_id`),
  KEY `idx_ui_action_action_key` (`action_key`),
  KEY `fk_ui_action_parent` (`parent_ui_action_id`),
  KEY `idx_ui_action_owner_name` (`tenant_id`,`name`),
  KEY `idx_ui_action_owner_page_action` (`tenant_id`,`page_path`,`action_key`),
  CONSTRAINT `fk_ui_action_parent` FOREIGN KEY (`parent_ui_action_id`) REFERENCES `ui_action` (`id`) ON DELETE RESTRICT,
  CONSTRAINT `fk_ui_action_required_permission` FOREIGN KEY (`required_permission_id`) REFERENCES `permission` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='页面按钮/动作载体表';

CREATE TABLE `ui_action_api_dependency` (
  `ui_action_id` bigint NOT NULL,
  `api_endpoint_id` bigint NOT NULL,
  `dependency_usage` varchar(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'REQUIRED',
  `dependency_purpose` varchar(32) NOT NULL DEFAULT 'LEGACY',
  `authorization_relation` varchar(32) NOT NULL DEFAULT 'INDEPENDENT_ACTION',
  `business_action` varchar(128) DEFAULT NULL,
  `execution_point` varchar(150) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  PRIMARY KEY (`ui_action_id`,`api_endpoint_id`),
  KEY `fk_action_dependency_api` (`api_endpoint_id`),
  CONSTRAINT `fk_action_dependency_api` FOREIGN KEY (`api_endpoint_id`) REFERENCES `api_endpoint` (`id`) ON DELETE RESTRICT,
  CONSTRAINT `fk_action_dependency_owner` FOREIGN KEY (`ui_action_id`) REFERENCES `ui_action` (`id`) ON DELETE RESTRICT,
  CONSTRAINT `ck_ui_action_api_dependency_action` CHECK (((`dependency_purpose` = _utf8mb4'LEGACY') or (`business_action` is not null))),
  CONSTRAINT `ck_ui_action_api_dependency_purpose` CHECK ((`dependency_purpose` in (_utf8mb4'EXECUTE',_utf8mb4'AUXILIARY_READ',_utf8mb4'REFERENCE_QUERY',_utf8mb4'VALIDATION',_utf8mb4'REFRESH',_utf8mb4'LEGACY'))),
  CONSTRAINT `ck_ui_action_api_dependency_relation` CHECK ((`authorization_relation` in (_utf8mb4'CURRENT_ACTION',_utf8mb4'INDEPENDENT_ACTION'))),
  CONSTRAINT `ck_ui_action_api_dependency_usage` CHECK ((`dependency_usage` in (_ascii'REQUIRED',_ascii'OPTIONAL_GESTURE')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `ui_action_function_reference` (
  `source_ui_action_id` bigint NOT NULL,
  `target_ui_action_id` bigint NOT NULL,
  `owner_scope_id` bigint NOT NULL,
  PRIMARY KEY (`source_ui_action_id`),
  KEY `ix_ui_function_reference_source` (`source_ui_action_id`,`owner_scope_id`),
  KEY `ix_ui_function_reference_target` (`target_ui_action_id`,`owner_scope_id`),
  CONSTRAINT `fk_ui_function_reference_source` FOREIGN KEY (`source_ui_action_id`, `owner_scope_id`) REFERENCES `ui_action` (`id`, `function_reference_scope_id`),
  CONSTRAINT `fk_ui_function_reference_target` FOREIGN KEY (`target_ui_action_id`, `owner_scope_id`) REFERENCES `ui_action` (`id`, `function_reference_scope_id`),
  CONSTRAINT `ck_ui_function_reference_distinct` CHECK ((`source_ui_action_id` <> `target_ui_action_id`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='按钮复用的功能入口';

CREATE TABLE `ui_action_permission_requirement` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID，NULL=平台模板',
  `ui_action_id` bigint NOT NULL COMMENT '载体按钮ID',
  `requirement_group` int NOT NULL DEFAULT '0' COMMENT '组合组号；0=与 required_permission_id 对齐的兼容组',
  `sort_order` int NOT NULL DEFAULT '1' COMMENT '组内排序',
  `permission_id` bigint NOT NULL COMMENT '命中的 permission.id',
  `negated` tinyint(1) NOT NULL DEFAULT '0' COMMENT '是否为排除条件',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` bigint DEFAULT NULL,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `updated_by` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ui_action_permission_requirement_rule` (`ui_action_id`,`requirement_group`,`sort_order`,`permission_id`,`negated`),
  KEY `idx_ui_action_permission_requirement_action` (`ui_action_id`),
  KEY `idx_ui_action_permission_requirement_permission` (`permission_id`),
  CONSTRAINT `fk_ui_action_permission_requirement_action` FOREIGN KEY (`ui_action_id`) REFERENCES `ui_action` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_ui_action_permission_requirement_permission` FOREIGN KEY (`permission_id`) REFERENCES `permission` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='按钮载体组合权限需求';

CREATE TABLE `user` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '用户ID',
  `user_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `username` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '用户名',
  `nickname` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `enabled` tinyint(1) NOT NULL DEFAULT '1' COMMENT '是否启用',
  `account_non_expired` tinyint(1) NOT NULL DEFAULT '1' COMMENT '账号是否未过期',
  `account_non_locked` tinyint(1) NOT NULL DEFAULT '1' COMMENT '账号是否未锁定',
  `credentials_non_expired` tinyint(1) NOT NULL DEFAULT '1' COMMENT '密码是否未过期',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `last_login_at` datetime(6) DEFAULT NULL,
  `last_login_ip` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `email` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `failed_login_count` int NOT NULL,
  `last_failed_login_at` datetime(6) DEFAULT NULL,
  `last_login_device` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `phone` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `identity_revision` bigint NOT NULL DEFAULT '1',
  `builtin` tinyint NOT NULL DEFAULT '0',
  `deleted_at` datetime(6) DEFAULT NULL COMMENT 'Permanent unified account tombstone; username and history retained.',
  PRIMARY KEY (`id`),
  UNIQUE KEY `username` (`username`),
  UNIQUE KEY `uk_user_username` (`username`),
  UNIQUE KEY `uk_user_user_code` (`user_code`),
  CONSTRAINT `chk_user_identity_revision` CHECK ((`identity_revision` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='用户表';

CREATE TABLE `user_auth_credential` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `user_id` bigint NOT NULL COMMENT '用户ID',
  `authentication_provider` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '认证提供者',
  `authentication_type` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '认证类型',
  `authentication_configuration` json NOT NULL COMMENT '认证材料配置JSON',
  `last_verified_at` timestamp NULL DEFAULT NULL COMMENT '最后验证时间',
  `last_verified_ip` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '最后验证IP地址',
  `expires_at` timestamp NULL DEFAULT NULL COMMENT '过期时间',
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `realm_type` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
  `realm_scope_id` bigint DEFAULT NULL,
  `realm_key` varchar(40) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci GENERATED ALWAYS AS ((case when (`realm_type` = _utf8mb4'TENANT') then concat(_utf8mb4'TENANT:',`realm_scope_id`) else `realm_type` end)) STORED,
  `credential_generation` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_credential_user_provider_type_realm` (`user_id`,`authentication_provider`,`authentication_type`,`realm_key`),
  KEY `idx_user_auth_credential_user_id` (`user_id`),
  CONSTRAINT `fk_user_auth_credential_user` FOREIGN KEY (`user_id`) REFERENCES `user` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_credential_generation` CHECK ((`credential_generation` > 0)),
  CONSTRAINT `chk_credential_realm` CHECK ((((`realm_type` = _utf8mb4'TENANT') and (`realm_scope_id` is not null) and (`realm_scope_id` > 0)) or ((`realm_type` in (_utf8mb4'GLOBAL',_utf8mb4'PLATFORM')) and (`realm_scope_id` is null)))),
  CONSTRAINT `ck_account_password_realm` CHECK (((`authentication_type` <> _utf8mb4'PASSWORD') or ((`authentication_provider` = _utf8mb4'LOCAL') and (`realm_type` = _utf8mb4'GLOBAL') and (`realm_scope_id` is null)))),
  CONSTRAINT `ck_account_totp_realm` CHECK (((`authentication_type` <> _utf8mb4'TOTP') or ((`authentication_provider` = _utf8mb4'LOCAL') and (`realm_type` = _utf8mb4'GLOBAL') and (`realm_scope_id` is null))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户认证凭证表';

CREATE TABLE `user_auth_scope_policy` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `credential_id` bigint NOT NULL COMMENT '关联认证凭证ID',
  `scope_type` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '作用域类型：GLOBAL/PLATFORM/TENANT',
  `scope_id` bigint DEFAULT NULL COMMENT '作用域ID（GLOBAL 可空）',
  `scope_key` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '作用域归一化键',
  `is_primary_method` tinyint(1) NOT NULL DEFAULT '0' COMMENT '是否主认证方式',
  `is_method_enabled` tinyint(1) NOT NULL DEFAULT '1' COMMENT '是否启用认证方式',
  `authentication_priority` int NOT NULL DEFAULT '0' COMMENT '认证优先级',
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_auth_scope_policy_credential_scope_key` (`credential_id`,`scope_key`),
  KEY `idx_user_auth_scope_policy_scope_type_id` (`scope_type`,`scope_id`),
  CONSTRAINT `fk_user_auth_scope_policy_credential` FOREIGN KEY (`credential_id`) REFERENCES `user_auth_credential` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_user_auth_scope_policy_scope_id_by_type` CHECK ((((`scope_type` in (_utf8mb4'GLOBAL',_utf8mb4'PLATFORM')) and (`scope_id` is null)) or ((`scope_type` = _utf8mb4'TENANT') and (`scope_id` is not null)))),
  CONSTRAINT `chk_user_auth_scope_policy_scope_type` CHECK ((`scope_type` in (_utf8mb4'GLOBAL',_utf8mb4'PLATFORM',_utf8mb4'TENANT')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户认证作用域策略表';

CREATE TABLE `user_authentication_audit` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `user_id` bigint DEFAULT NULL COMMENT '对应 user.id，可为空（匿名或外部登录）',
  `username` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '用户名冗余字段，便于查询',
  `event_type` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '事件类型，如 LOGIN / LOGOUT / MFA_BIND / TOKEN_ISSUE',
  `success` tinyint(1) NOT NULL DEFAULT '1' COMMENT '事件是否成功',
  `authentication_provider` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '认证提供者，如 LOCAL / GITHUB / GOOGLE / LDAP',
  `authentication_factor` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '认证因子类型，如 PASSWORD / TOTP / OAUTH2 / EMAIL / MFA',
  `ip_address` varchar(45) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '登录 IP 地址',
  `user_agent` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '客户端 User-Agent 信息',
  `session_id` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '会话 ID，可选',
  `token_id` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'OAuth2 / OIDC token ID，可选',
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '记录创建时间',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '记录更新时间',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID',
  `tenant_resolution_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '租户解析结果码',
  `tenant_resolution_source` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '租户解析来源',
  PRIMARY KEY (`id`),
  KEY `idx_user_id` (`user_id`),
  KEY `idx_username` (`username`),
  KEY `idx_event_type` (`event_type`),
  KEY `idx_created_at` (`created_at`),
  KEY `idx_success` (`success`),
  KEY `idx_user_auth_audit_tenant_id` (`tenant_id`),
  CONSTRAINT `fk_user_auth_audit_tenant` FOREIGN KEY (`tenant_id`) REFERENCES `tenant` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户认证审计表';

CREATE TABLE `user_avatar` (
  `user_id` bigint NOT NULL,
  `content_hash` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `content_type` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `data` longblob NOT NULL,
  `file_size` int NOT NULL,
  `filename` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `updated_at` datetime(6) NOT NULL,
  `uploaded_at` datetime(6) NOT NULL,
  PRIMARY KEY (`user_id`),
  KEY `idx_content_hash` (`content_hash`),
  CONSTRAINT `FKt2llfi0dxkxmgedlqvf8lsy7s` FOREIGN KEY (`user_id`) REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE `user_scope_avatar` (
  `user_id` bigint NOT NULL,
  `scope_type` varchar(16) NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `scope_key` varchar(40) GENERATED ALWAYS AS ((case when (`scope_type` = _utf8mb4'PLATFORM') then _utf8mb4'PLATFORM' else concat(_utf8mb4'TENANT:',`tenant_id`) end)) STORED NOT NULL,
  `revision` bigint NOT NULL,
  `present` tinyint(1) NOT NULL,
  `content_type` varchar(64) DEFAULT NULL,
  `content_sha256` char(64) DEFAULT NULL,
  `content_bytes` mediumblob,
  `size_bytes` int NOT NULL,
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`user_id`,`scope_key`),
  CONSTRAINT `fk_scoped_avatar_profile` FOREIGN KEY (`user_id`, `scope_key`) REFERENCES `user_scope_profile` (`user_id`, `scope_key`),
  CONSTRAINT `ck_scoped_avatar_material` CHECK ((((`present` = 0) and (`size_bytes` = 0) and (`content_bytes` is null) and (`content_type` is null) and (`content_sha256` is null)) or ((`present` = 1) and (`size_bytes` between 1 and 1048576) and (length(`content_bytes`) = `size_bytes`) and (`content_type` = _utf8mb4'image/png') and regexp_like(`content_sha256`,_utf8mb4'^[0-9a-f]{64}$')))),
  CONSTRAINT `ck_scoped_avatar_revision` CHECK ((`revision` > 0)),
  CONSTRAINT `ck_scoped_avatar_scope` CHECK ((((`scope_type` = _utf8mb4'PLATFORM') and (`tenant_id` is null)) or ((`scope_type` = _utf8mb4'TENANT') and (`tenant_id` > 0))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `user_scope_profile` (
  `user_id` bigint NOT NULL,
  `scope_type` varchar(16) NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `scope_key` varchar(40) GENERATED ALWAYS AS ((case when (`scope_type` = _utf8mb4'TENANT') then concat(_utf8mb4'TENANT:',`tenant_id`) else `scope_type` end)) STORED,
  `display_name` varchar(100) DEFAULT NULL,
  `email` varchar(254) DEFAULT NULL,
  `phone` varchar(50) DEFAULT NULL,
  `revision` bigint NOT NULL DEFAULT '1',
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  UNIQUE KEY `uk_user_scope_profile` (`user_id`,`scope_key`),
  KEY `fk_scope_profile_tenant` (`tenant_id`),
  CONSTRAINT `fk_scope_profile_tenant` FOREIGN KEY (`tenant_id`) REFERENCES `tenant` (`id`),
  CONSTRAINT `fk_scope_profile_user` FOREIGN KEY (`user_id`) REFERENCES `user` (`id`),
  CONSTRAINT `chk_scope_profile_revision` CHECK ((`revision` > 0)),
  CONSTRAINT `chk_scope_profile_scope` CHECK ((((`scope_type` = _utf8mb4'TENANT') and (`tenant_id` is not null) and (`tenant_id` > 0)) or ((`scope_type` = _utf8mb4'PLATFORM') and (`tenant_id` is null))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `user_session` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `session_id` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `user_id` bigint NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `username` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `status` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL,
  `authentication_provider` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `authentication_factor` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `ip_address` varchar(45) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `user_agent` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL,
  `last_seen_at` datetime DEFAULT NULL,
  `expires_at` datetime DEFAULT NULL,
  `ended_at` datetime DEFAULT NULL,
  `created_at` datetime NOT NULL,
  `updated_at` datetime NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_session_session_id` (`session_id`),
  KEY `idx_user_session_user_tenant_status` (`user_id`,`tenant_id`,`status`),
  KEY `idx_user_session_last_seen` (`last_seen_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE `user_token_security_state` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `user_id` bigint NOT NULL COMMENT '用户ID',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID，NULL=平台/全局',
  `normalized_tenant_id` bigint GENERATED ALWAYS AS (ifnull(`tenant_id`,0)) STORED COMMENT '归一化租户键，避免 MySQL UNIQUE NULL 语义松散',
  `scope_type` varchar(32) NOT NULL DEFAULT 'TENANT' COMMENT '作用域类型：GLOBAL/PLATFORM/TENANT/ORG/DEPT',
  `scope_id` bigint DEFAULT NULL COMMENT '作用域ID，GLOBAL/PLATFORM 为空',
  `normalized_scope_id` bigint GENERATED ALWAYS AS (ifnull(`scope_id`,0)) STORED COMMENT '归一化作用域键，避免 MySQL UNIQUE NULL 语义松散',
  `token_version` bigint NOT NULL DEFAULT '1' COMMENT '单调递增 token 安全版本',
  `token_not_before` datetime(6) NOT NULL DEFAULT '1970-01-01 00:00:00.000000' COMMENT 'UTC original authentication invalidation cutoff; microsecond precision',
  `reason` varchar(128) DEFAULT NULL COMMENT '最近一次初始化或撤销原因',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` bigint DEFAULT NULL,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `updated_by` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_token_security_scope` (`user_id`,`normalized_tenant_id`,`scope_type`,`normalized_scope_id`),
  KEY `idx_user_token_security_user` (`user_id`),
  KEY `idx_user_token_security_updated_at` (`updated_at`),
  KEY `idx_user_token_security_scope` (`normalized_tenant_id`,`scope_type`,`normalized_scope_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户 token 安全状态';

CREATE TABLE `user_unit` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
  `tenant_id` bigint NOT NULL COMMENT '租户ID',
  `user_id` bigint NOT NULL COMMENT '用户ID（引用 user.id）',
  `unit_id` bigint NOT NULL COMMENT '组织/部门节点ID（引用 organization_unit.id）',
  `is_primary` tinyint(1) NOT NULL DEFAULT '0' COMMENT '是否主部门：同一租户同一用户最多一个 is_primary=1',
  `status` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/LEFT',
  `joined_at` datetime NOT NULL COMMENT '加入时间',
  `left_at` datetime DEFAULT NULL COMMENT '离开时间',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_unit_tenant_user_unit` (`tenant_id`,`user_id`,`unit_id`),
  KEY `idx_user_unit_unit` (`tenant_id`,`unit_id`,`status`),
  KEY `idx_user_unit_user` (`user_id`,`tenant_id`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户-组织/部门归属表（Phase3）';

CREATE TABLE `workflow_async_job_trace` (
  `job_id` varchar(64) NOT NULL,
  `origin_traceparent` varchar(55) NOT NULL,
  PRIMARY KEY (`job_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `workflow_business_cancellation_receipt` (
  `command_id` char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `process_instance_id` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `process_definition_id` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `request_id` bigint DEFAULT NULL,
  `subject_id` bigint NOT NULL,
  `scope_type` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `normalized_scope_id` bigint GENERATED ALWAYS AS (ifnull(`tenant_id`,0)) STORED,
  `cause` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `expected_engine_revision` bigint NOT NULL,
  `request_before_revision` bigint DEFAULT NULL,
  `request_after_revision` bigint DEFAULT NULL,
  `previous_business_status` varchar(32) DEFAULT NULL,
  `resulting_business_status` varchar(32) DEFAULT NULL,
  `authority_stamp` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `input_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `reason` varchar(512) NOT NULL,
  `completed_at` datetime(6) NOT NULL,
  PRIMARY KEY (`command_id`),
  UNIQUE KEY `uk_workflow_cancel_instance` (`process_instance_id`),
  KEY `idx_workflow_cancel_scope` (`scope_type`,`normalized_scope_id`,`completed_at`),
  KEY `fk_workflow_cancel_request` (`request_id`),
  CONSTRAINT `fk_workflow_cancel_request` FOREIGN KEY (`request_id`) REFERENCES `workflow_business_request` (`id`),
  CONSTRAINT `chk_workflow_cancel_actor` CHECK ((`subject_id` > 0)),
  CONSTRAINT `chk_workflow_cancel_cause` CHECK ((`cause` in (_utf8mb4'USER_CANCEL',_utf8mb4'APPROVAL_REJECT'))),
  CONSTRAINT `chk_workflow_cancel_hash` CHECK ((regexp_like(`authority_stamp`,_utf8mb4'^[a-f0-9]{64}$') and regexp_like(`input_hash`,_utf8mb4'^[a-f0-9]{64}$'))),
  CONSTRAINT `chk_workflow_cancel_revision` CHECK (((`expected_engine_revision` >= 0) and (((`request_id` is null) and (`request_before_revision` is null) and (`request_after_revision` is null)) or ((`request_id` > 0) and (`request_before_revision` is not null) and (`request_after_revision` is not null) and (`request_before_revision` >= 0) and (`request_after_revision` = (`request_before_revision` + 1)))))),
  CONSTRAINT `chk_workflow_cancel_scope` CHECK ((((`scope_type` = _utf8mb4'PLATFORM') and (`tenant_id` is null)) or ((`scope_type` = _utf8mb4'TENANT') and (`tenant_id` is not null) and (`tenant_id` > 0)))),
  CONSTRAINT `chk_workflow_cancel_status` CHECK ((((`request_id` is null) and (`cause` = _utf8mb4'USER_CANCEL') and (`previous_business_status` is null) and (`resulting_business_status` is null)) or ((`request_id` is not null) and (`previous_business_status` is not null) and (`resulting_business_status` is not null) and (((`cause` = _utf8mb4'USER_CANCEL') and (`resulting_business_status` = _utf8mb4'CANCELLED')) or ((`cause` = _utf8mb4'APPROVAL_REJECT') and (`previous_business_status` = _utf8mb4'REJECTED') and (`resulting_business_status` = _utf8mb4'REJECTED'))))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `workflow_business_request` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '流程业务申请ID',
  `scope_type` varchar(16) NOT NULL COMMENT '作用域：PLATFORM/TENANT',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID，PLATFORM 为 NULL',
  `normalized_tenant_id` bigint GENERATED ALWAYS AS (ifnull(`tenant_id`,0)) STORED COMMENT '归一化租户键，避免 MySQL UNIQUE NULL 语义松散',
  `request_id` varchar(128) NOT NULL COMMENT '业务申请单号',
  `request_title` varchar(200) NOT NULL COMMENT '业务申请标题',
  `request_reason` text COMMENT '业务申请原因',
  `process_key` varchar(128) NOT NULL COMMENT '流程定义 key',
  `process_instance_id` varchar(128) DEFAULT NULL COMMENT 'Camunda 流程实例ID',
  `process_definition_id` varchar(255) DEFAULT NULL COMMENT 'Camunda 流程定义ID',
  `last_task_id` varchar(128) DEFAULT NULL COMMENT '最近审批任务ID',
  `last_task_key` varchar(128) DEFAULT NULL COMMENT '最近审批任务 key',
  `last_decision` varchar(32) DEFAULT NULL COMMENT '最近一次审批决策',
  `last_action_by` varchar(128) DEFAULT NULL COMMENT '最近一次操作人',
  `status` varchar(32) NOT NULL DEFAULT 'SUBMITTED' COMMENT '申请状态',
  `domain_resource_type` varchar(64) DEFAULT NULL COMMENT '业务资源类型',
  `domain_resource_id` varchar(128) DEFAULT NULL COMMENT '业务资源ID',
  `domain_status` varchar(64) DEFAULT NULL COMMENT '业务域状态',
  `payload_json` longtext NOT NULL COMMENT '提交时的业务载荷快照（脱敏）',
  `result_json` longtext COMMENT '审批/执行结果快照',
  `error_message` text COMMENT '失败原因',
  `created_by` varchar(128) DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` varchar(128) DEFAULT NULL,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `applied_at` datetime DEFAULT NULL,
  `completed_at` datetime DEFAULT NULL,
  `lock_version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本',
  `submitted_subject_id` bigint DEFAULT NULL,
  `submitted_input_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `submitted_input_keys` text,
  `submission_delegation_id` char(36) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `approval_delegation_id` char(36) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `approval_bindings` text,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_workflow_business_request_scope_request` (`scope_type`,`normalized_tenant_id`,`request_id`),
  UNIQUE KEY `uk_workflow_business_request_instance` (`process_instance_id`),
  KEY `idx_workflow_business_request_scope_updated` (`scope_type`,`normalized_tenant_id`,`updated_at`),
  KEY `idx_workflow_business_request_process_key` (`process_key`),
  KEY `idx_workflow_business_request_status` (`status`),
  CONSTRAINT `chk_workflow_business_delegation_binding` CHECK ((((`submitted_subject_id` is null) and (`submitted_input_hash` is null) and (`submitted_input_keys` is null) and (`submission_delegation_id` is null)) or ((`submitted_subject_id` > 0) and regexp_like(`submitted_input_hash`,_ascii'^[a-f0-9]{64}$') and (`submitted_input_keys` is not null)))),
  CONSTRAINT `chk_workflow_business_request_scope_tenant` CHECK ((((`scope_type` = _utf8mb4'PLATFORM') and (`tenant_id` is null)) or ((`scope_type` = _utf8mb4'TENANT') and (`tenant_id` is not null)))),
  CONSTRAINT `chk_workflow_business_request_scope_type` CHECK ((`scope_type` in (_utf8mb4'PLATFORM',_utf8mb4'TENANT'))),
  CONSTRAINT `chk_workflow_business_request_status` CHECK ((`status` in (_utf8mb4'PREPARED',_utf8mb4'SUBMITTED',_utf8mb4'START_FAILED',_utf8mb4'APPROVED_IN_STEP',_utf8mb4'REJECTED',_utf8mb4'APPLYING',_utf8mb4'APPLIED',_utf8mb4'COMPLETED',_utf8mb4'FAILED',_utf8mb4'CANCELLED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='流程业务申请单';

CREATE TABLE `workflow_governance_asset` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '治理资产ID',
  `scope_type` varchar(16) NOT NULL COMMENT '作用域：PLATFORM/TENANT',
  `tenant_id` bigint DEFAULT NULL COMMENT '租户ID，PLATFORM 为 NULL',
  `normalized_tenant_id` bigint GENERATED ALWAYS AS (ifnull(`tenant_id`,0)) STORED COMMENT '归一化租户键',
  `asset_type` varchar(32) NOT NULL COMMENT '资产类型：CONNECTOR/TEMPLATE/CONFIG',
  `asset_key` varchar(128) NOT NULL COMMENT '资产业务 key',
  `asset_name` varchar(200) NOT NULL COMMENT '资产名称',
  `action_code` varchar(32) NOT NULL COMMENT '审批动作',
  `version` int NOT NULL DEFAULT '1' COMMENT '资产版本',
  `status` varchar(32) NOT NULL COMMENT '资产状态',
  `payload_json` longtext NOT NULL COMMENT '审批通过时的业务载荷快照',
  `result_json` longtext COMMENT '执行结果快照',
  `created_by` varchar(128) DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_by` varchar(128) DEFAULT NULL,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `published_by` varchar(128) DEFAULT NULL,
  `published_at` datetime DEFAULT NULL,
  `lock_version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_workflow_governance_asset_version` (`scope_type`,`normalized_tenant_id`,`asset_type`,`asset_key`,`version`),
  KEY `idx_workflow_governance_asset_scope_updated` (`scope_type`,`normalized_tenant_id`,`updated_at`),
  KEY `idx_workflow_governance_asset_key` (`asset_type`,`asset_key`),
  CONSTRAINT `chk_workflow_governance_asset_scope_tenant` CHECK ((((`scope_type` = _utf8mb4'PLATFORM') and (`tenant_id` is null)) or ((`scope_type` = _utf8mb4'TENANT') and (`tenant_id` is not null)))),
  CONSTRAINT `chk_workflow_governance_asset_scope_type` CHECK ((`scope_type` in (_utf8mb4'PLATFORM',_utf8mb4'TENANT'))),
  CONSTRAINT `chk_workflow_governance_asset_type` CHECK ((`asset_type` in (_utf8mb4'CONNECTOR',_utf8mb4'TEMPLATE',_utf8mb4'CONFIG')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工作流治理资产';

CREATE TABLE `workflow_governance_asset_head` (
  `asset_type` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `asset_key` varchar(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `asset_id` bigint NOT NULL,
  `revision` bigint NOT NULL,
  PRIMARY KEY (`asset_type`,`asset_key`),
  KEY `fk_workflow_asset_head` (`asset_id`),
  CONSTRAINT `fk_workflow_asset_head` FOREIGN KEY (`asset_id`) REFERENCES `workflow_governance_asset` (`id`),
  CONSTRAINT `chk_workflow_asset_head_revision` CHECK ((`revision` > 0)),
  CONSTRAINT `chk_workflow_asset_head_type` CHECK ((`asset_type` in (_utf8mb4'CONNECTOR',_utf8mb4'TEMPLATE',_utf8mb4'CONFIG')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

SET FOREIGN_KEY_CHECKS=1;
