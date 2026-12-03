package com.tiny.platform.identityaccess.adapter.web.security;

import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** A commit-time credential revocation must clear login state, never trigger permission-version retry. */
@org.springframework.core.annotation.Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
public class VerifiedCredentialExceptionHandler {
    @ExceptionHandler(VerifiedCredentialContext.Rejected.class)
    public ResponseEntity<Map<String,String>> revoked(VerifiedCredentialContext.Rejected rejected) {
        return ResponseEntity.status(401).header("Cache-Control","no-store")
                .body(Map.of("error","token_revoked","error_description","authenticated strong token state is no longer valid"));
    }
}
