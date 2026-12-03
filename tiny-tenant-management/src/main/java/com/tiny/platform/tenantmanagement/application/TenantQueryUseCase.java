package com.tiny.platform.tenantmanagement.application;

import com.tiny.platform.tenantmanagement.application.dto.TenantRequestDto;
import com.tiny.platform.tenantmanagement.application.dto.TenantResponseDto;
import java.util.List;
import java.util.Optional;

/** Framework-independent tenant query boundary. */
public interface TenantQueryUseCase {

    TenantPage query(TenantRequestDto request, PageQuery pageQuery);

    Optional<TenantResponseDto> findViewById(Long tenantId);

    record PageQuery(int pageNumber, int pageSize, String sortProperty, boolean ascending) {
        public PageQuery {
            if(pageNumber<0||pageSize<1||pageSize>100||(long)pageNumber*pageSize>10000)throw new IllegalArgumentException("Bounded tenant page required");
        }
    }

    record TenantPage(
        List<TenantResponseDto> content,
        long totalElements,
        int totalPages,
        int pageNumber,
        int pageSize
    ) {
        public TenantPage {
            content = content == null ? List.of() : List.copyOf(content);
        }
    }
}
