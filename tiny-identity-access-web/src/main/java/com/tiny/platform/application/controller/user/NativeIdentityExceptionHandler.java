package com.tiny.platform.application.controller.user;
import com.tiny.platform.identityaccess.application.port.NativeIdentityCommands;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
/** Domain revision conflicts do not turn infrastructure/audit failures into successful retry responses. */
@RestControllerAdvice(assignableTypes={NativeIdentityController.class,NativeTotpController.class,UserController.class})
@org.springframework.core.annotation.Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE+10)
public final class NativeIdentityExceptionHandler {
 @ExceptionHandler(NativeIdentityCommands.Conflict.class) public ResponseEntity<ProblemDetail> conflict(){return problem(HttpStatus.CONFLICT,"identity_revision_conflict","对象或命令版本已变化，请重新读取");}
 @ExceptionHandler(VerifiedCredentialContext.Rejected.class) public ResponseEntity<ProblemDetail> authentication(){return problem(HttpStatus.UNAUTHORIZED,"reauthentication_required","当前原始认证已失效，请重新登录");}
 @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class) public ResponseEntity<ProblemDetail> denied(){return problem(HttpStatus.FORBIDDEN,"authorization_denied","当前操作未获得授权");}
 @ExceptionHandler(IllegalArgumentException.class) public ResponseEntity<ProblemDetail> invalid(){return problem(HttpStatus.BAD_REQUEST,"invalid_identity_command","权限命令格式无效");}
 private static ResponseEntity<ProblemDetail> problem(HttpStatus status,String code,String message){var body=ProblemDetail.forStatusAndDetail(status,message);body.setProperty("code",code);return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);}
}
