ALTER TABLE `example_callback_outbox`
  ADD COLUMN `instance_id` BIGINT NULL COMMENT '平台实例标识',
  ADD COLUMN `attempt` INT NULL COMMENT '平台执行尝试',
  ADD COLUMN `transport` VARCHAR(8) NULL COMMENT 'HTTP或GRPC',
  ADD COLUMN `token_cipher` TEXT NULL COMMENT 'AES-GCM回调凭证密文，不进入payload',
  ADD COLUMN `delivery_count` INT NOT NULL DEFAULT 0 COMMENT '有界投递次数';
