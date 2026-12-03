package com.tiny.platform.infrastructure.idempotent.console.dto;

import java.util.List;
import org.springframework.data.domain.Page;

/** Stable console pagination contract that does not depend on the OAuth host DTO layer. */
public record IdempotentPage<T>(List<T> content, long totalElements, int totalPages, int pageNumber, int pageSize) {
    public static <T> IdempotentPage<T> from(Page<T> page) {
        return new IdempotentPage<>(page.getContent(), page.getTotalElements(), page.getTotalPages(),
                page.getNumber(), page.getSize());
    }

    public List<T> getContent() {
        return content;
    }
}
