package com.tiny.platform.application.controller.dict;

import com.tiny.platform.core.dict.dto.DictItemCreateUpdateDto;
import com.tiny.platform.core.dict.dto.DictItemQueryDto;
import com.tiny.platform.core.dict.dto.DictItemResponseDto;
import com.tiny.platform.core.dict.dto.DictTypeCreateUpdateDto;
import com.tiny.platform.core.dict.dto.DictTypeQueryDto;
import com.tiny.platform.core.dict.dto.DictTypeResponseDto;


import com.tiny.platform.core.dict.pbac.PbacTenantDictionaryService;
import com.tiny.platform.core.dict.dto.TenantDictionaryCommands;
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

/**
 * Dict 控制器单元测试（参照 export 的 ExportControllerTest 结构）.
 */
class DictControllerTest {

    private static DictTypeResponseDto dictType(Long id, String code) {
        DictTypeResponseDto t = new DictTypeResponseDto();
        t.setId(id);
        t.setDictCode(code);
        t.setDictName(code + "-name");
        return t;
    }

    private static DictItemResponseDto dictItem(Long id, Long typeId, String value, String label) {
        DictItemResponseDto i = new DictItemResponseDto();
        i.setId(id);
        i.setDictTypeId(typeId);
        i.setValue(value);
        i.setLabel(label);
        return i;
    }

    @Nested
    class DictTypeEndpoints {

        @Test
        void getDictTypes_returnsPageFromService() {
            PbacTenantDictionaryService typeService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(typeService);
            DictTypeQueryDto query = new DictTypeQueryDto();
            Pageable pageable = PageRequest.of(0, 10);
            DictTypeResponseDto dto = new DictTypeResponseDto();
            dto.setId(1L);
            dto.setDictCode("STATUS");
            when(typeService.queryTypes(any(DictTypeQueryDto.class), eq(pageable)))
                    .thenReturn(new PageImpl<>(List.of(dto), pageable, 1));

            PageResponse<DictTypeResponseDto> body = controller.getDictTypes(query, pageable).getBody();

            assertThat(body).isNotNull();
            assertThat(body.getContent()).containsExactly(dto);
            verify(typeService).queryTypes(any(DictTypeQueryDto.class), eq(pageable));
        }

        @Test
        void getDictType_whenFound_returns200AndBody() {
            PbacTenantDictionaryService typeService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(typeService);
            DictTypeResponseDto type = dictType(2L, "COLOR");
            when(typeService.findTypeById(2L)).thenReturn(Optional.of(type));

            assertThat(controller.getDictType(2L).getBody()).isEqualTo(type);
            assertThat(controller.getDictType(2L).getStatusCode().value()).isEqualTo(200);
        }

        @Test
        void getDictType_whenNotFound_returns404() {
            PbacTenantDictionaryService typeService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(typeService);
            when(typeService.findTypeById(99L)).thenReturn(Optional.empty());

            assertThat(controller.getDictType(99L).getStatusCode().value()).isEqualTo(404);
            assertThat(controller.getDictType(99L).getBody()).isNull();
        }

        @Test
        void getDictTypeByCode_whenFound_returns200AndBody() {
            PbacTenantDictionaryService typeService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(typeService);
            DictTypeResponseDto type = dictType(2L, "COLOR");
            when(typeService.findTypeByCode("COLOR")).thenReturn(Optional.of(type));

            assertThat(controller.getDictTypeByCode("COLOR").getBody()).isEqualTo(type);
            assertThat(controller.getDictTypeByCode("COLOR").getStatusCode().value()).isEqualTo(200);
        }

        @Test
        void getDictTypeByCode_whenNotFound_returns404() {
            PbacTenantDictionaryService typeService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(typeService);
            when(typeService.findTypeByCode("NONE")).thenReturn(Optional.empty());

            assertThat(controller.getDictTypeByCode("NONE").getStatusCode().value()).isEqualTo(404);
        }

        @Test
        void createDictType_callsServiceAndReturns200WithBody() {
            PbacTenantDictionaryService typeService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(typeService);
            TenantDictionaryCommands.Type dto = new TenantDictionaryCommands.Type("CUSTOM","自定义",null,null,true,0);
            DictTypeResponseDto created = dictType(1L, "CUSTOM");
            when(typeService.createType(dto)).thenReturn(1L);

            var response = controller.createDictType(dto);
            assertThat(response.getBody()).isEqualTo(Map.of("id",1L));
            assertThat(response.getStatusCode().value()).isEqualTo(201);
            verify(typeService).createType(dto);
        }

        @Test
        void updateDictType_callsServiceAndReturns200WithBody() {
            PbacTenantDictionaryService typeService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(typeService);
            TenantDictionaryCommands.Type dto = new TenantDictionaryCommands.Type("CUSTOM","自定义",null,null,true,0);
            DictTypeResponseDto updated = dictType(2L, "CUSTOM");

            assertThat(controller.updateDictType(2L, dto).getBody()).isNull();
            verify(typeService).updateType(2L, dto);
        }

        @Test
        void deleteDictType_callsServiceDeleteAndReturns200() {
            PbacTenantDictionaryService typeService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(typeService);

            assertThat(controller.deleteDictType(3L).getStatusCode().value()).isEqualTo(204);
            verify(typeService).deleteType(3L);
        }

        @Test
        void batchDeleteDictTypes_callsServiceAndReturns200() {
            PbacTenantDictionaryService typeService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(typeService);
            List<Long> ids = List.of(1L, 2L);

            assertThat(controller.batchDeleteDictTypes(new TenantDictionaryCommands.Batch(ids)).getStatusCode().value()).isEqualTo(204);
            verify(typeService).batchDeleteTypes(new TenantDictionaryCommands.Batch(ids));
        }

        @Test
        void getVisibleDictTypes_returnsListFromService() {
            PbacTenantDictionaryService typeService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(typeService);
            DictTypeResponseDto type = dictType(1L, "STATUS");
            when(typeService.currentTypes()).thenReturn(List.of(type));

            assertThat(controller.getVisibleDictTypes().getBody()).containsExactly(type);
        }

    }

    @Nested
    class DictItemEndpoints {

        @Test
        void getDictItems_returnsPageFromService() {
            PbacTenantDictionaryService itemService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(itemService);
            DictItemQueryDto query = new DictItemQueryDto();
            Pageable pageable = PageRequest.of(0, 10);
            DictItemResponseDto dto = new DictItemResponseDto();
            dto.setId(1L);
            dto.setValue("1");
            when(itemService.queryItems(any(DictItemQueryDto.class), eq(pageable)))
                    .thenReturn(new PageImpl<>(List.of(dto), pageable, 1));

            PageResponse<DictItemResponseDto> body = controller.getDictItems(query, pageable).getBody();

            assertThat(body).isNotNull();
            assertThat(body.getContent()).containsExactly(dto);
            verify(itemService).queryItems(any(DictItemQueryDto.class), eq(pageable));
        }

        @Test
        void getDictItem_whenFound_returns200AndBody() {
            PbacTenantDictionaryService itemService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(itemService);
            DictItemResponseDto item = dictItem(2L, 10L, "A", "Alpha");
            when(itemService.findItemById(2L)).thenReturn(Optional.of(item));

            assertThat(controller.getDictItem(2L).getBody()).isEqualTo(item);
            assertThat(controller.getDictItem(2L).getStatusCode().value()).isEqualTo(200);
        }

        @Test
        void getDictItem_whenNotFound_returns404() {
            PbacTenantDictionaryService itemService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(itemService);
            when(itemService.findItemById(99L)).thenReturn(Optional.empty());

            assertThat(controller.getDictItem(99L).getStatusCode().value()).isEqualTo(404);
            assertThat(controller.getDictItem(99L).getBody()).isNull();
        }

        @Test
        void getDictItemsByType_returnsListFromService() {
            PbacTenantDictionaryService itemService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(itemService);
            DictItemResponseDto item = dictItem(1L, 10L, "A", "Alpha");
            when(itemService.findItemsByType(10L)).thenReturn(List.of(item));

            assertThat(controller.getDictItemsByType(10L).getBody()).containsExactly(item);
        }

        @Test
        void getDictItemsByCode_returnsListFromService() {
            PbacTenantDictionaryService itemService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(itemService);
            DictItemResponseDto item = dictItem(1L, 10L, "1", "启用");
            when(itemService.findItemsByCode("STATUS")).thenReturn(List.of(item));

            assertThat(controller.getDictItemsByCode("STATUS").getBody()).containsExactly(item);
        }

        @Test
        void getDictMap_returnsMapFromService() {
            PbacTenantDictionaryService itemService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(itemService);
            when(itemService.getDictMap("STATUS")).thenReturn(Map.of("1", "启用"));

            assertThat(controller.getDictMap("STATUS").getBody()).containsEntry("1", "启用");
        }

        @Test
        void getLabel_returnsLabelFromService() {
            PbacTenantDictionaryService itemService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(itemService);
            when(itemService.getLabel("STATUS", "1")).thenReturn("启用");

            assertThat(controller.getLabel("STATUS", "1").getBody()).isEqualTo("启用");
        }

        @Test
        void createDictItem_callsServiceAndReturns200WithBody() {
            PbacTenantDictionaryService itemService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(itemService);
            TenantDictionaryCommands.Item dto = new TenantDictionaryCommands.Item(10L,"X","项X",null,true,0);
            DictItemResponseDto created = dictItem(1L, 10L, "X", "项X");
            when(itemService.createItem(dto)).thenReturn(1L);

            assertThat(controller.createDictItem(dto).getBody()).isEqualTo(Map.of("id",1L));
            verify(itemService).createItem(dto);
        }

        @Test
        void updateDictItem_callsServiceAndReturns200WithBody() {
            PbacTenantDictionaryService itemService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(itemService);
            TenantDictionaryCommands.Item dto = new TenantDictionaryCommands.Item(10L,"X","项X",null,true,0);
            DictItemResponseDto updated = dictItem(2L, 10L, "X", "项X");

            assertThat(controller.updateDictItem(2L, dto).getBody()).isNull();
            verify(itemService).updateItem(2L, dto);
        }

        @Test
        void deleteDictItem_callsServiceDeleteAndReturns200() {
            PbacTenantDictionaryService itemService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(itemService);

            assertThat(controller.deleteDictItem(3L).getStatusCode().value()).isEqualTo(204);
            verify(itemService).deleteItem(3L);
        }

        @Test
        void batchDeleteDictItems_callsServiceAndReturns200() {
            PbacTenantDictionaryService itemService = mock(PbacTenantDictionaryService.class);
            DictController controller = new DictController(itemService);
            List<Long> ids = List.of(1L, 2L);

            assertThat(controller.batchDeleteDictItems(new TenantDictionaryCommands.Batch(ids)).getStatusCode().value()).isEqualTo(204);
            verify(itemService).batchDeleteItems(new TenantDictionaryCommands.Batch(ids));
        }
    }
}
