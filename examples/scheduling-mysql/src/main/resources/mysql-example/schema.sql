CREATE TABLE `example_dataset` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '内部主键',
  `tenant_id` BIGINT NULL COMMENT '可信租户归属，NULL为平台域',
  `scope_key` BIGINT GENERATED ALWAYS AS (COALESCE(`tenant_id`,-1)) STORED COMMENT '仅用于空值作用域唯一性',
  `dataset_key` VARCHAR(64) NOT NULL COMMENT '隔离合成数据集标识',
  `business_date` DATE NOT NULL COMMENT '业务日期',
  `previous_date` DATE NOT NULL COMMENT '基线日期',
  `revision` INT NOT NULL COMMENT '不可变输入版本',
  `state` VARCHAR(16) NOT NULL COMMENT 'SEALED或CLEANING',
  UNIQUE KEY `uk_dataset_scope` (`scope_key`,`dataset_key`),
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_example_dataset_tenant` (`tenant_id`,`dataset_key`),
  CONSTRAINT `ck_example_dataset_tenant` CHECK (`tenant_id` IS NULL OR `tenant_id` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='封存数据集';

CREATE TABLE `example_business` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '内部主键',
  `tenant_id` BIGINT NULL COMMENT '可信租户归属，NULL为平台域',
  `scope_key` BIGINT GENERATED ALWAYS AS (COALESCE(`tenant_id`,-1)) STORED COMMENT '仅用于空值作用域唯一性',
  `dataset_key` VARCHAR(64) NOT NULL COMMENT '隔离合成数据集标识',
  `business_id` BIGINT NOT NULL COMMENT '业务主键',
  `amount_cent` BIGINT NOT NULL COMMENT '金额分',
  `text_value` TEXT NULL COMMENT '转义测试文本',
  UNIQUE KEY `uk_business_scope` (`scope_key`,`dataset_key`,`business_id`),
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_example_business_tenant` (`tenant_id`,`dataset_key`),
  CONSTRAINT `ck_example_business_tenant` CHECK (`tenant_id` IS NULL OR `tenant_id` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='前日合成业务基线';

CREATE TABLE `example_change` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '内部主键',
  `tenant_id` BIGINT NULL COMMENT '可信租户归属，NULL为平台域',
  `scope_key` BIGINT GENERATED ALWAYS AS (COALESCE(`tenant_id`,-1)) STORED COMMENT '仅用于空值作用域唯一性',
  `dataset_key` VARCHAR(64) NOT NULL COMMENT '隔离合成数据集标识',
  `sequence_no` BIGINT NOT NULL COMMENT '数据集内确定性顺序',
  `business_id` BIGINT NOT NULL COMMENT '业务主键',
  `operation` VARCHAR(8) NOT NULL COMMENT 'INSERT UPDATE DELETE',
  `amount_cent` BIGINT NOT NULL COMMENT '变更金额分',
  `text_value` TEXT NULL COMMENT '变更文本',
  UNIQUE KEY `uk_change_scope` (`scope_key`,`dataset_key`,`sequence_no`),
  KEY `idx_change_business` (`scope_key`,`dataset_key`,`business_id`,`sequence_no`),
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_example_change_tenant` (`tenant_id`,`dataset_key`),
  CONSTRAINT `ck_example_change_tenant` CHECK (`tenant_id` IS NULL OR `tenant_id` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='封存原始变更流水';

CREATE TABLE `example_increment` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '内部主键',
  `tenant_id` BIGINT NULL COMMENT '可信租户归属，NULL为平台域',
  `scope_key` BIGINT GENERATED ALWAYS AS (COALESCE(`tenant_id`,-1)) STORED COMMENT '仅用于空值作用域唯一性',
  `dataset_key` VARCHAR(64) NOT NULL COMMENT '隔离合成数据集标识',
  `batch_key` VARCHAR(64) NOT NULL COMMENT '不可变批次',
  `business_id` BIGINT NOT NULL COMMENT '业务主键',
  `amount_cent` BIGINT NOT NULL COMMENT '金额分',
  `text_value` TEXT NULL COMMENT '业务文本',
  `operation` VARCHAR(8) NOT NULL COMMENT 'INSERT UPDATE DELETE或FULL',
  `source_sequence` BIGINT NULL COMMENT '源流水序号',
  UNIQUE KEY `uk_increment_scope` (`scope_key`,`dataset_key`,`batch_key`,`business_id`),
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_example_increment_tenant` (`tenant_id`,`dataset_key`),
  CONSTRAINT `ck_example_increment_tenant` CHECK (`tenant_id` IS NULL OR `tenant_id` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='increment加工快照';

CREATE TABLE `example_full` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '内部主键',
  `tenant_id` BIGINT NULL COMMENT '可信租户归属，NULL为平台域',
  `scope_key` BIGINT GENERATED ALWAYS AS (COALESCE(`tenant_id`,-1)) STORED COMMENT '仅用于空值作用域唯一性',
  `dataset_key` VARCHAR(64) NOT NULL COMMENT '隔离合成数据集标识',
  `batch_key` VARCHAR(64) NOT NULL COMMENT '不可变批次',
  `business_id` BIGINT NOT NULL COMMENT '业务主键',
  `amount_cent` BIGINT NOT NULL COMMENT '金额分',
  `text_value` TEXT NULL COMMENT '业务文本',
  `operation` VARCHAR(8) NOT NULL COMMENT 'INSERT UPDATE DELETE或FULL',
  `source_sequence` BIGINT NULL COMMENT '源流水序号',
  UNIQUE KEY `uk_full_scope` (`scope_key`,`dataset_key`,`batch_key`,`business_id`),
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_example_full_tenant` (`tenant_id`,`dataset_key`),
  CONSTRAINT `ck_example_full_tenant` CHECK (`tenant_id` IS NULL OR `tenant_id` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='full加工快照';

CREATE TABLE `example_export_batch` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '内部主键',
  `tenant_id` BIGINT NULL COMMENT '可信租户归属，NULL为平台域',
  `scope_key` BIGINT GENERATED ALWAYS AS (COALESCE(`tenant_id`,-1)) STORED COMMENT '仅用于空值作用域唯一性',
  `dataset_key` VARCHAR(64) NOT NULL COMMENT '隔离合成数据集标识',
  `batch_key` VARCHAR(64) NOT NULL COMMENT '批次业务幂等键',
  `revision` INT NOT NULL COMMENT '输入版本',
  `kind` VARCHAR(16) NOT NULL COMMENT 'INCREMENT或FULL',
  `state` VARCHAR(32) NOT NULL COMMENT '快照文件交付阶段',
  `artifact_id` VARCHAR(128) NULL COMMENT '受管制品标识',
  `row_count` BIGINT NULL COMMENT '数据行数',
  `file_size` BIGINT NULL COMMENT '文件字节数',
  `sha256` CHAR(64) NULL COMMENT '文件摘要',
  UNIQUE KEY `uk_batch_scope` (`scope_key`,`dataset_key`,`batch_key`,`kind`),
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_example_export_batch_tenant` (`tenant_id`,`dataset_key`),
  CONSTRAINT `ck_example_export_batch_tenant` CHECK (`tenant_id` IS NULL OR `tenant_id` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='导出及接收批次';

CREATE TABLE `example_export_increment` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '内部主键',
  `tenant_id` BIGINT NULL COMMENT '可信租户归属，NULL为平台域',
  `scope_key` BIGINT GENERATED ALWAYS AS (COALESCE(`tenant_id`,-1)) STORED COMMENT '仅用于空值作用域唯一性',
  `dataset_key` VARCHAR(64) NOT NULL COMMENT '隔离合成数据集标识',
  `batch_key` VARCHAR(64) NOT NULL COMMENT '导出批次',
  `business_id` BIGINT NOT NULL COMMENT '业务主键',
  `amount_cent` BIGINT NOT NULL COMMENT '金额分',
  `text_value` TEXT NULL COMMENT '业务文本',
  `operation` VARCHAR(8) NOT NULL COMMENT '业务操作或FULL',
  `source_sequence` BIGINT NULL COMMENT '源流水序号',
  UNIQUE KEY `uk_export_increment_scope` (`scope_key`,`dataset_key`,`batch_key`,`business_id`),
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_example_export_increment_tenant` (`tenant_id`,`dataset_key`),
  CONSTRAINT `ck_example_export_increment_tenant` CHECK (`tenant_id` IS NULL OR `tenant_id` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='increment导出明细';

CREATE TABLE `example_export_full` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '内部主键',
  `tenant_id` BIGINT NULL COMMENT '可信租户归属，NULL为平台域',
  `scope_key` BIGINT GENERATED ALWAYS AS (COALESCE(`tenant_id`,-1)) STORED COMMENT '仅用于空值作用域唯一性',
  `dataset_key` VARCHAR(64) NOT NULL COMMENT '隔离合成数据集标识',
  `batch_key` VARCHAR(64) NOT NULL COMMENT '导出批次',
  `business_id` BIGINT NOT NULL COMMENT '业务主键',
  `amount_cent` BIGINT NOT NULL COMMENT '金额分',
  `text_value` TEXT NULL COMMENT '业务文本',
  `operation` VARCHAR(8) NOT NULL COMMENT '业务操作或FULL',
  `source_sequence` BIGINT NULL COMMENT '源流水序号',
  UNIQUE KEY `uk_export_full_scope` (`scope_key`,`dataset_key`,`batch_key`,`business_id`),
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_example_export_full_tenant` (`tenant_id`,`dataset_key`),
  CONSTRAINT `ck_example_export_full_tenant` CHECK (`tenant_id` IS NULL OR `tenant_id` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='full导出明细';

CREATE TABLE `example_remote_job` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '内部主键',
  `tenant_id` BIGINT NULL COMMENT '可信租户归属，NULL为平台域',
  `scope_key` BIGINT GENERATED ALWAYS AS (COALESCE(`tenant_id`,-1)) STORED COMMENT '仅用于空值作用域唯一性',
  `dataset_key` VARCHAR(64) NOT NULL COMMENT '隔离合成数据集标识',
  `job_key` VARCHAR(64) NOT NULL COMMENT '远端作业标识',
  `operation_key` VARCHAR(128) NOT NULL COMMENT '业务幂等标识',
  `request_hash` CHAR(64) NOT NULL COMMENT '不可变请求摘要',
  `phase` VARCHAR(32) NOT NULL COMMENT '执行阶段',
  `owner_id` VARCHAR(128) NULL COMMENT '实际执行所有者',
  `lease_until` DATETIME NULL COMMENT '观察租约，过期不代表退出',
  `request_json` JSON NOT NULL COMMENT '已校验业务参数，不含凭证',
  `result_json` JSON NULL COMMENT '业务结果摘要',
  `error_code` VARCHAR(64) NULL COMMENT '脱敏错误编码',
  UNIQUE KEY `uk_job_scope` (`scope_key`,`dataset_key`,`job_key`),
  UNIQUE KEY `uk_job_operation` (`scope_key`,`dataset_key`,`operation_key`),
  KEY `idx_job_phase` (`phase`,`lease_until`),
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_example_remote_job_tenant` (`tenant_id`,`dataset_key`),
  CONSTRAINT `ck_example_remote_job_tenant` CHECK (`tenant_id` IS NULL OR `tenant_id` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='持久化远端作业';

CREATE TABLE `example_callback_outbox` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '内部主键',
  `tenant_id` BIGINT NULL COMMENT '可信租户归属，NULL为平台域',
  `scope_key` BIGINT GENERATED ALWAYS AS (COALESCE(`tenant_id`,-1)) STORED COMMENT '仅用于空值作用域唯一性',
  `dataset_key` VARCHAR(64) NOT NULL COMMENT '隔离合成数据集标识',
  `job_key` VARCHAR(64) NOT NULL COMMENT '已归属作业',
  `event_key` VARCHAR(64) NOT NULL COMMENT '幂等事件',
  `state` VARCHAR(16) NOT NULL COMMENT 'PENDING或ACKNOWLEDGED',
  `payload` JSON NOT NULL COMMENT '不含认证秘密的结果载荷',
  `next_attempt_at` DATETIME NULL COMMENT '下次投递时间',
  UNIQUE KEY `uk_outbox_scope` (`scope_key`,`dataset_key`,`event_key`),
  KEY `idx_outbox_due` (`state`,`next_attempt_at`),
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_example_callback_outbox_tenant` (`tenant_id`,`dataset_key`),
  CONSTRAINT `ck_example_callback_outbox_tenant` CHECK (`tenant_id` IS NULL OR `tenant_id` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='持久化结果通知';

CREATE TABLE `example_receipt` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '内部主键',
  `tenant_id` BIGINT NULL COMMENT '可信租户归属，NULL为平台域',
  `scope_key` BIGINT GENERATED ALWAYS AS (COALESCE(`tenant_id`,-1)) STORED COMMENT '仅用于空值作用域唯一性',
  `dataset_key` VARCHAR(64) NOT NULL COMMENT '隔离合成数据集标识',
  `receipt_key` VARCHAR(64) NOT NULL COMMENT '回执标识',
  `batch_key` VARCHAR(64) NOT NULL COMMENT '交付批次',
  `sha256` CHAR(64) NOT NULL COMMENT '已接收摘要',
  `row_count` BIGINT NOT NULL COMMENT '已校验行数',
  UNIQUE KEY `uk_receipt_scope` (`scope_key`,`dataset_key`,`batch_key`),
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_example_receipt_tenant` (`tenant_id`,`dataset_key`),
  CONSTRAINT `ck_example_receipt_tenant` CHECK (`tenant_id` IS NULL OR `tenant_id` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='接收结果回执';

CREATE TABLE `example_received_row` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '内部主键',
  `tenant_id` BIGINT NULL COMMENT '可信租户归属，NULL为平台域',
  `scope_key` BIGINT GENERATED ALWAYS AS (COALESCE(`tenant_id`,-1)) STORED COMMENT '仅用于空值作用域唯一性',
  `dataset_key` VARCHAR(64) NOT NULL COMMENT '隔离合成数据集标识',
  `receipt_key` VARCHAR(64) NOT NULL COMMENT '所属回执',
  `business_id` BIGINT NOT NULL COMMENT '业务主键',
  `amount_cent` BIGINT NOT NULL COMMENT '金额分',
  `text_value` TEXT NULL COMMENT '业务文本',
  `operation` VARCHAR(8) NOT NULL COMMENT '业务操作',
  UNIQUE KEY `uk_received_scope` (`scope_key`,`dataset_key`,`receipt_key`,`business_id`),
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_example_received_row_tenant` (`tenant_id`,`dataset_key`),
  CONSTRAINT `ck_example_received_row_tenant` CHECK (`tenant_id` IS NULL OR `tenant_id` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='模拟下游接收内容';

