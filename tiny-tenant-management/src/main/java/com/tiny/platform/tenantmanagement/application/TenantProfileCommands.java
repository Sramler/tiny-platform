package com.tiny.platform.tenantmanagement.application;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Explicit profile delta; absent means unchanged, null explicitly clears a nullable field. */
public interface TenantProfileCommands {
    record Update(String expectedRevision,Map<String,Object> fields) {
        public Update {
            if(expectedRevision==null||!expectedRevision.matches("0|[1-9][0-9]{0,18}")||Long.parseLong(expectedRevision)<0)throw new IllegalArgumentException("Canonical expected revision required");
            Objects.requireNonNull(fields,"Profile delta required");
            fields=Collections.unmodifiableMap(new LinkedHashMap<>(fields));
        }
    }
    com.tiny.platform.tenantmanagement.application.dto.TenantResponseDto readForEdit(Long tenantId);
    void update(Long tenantId,Update command);
}
