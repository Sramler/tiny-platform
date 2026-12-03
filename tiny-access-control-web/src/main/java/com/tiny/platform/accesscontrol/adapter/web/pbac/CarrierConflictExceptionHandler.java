package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.application.controller.menu.MenuController;
import com.tiny.platform.application.controller.resource.UiActionController;
import com.tiny.platform.application.controller.resource.ApiEndpointController;
import com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.InvalidConfiguration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/** Preserve explicit carrier conflict statuses before the generic exception fallback. */
@RestControllerAdvice(assignableTypes = {MenuController.class, UiActionController.class, ApiEndpointController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class CarrierConflictExceptionHandler {
    @ExceptionHandler(InvalidConfiguration.class)
    public ResponseEntity<ProblemDetail> invalidConfiguration(InvalidConfiguration error) {
        var problem=ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,error.getMessage());
        problem.setTitle("资源配置不一致");
        problem.setProperty("code","INVALID_RESOURCE_CONFIGURATION");
        return ResponseEntity.badRequest().header("Cache-Control","no-store").body(problem);
    }
    @ExceptionHandler(ResponseStatusException.class)
    public ProblemDetail status(ResponseStatusException error) {
        return ProblemDetail.forStatusAndDetail(error.getStatusCode(),
            error.getReason() == null ? "资源状态已变化，请重新加载" : error.getReason());
    }
}
