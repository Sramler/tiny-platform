package com.tiny.platform.application.controller.idempotent;

import com.tiny.platform.application.controller.dict.DictController;
import com.tiny.platform.application.controller.menu.MenuController;
import com.tiny.platform.application.controller.role.RoleController;
import com.tiny.platform.application.controller.user.UserController;
import com.tiny.platform.application.oauth.workflow.ProcessController;
import com.tiny.platform.core.dict.dto.DictItemCreateUpdateDto;
import com.tiny.platform.core.dict.dto.DictTypeCreateUpdateDto;
import com.tiny.platform.application.controller.role.RoleDefinitionRequest;
import com.tiny.platform.infrastructure.auth.user.dto.UserCreateUpdateDto;
import com.tiny.platform.infrastructure.idempotent.sdk.annotation.Idempotent;
import com.tiny.platform.infrastructure.scheduling.controller.SchedulingController;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;

import java.lang.reflect.Method;
import java.security.Principal;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ControllerIdempotencyAnnotationTest {

    @Test
    void create_and_update_endpoints_should_require_idempotency() throws Exception {
        assertIdempotent(UserController.class.getDeclaredMethod("create", UserCreateUpdateDto.class));
        assertIdempotent(UserController.class.getDeclaredMethod("update", Long.class, UserCreateUpdateDto.class));

        org.junit.jupiter.api.Assertions.assertNull(RoleController.class.getDeclaredMethod("create", RoleDefinitionRequest.class).getAnnotation(Idempotent.class));
        org.junit.jupiter.api.Assertions.assertNull(RoleController.class.getDeclaredMethod("update", Long.class, RoleDefinitionRequest.class).getAnnotation(Idempotent.class));
        org.junit.jupiter.api.Assertions.assertNull(RoleController.class.getDeclaredMethod("delete", Long.class).getAnnotation(Idempotent.class));


        // Every PBAC invocation must reach the current final PEP, including retries.
        for (Class<?> controller : java.util.List.of(MenuController.class,
                com.tiny.platform.application.controller.resource.UiActionController.class,
                com.tiny.platform.application.controller.resource.ApiEndpointController.class)) {
            for (Method method : controller.getDeclaredMethods()) {
                assertThat(method.getAnnotation(Idempotent.class)).as(method.toGenericString()).isNull();
            }
        }

        // Final PBAC dictionary commands must reauthorize; response caching cannot bypass the PEP.
        for(Method method:DictController.class.getDeclaredMethods()) {
            assertThat(method.getAnnotation(Idempotent.class)).isNull();
        }

        for(Method method:com.tiny.platform.infrastructure.scheduling.controller.SchedulingTaskTypeCommandController.class.getDeclaredMethods()) assertThat(method.getAnnotation(Idempotent.class)).isNull();
        for(Method method:com.tiny.platform.infrastructure.scheduling.controller.SchedulingChainVersionCommandController.class.getDeclaredMethods()) assertThat(method.getAnnotation(Idempotent.class)).isNull();
        for(Method method:com.tiny.platform.infrastructure.scheduling.controller.SchedulingChainViewportController.class.getDeclaredMethods()) assertThat(method.getAnnotation(Idempotent.class)).isNull();
        // Persistent command receipts retain identity and require current authorization on every retry.
        for (Method method : SchedulingController.class.getDeclaredMethods()) {
            assertThat(method.getAnnotation(Idempotent.class)).as(method.toGenericString()).isNull();
        }
        for (Class<?> controller : java.util.List.of(
                com.tiny.platform.infrastructure.scheduling.controller.SchedulingRuntimeCommandController.class,
                com.tiny.platform.tenantmanagement.adapter.web.TenantController.class)) {
            for (Method method : controller.getDeclaredMethods()) {
                assertThat(method.getAnnotation(Idempotent.class)).as(method.toGenericString()).isNull();
            }
        }

        // PBAC workflow methods reauthorize every invocation; cached responses must not bypass the PEP.
        for(Method method:ProcessController.class.getDeclaredMethods()) {
            assertThat(method.getAnnotation(Idempotent.class)).as(method.toGenericString()).isNull();
        }
    }

    private static void assertIdempotent(Method method) {
        Idempotent idempotent = method.getAnnotation(Idempotent.class);
        assertThat(idempotent)
            .as(method.toGenericString())
            .isNotNull();
        assertThat(idempotent.key()).isEqualTo("#request.getHeader('X-Idempotency-Key')");
        assertThat(idempotent.failOpen()).isFalse();
    }
}
