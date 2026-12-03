package com.tiny.platform.application.controller.audit;

import com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/platform/audit/authentication")
public class PlatformAuthenticationAuditController extends AuthenticationAuditQueryController {
    public PlatformAuthenticationAuditController(AuthenticationAuditQueries queries) {super(queries,AuthenticationAuditQueries.Domain.PLATFORM);}
}
