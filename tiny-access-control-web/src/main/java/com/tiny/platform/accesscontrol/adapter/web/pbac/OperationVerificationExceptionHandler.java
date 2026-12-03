package com.tiny.platform.accesscontrol.adapter.web.pbac;
import com.tiny.platform.accesscontrol.application.pbac.OperationVerification;
import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestControllerAdvice
@Order(-100)
public final class OperationVerificationExceptionHandler {
    @ExceptionHandler(OperationVerification.Required.class)
    public ResponseEntity<?> required(OperationVerification.Required failure){return ResponseEntity.status(428).cacheControl(CacheControl.noStore()).body(Map.of("code","OPERATION_VERIFICATION_REQUIRED","action",failure.requirement().action(),"revision",failure.requirement().revision(),"message",failure.getMessage()));}
}
