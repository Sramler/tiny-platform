package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.application.controller.pbac.PolicyPublicationController;
import com.tiny.platform.accesscontrol.adapter.web.api.PolicyPublicationUseCase.PublicationConflict;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = PolicyPublicationController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class PolicyPublicationExceptionHandler {
    @ExceptionHandler(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class)
    public ProblemDetail originalRejected(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected error){
        var problem=ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED,"原始认证已失效或到期，请重新认证");problem.setProperty("code","token_revoked");return problem;
    }
    @ExceptionHandler(AccessDeniedException.class)
    public ProblemDetail denied(AccessDeniedException error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "当前身份、授权或策略提案状态不允许此操作");
    }
    @ExceptionHandler(PublicationConflict.class)
    public ProblemDetail conflict(PublicationConflict error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "策略版本已经变化，请重新审阅并提交提案");
    }
    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail invalid(IllegalArgumentException error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "策略提案格式、标识或分页参数无效");
    }
}
