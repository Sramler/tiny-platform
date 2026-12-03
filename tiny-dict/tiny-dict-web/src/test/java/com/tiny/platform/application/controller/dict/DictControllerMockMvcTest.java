package com.tiny.platform.application.controller.dict;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;
import com.tiny.platform.core.dict.dto.DictItemResponseDto;
import com.tiny.platform.core.dict.dto.DictTypeResponseDto;


import com.tiny.platform.core.dict.pbac.PbacTenantDictionaryService;
import com.tiny.platform.core.dict.dto.TenantDictionaryCommands;
import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.nio.charset.StandardCharsets;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Dict 控制器 MockMvc 测试（参照 export 的 ExportControllerMockMvcTest）.
 * 覆盖 HTTP 层、参数绑定与异常映射为 ProblemDetail。
 */
class DictControllerMockMvcTest {

    private final ObjectMapper objectMapper = JsonMapper.builder()
            .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();
    private PbacTenantDictionaryService dictTypeService;
    private PbacTenantDictionaryService dictItemService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        dictTypeService = Mockito.mock(PbacTenantDictionaryService.class);
        dictItemService = dictTypeService;
        DictController controller = new DictController(dictTypeService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new OAuthServerExceptionHandler())
                .setMessageConverters(
                        new JacksonJsonHttpMessageConverter(),
                        new StringHttpMessageConverter(StandardCharsets.UTF_8))
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .build();
    }

    @Nested
    class DictTypeHttp {

        @Test
        void getTypes_returns200AndPageJson() throws Exception {
            when(dictTypeService.queryTypes(any(), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 10), 0));

            mockMvc.perform(get("/dict/types")
                            .param("page", "0")
                            .param("size", "10"))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$.content").isArray())
                    .andExpect(jsonPath("$.totalElements").value(0));
        }

        @Test
        void getTypeById_whenFound_returns200AndBody() throws Exception {
            DictTypeResponseDto type = new DictTypeResponseDto();
            type.setId(1L);
            type.setDictCode("STATUS");
            type.setDictName("状态");
            when(dictTypeService.findTypeById(1L)).thenReturn(Optional.of(type));

            mockMvc.perform(get("/dict/types/1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(1))
                    .andExpect(jsonPath("$.dictCode").value("STATUS"))
                    .andExpect(jsonPath("$.dictName").value("状态"));
        }

        @Test
        void getTypeById_whenNotFound_returns404() throws Exception {
            when(dictTypeService.findTypeById(999L)).thenReturn(Optional.empty());

            mockMvc.perform(get("/dict/types/999"))
                    .andExpect(status().isNotFound());
        }

        @Test
        void getTypesCurrent_returns200AndArray() throws Exception {
            DictTypeResponseDto type = new DictTypeResponseDto();
            type.setId(1L);
            type.setDictCode("STATUS");
            when(dictTypeService.currentTypes()).thenReturn(List.of(type));

            mockMvc.perform(get("/dict/types/current"))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$[0].id").value(1))
                    .andExpect(jsonPath("$[0].dictCode").value("STATUS"));
        }

        @Test
        void postType_returns200AndBody() throws Exception {
            TenantDictionaryCommands.Type dto = new TenantDictionaryCommands.Type("CUSTOM","自定义",null,null,true,0);
            DictTypeResponseDto created = new DictTypeResponseDto();
            created.setId(1L);
            created.setDictCode("CUSTOM");
            created.setDictName("自定义");
            when(dictTypeService.createType(any(TenantDictionaryCommands.Type.class))).thenReturn(1L);

            mockMvc.perform(post("/dict/types")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsBytes(dto)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.id").value(1))
                    .andExpect(jsonPath("$.dictCode").doesNotExist());
        }

        @Test
        void whenServiceThrowsBusinessException_returnsProblemDetail() throws Exception {
            when(dictTypeService.queryTypes(any(), any()))
                    .thenThrow(new BusinessException(ErrorCode.FORBIDDEN, "缺少有效租户上下文"));

            mockMvc.perform(get("/dict/types").param("page", "0").param("size", "10"))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(403))
                    .andExpect(jsonPath("$.detail").value(containsString("租户")));
        }
    }

    @Nested
    class DictItemHttp {

        @Test
        void getItems_returns200AndPageJson() throws Exception {
            when(dictItemService.queryItems(any(), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 10), 0));

            mockMvc.perform(get("/dict/items")
                            .param("page", "0")
                            .param("size", "10"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content").isArray())
                    .andExpect(jsonPath("$.totalElements").value(0));
        }

        @Test
        void getItemById_whenFound_returns200AndBody() throws Exception {
            DictItemResponseDto item = new DictItemResponseDto();
            item.setId(1L);
            item.setDictTypeId(10L);
            item.setValue("A");
            item.setLabel("Alpha");
            when(dictItemService.findItemById(1L)).thenReturn(Optional.of(item));

            mockMvc.perform(get("/dict/items/1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(1))
                    .andExpect(jsonPath("$.value").value("A"))
                    .andExpect(jsonPath("$.label").value("Alpha"));
        }

        @Test
        void getItemById_whenNotFound_returns404() throws Exception {
            when(dictItemService.findItemById(999L)).thenReturn(Optional.empty());

            mockMvc.perform(get("/dict/items/999"))
                    .andExpect(status().isNotFound());
        }

        @Test
        void getItemsByCode_returns200AndArray() throws Exception {
            DictItemResponseDto item = new DictItemResponseDto();
            item.setId(1L);
            item.setValue("1");
            item.setLabel("启用");
            when(dictItemService.findItemsByCode("STATUS")).thenReturn(List.of(item));

            mockMvc.perform(get("/dict/items/code/STATUS"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].value").value("1"))
                    .andExpect(jsonPath("$[0].label").value("启用"));
        }

        @Test
        void getDictMap_returns200AndMap() throws Exception {
            when(dictItemService.getDictMap("STATUS")).thenReturn(Map.of("1", "启用", "0", "禁用"));

            mockMvc.perform(get("/dict/items/map/STATUS"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.1").value("启用"))
                    .andExpect(jsonPath("$.0").value("禁用"));
        }

        @Test
        void getLabel_returns200AndText() throws Exception {
            when(dictItemService.getLabel("STATUS", "1")).thenReturn("启用");

            mockMvc.perform(get("/dict/items/label/STATUS/1"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("启用")));
        }

        @Test
        void postItem_returns200AndBody() throws Exception {
            TenantDictionaryCommands.Item dto = new TenantDictionaryCommands.Item(10L,"X","项X",null,true,0);
            DictItemResponseDto created = new DictItemResponseDto();
            created.setId(1L);
            created.setDictTypeId(10L);
            created.setValue("X");
            created.setLabel("项X");
            when(dictItemService.createItem(any(TenantDictionaryCommands.Item.class))).thenReturn(1L);

            mockMvc.perform(post("/dict/items")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsBytes(dto)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.id").value(1))
                    .andExpect(jsonPath("$.value").doesNotExist());
        }

        @Test
        void deleteItem_returns200() throws Exception {
            mockMvc.perform(delete("/dict/items/1"))
                    .andExpect(status().isNoContent());
        }
    }
}
