package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected;
import com.tiny.platform.accesscontrol.spring.pbac.TinyObjectAuthorizationManager;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class PbacAuthorizationExceptionHandler {
    @ExceptionHandler(AuthorizationRejected.class)
    public ProblemDetail rejected(AuthorizationRejected error) {
        return problem(error.decision().reason());
    }
    @ExceptionHandler(AuthorizationDeniedException.class)
    public ProblemDetail denied(AuthorizationDeniedException error) {
        return problem(error.getAuthorizationResult() instanceof TinyObjectAuthorizationManager.Rejected rejected
            ? rejected.decision().reason() : "ACCESS_DENIED");
    }
    private static ProblemDetail problem(String reason) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "当前操作未获得授权");
        problem.setTitle("权限不足");
        problem.setProperty("reason", reason);
        return problem;
    }
}
