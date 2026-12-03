package com.tiny.platform.application.controller.audit;

import com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/sys/audit/authentication")
public class AuthenticationAuditController extends AuthenticationAuditQueryController {
    public AuthenticationAuditController(AuthenticationAuditQueries queries) {super(queries,AuthenticationAuditQueries.Domain.TENANT);}
}
