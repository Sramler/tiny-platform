package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentEffects;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class RoleAssignmentEffectsExceptionHandler {
    @ExceptionHandler(RoleAssignmentEffects.ReviewRequired.class)
    public ProblemDetail review(RoleAssignmentEffects.ReviewRequired error) {
        var problem=ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,"请核对角色能力生效状态；确认后手动再次提交");
        problem.setProperty("code","ROLE_ASSIGNMENT_REVIEW_REQUIRED");
        problem.setProperty("roleAssignmentReview",error.report());
        return problem;
    }
}
