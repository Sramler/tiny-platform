package com.tiny.platform.application.controller.dict;

import com.tiny.platform.core.dict.dto.PlatformDictionaryCommands;
import com.tiny.platform.core.dict.dto.DictItemQueryDto;
import com.tiny.platform.core.dict.dto.DictItemResponseDto;
import com.tiny.platform.core.dict.dto.DictTypeQueryDto;
import com.tiny.platform.core.dict.dto.DictTypeResponseDto;
import com.tiny.platform.core.dict.dto.PlatformDictOverrideDetailDto;
import com.tiny.platform.core.dict.dto.PlatformDictOverrideSummaryDto;
import com.tiny.platform.core.dict.pbac.PbacPlatformDictionaryService;
import com.tiny.platform.infrastructure.core.dto.PageResponse;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlatformDictControllerTest {

    private static DictTypeResponseDto dictType(Long id, String code) {
        DictTypeResponseDto t = new DictTypeResponseDto();
        t.setId(id);
        t.setDictCode(code);
        t.setDictName(code + "-name");
        t.setRecordTenantId(null);
        return t;
    }

    private static DictItemResponseDto dictItem(Long id, Long typeId, String value, String label) {
        DictItemResponseDto i = new DictItemResponseDto();
        i.setId(id);
        i.setDictTypeId(typeId);
        i.setValue(value);
        i.setLabel(label);
        i.setRecordTenantId(null);
        return i;
    }

    @Nested
    class DictTypeEndpoints {

        @Test
        void getDictTypes_returnsPageFromService() {
            PbacPlatformDictionaryService service = mock(PbacPlatformDictionaryService.class);
            PlatformDictController controller = new PlatformDictController(service);
            DictTypeQueryDto query = new DictTypeQueryDto();
            Pageable pageable = PageRequest.of(0, 10);
            DictTypeResponseDto dto = new DictTypeResponseDto();
            dto.setId(1L);
            dto.setDictCode("STATUS");
            when(service.queryTypes(any(DictTypeQueryDto.class), eq(pageable)))
                    .thenReturn(new PageImpl<>(List.of(dto), pageable, 1));

            PageResponse<DictTypeResponseDto> body = controller.getDictTypes(query, pageable).getBody();

            assertThat(body).isNotNull();
            assertThat(body.getContent()).containsExactly(dto);
            verify(service).queryTypes(any(DictTypeQueryDto.class), eq(pageable));
        }

        @Test
        void createDictType_callsService() {
            PbacPlatformDictionaryService service = mock(PbacPlatformDictionaryService.class);
            PlatformDictController controller = new PlatformDictController(service);
            var dto = new PlatformDictionaryCommands.Type("STATUS","状态",null,null,true,0);
            DictTypeResponseDto created = dictType(1L, "STATUS");
            when(service.createType(dto)).thenReturn(1L);

            assertThat(controller.createDictType(dto).getBody()).isEqualTo(Map.of("id",1L));
            verify(service).createType(dto);
        }

        @Test
        void getTypeOverrideSummaries_returnsServiceResult() {
            PbacPlatformDictionaryService service = mock(PbacPlatformDictionaryService.class);
            PlatformDictController controller = new PlatformDictController(service);
            PlatformDictOverrideSummaryDto dto = new PlatformDictOverrideSummaryDto();
            dto.setTenantId(7L);
            dto.setOverriddenCount(2);
            when(service.findTypeOverrideSummaries(10L)).thenReturn(List.of(dto));

            List<PlatformDictOverrideSummaryDto> body = controller.getTypeOverrideSummaries(10L).getBody();

            assertThat(body).isNotNull();
            assertThat(body).hasSize(1);
            assertThat(body.get(0).getTenantId()).isEqualTo(7L);
        }

        @Test
        void getDictTypeByCode_whenFound_returnsBody() {
            PbacPlatformDictionaryService service = mock(PbacPlatformDictionaryService.class);
            PlatformDictController controller = new PlatformDictController(service);
            DictTypeResponseDto type = dictType(1L, "STATUS");
            when(service.findTypeByCode("STATUS")).thenReturn(Optional.of(type));

            assertThat(controller.getDictTypeByCode("STATUS").getBody()).isEqualTo(type);
        }
    }

    @Nested
    class DictItemEndpoints {

        @Test
        void getDictItems_returnsPageFromService() {
            PbacPlatformDictionaryService service = mock(PbacPlatformDictionaryService.class);
            PlatformDictController controller = new PlatformDictController(service);
            DictItemQueryDto query = new DictItemQueryDto();
            Pageable pageable = PageRequest.of(0, 10);
            DictItemResponseDto dto = new DictItemResponseDto();
            dto.setId(1L);
            dto.setValue("1");
            when(service.queryItems(any(DictItemQueryDto.class), eq(pageable)))
                    .thenReturn(new PageImpl<>(List.of(dto), pageable, 1));

            PageResponse<DictItemResponseDto> body = controller.getDictItems(query, pageable).getBody();

            assertThat(body).isNotNull();
            assertThat(body.getContent()).containsExactly(dto);
            verify(service).queryItems(any(DictItemQueryDto.class), eq(pageable));
        }

        @Test
        void getDictMap_returnsMapFromService() {
            PbacPlatformDictionaryService service = mock(PbacPlatformDictionaryService.class);
            PlatformDictController controller = new PlatformDictController(service);
            when(service.getDictMap("STATUS")).thenReturn(Map.of("1", "启用"));

            assertThat(controller.getDictMap("STATUS").getBody()).containsEntry("1", "启用");
        }

        @Test
        void createDictItem_callsService() {
            PbacPlatformDictionaryService service = mock(PbacPlatformDictionaryService.class);
            PlatformDictController controller = new PlatformDictController(service);
            var dto = new PlatformDictionaryCommands.Item(10L,"A","Alpha",null,true,0);
            DictItemResponseDto created = dictItem(1L, 10L, "A", "Alpha");
            when(service.createItem(dto)).thenReturn(1L);

            assertThat(controller.createDictItem(dto).getBody()).isEqualTo(Map.of("id",1L));
            verify(service).createItem(dto);
        }

        @Test
        void getTypeOverrideDetails_returnsServiceResult() {
            PbacPlatformDictionaryService service = mock(PbacPlatformDictionaryService.class);
            PlatformDictController controller = new PlatformDictController(service);
            PlatformDictOverrideDetailDto dto = new PlatformDictOverrideDetailDto();
            dto.setValue("ENABLED");
            dto.setStatus("OVERRIDDEN");
            when(service.findTypeOverrideDetails(10L, 7L)).thenReturn(List.of(dto));

            List<PlatformDictOverrideDetailDto> body = controller.getTypeOverrideDetails(10L, 7L).getBody();

            assertThat(body).isNotNull();
            assertThat(body).hasSize(1);
            assertThat(body.get(0).getStatus()).isEqualTo("OVERRIDDEN");
        }
    }
}
