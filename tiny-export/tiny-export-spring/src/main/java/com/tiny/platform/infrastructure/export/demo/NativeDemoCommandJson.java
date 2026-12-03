package com.tiny.platform.infrastructure.export.demo;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Objects;
import tools.jackson.databind.ObjectMapper;

/** Complete command definitions preserve null fields; HTTP display inclusion is not a storage contract. */
final class NativeDemoCommandJson {
    private NativeDemoCommandJson() {}
    static ObjectMapper preservingFields(ObjectMapper mapper) {
        return Objects.requireNonNull(mapper).rebuild()
            .changeDefaultPropertyInclusion(ignored -> JsonInclude.Value.construct(JsonInclude.Include.ALWAYS, JsonInclude.Include.ALWAYS))
            .build();
    }
}
