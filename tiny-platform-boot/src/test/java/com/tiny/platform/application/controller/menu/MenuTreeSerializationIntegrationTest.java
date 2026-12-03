package com.tiny.platform.application.controller.menu;

import com.tiny.platform.core.oauth.config.jackson.JacksonConfig;
import com.tiny.platform.infrastructure.auth.resource.dto.ResourceResponseDto;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        classes = MenuTreeSerializationIntegrationTest.TestApp.class
)
@AutoConfigureMockMvc(addFilters = false)
class MenuTreeSerializationIntegrationTest {

    @SpringBootConfiguration
    @Import({
            JacksonConfig.class,
            MenuController.class,
            HttpMessageConvertersAutoConfiguration.class,
            WebMvcAutoConfiguration.class
    })
    static class TestApp {
        @org.springframework.context.annotation.Bean
        com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration menuAdministration() {
            return org.mockito.Mockito.mock(com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration.class,
                org.mockito.Mockito.withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        }

    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RequestMappingHandlerAdapter requestMappingHandlerAdapter;

    @MockitoBean
    private com.tiny.platform.application.controller.menu.runtime.MenuRuntimeTreeService runtime;

    @Autowired
    private com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration administration;

    @Test
    void sysMenusTreeShouldSerializeAsPlainJsonArrayWithoutJackson3TypeWrappers() throws Exception {
        when(runtime.loadRuntimeTree(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any())).thenReturn(new com.tiny.platform.application.controller.menu.runtime.MenuRuntimeTreeSnapshot(List.of(directoryWithChildMenu()),"\"v1\"","m1","p1","k1",false,false));

        String body = mockMvc.perform(get("/sys/menus/tree"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(body)
                .contains("\"name\":\"system\"")
                .contains("\"children\":[")
                .contains("\"name\":\"tenant\"")
                .doesNotContain("java.util.ArrayList")
                .doesNotContain("\"@class\"");
    }

    @Test
    void webMvcShouldRegisterJackson3HttpMessageConverterForRegularControllers() {
        List<String> converterClassNames = requestMappingHandlerAdapter.getMessageConverters().stream()
                .map(HttpMessageConverter::getClass)
                .map(Class::getName)
                .toList();

        assertThat(converterClassNames)
                .contains("org.springframework.http.converter.json.JacksonJsonHttpMessageConverter")
                .doesNotContain("org.springframework.http.converter.json.MappingJackson2HttpMessageConverter");
    }

    private ResourceResponseDto directoryWithChildMenu() {
        ResourceResponseDto child = new ResourceResponseDto();
        child.setId(646L);
        child.setName("tenant");
        child.setTitle("租户管理");
        child.setUrl("/system/tenant");
        child.setPermission("system:tenant:list");
        child.setType(1);
        child.setLeaf(true);
        child.setEnabled(true);
        child.setChildren(List.of());

        ResourceResponseDto root = new ResourceResponseDto();
        root.setId(312L);
        root.setName("system");
        root.setTitle("系统管理");
        root.setUrl("/system");
        root.setPermission("system:tenant:list");
        root.setType(0);
        root.setLeaf(false);
        root.setEnabled(true);
        root.setChildren(List.of(child));
        return root;
    }
}
