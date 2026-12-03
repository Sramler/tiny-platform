package com.tiny.platform.infrastructure.export.config;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Import;

@AutoConfiguration
@ConditionalOnProperty(prefix = "tiny.export", name = "enabled", havingValue = "true", matchIfMissing = true)
@Import(ExportConfig.class)
public class ExportAutoConfiguration {
}
