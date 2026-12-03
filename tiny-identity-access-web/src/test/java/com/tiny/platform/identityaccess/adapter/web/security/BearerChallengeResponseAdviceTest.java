package com.tiny.platform.identityaccess.adapter.web.security;

import com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class BearerChallengeResponseAdviceTest {
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new Probe()).setControllerAdvice(
        new BearerChallengeResponseAdvice(), new VerifiedCredentialExceptionHandler(), new PbacAuthorizationExceptionHandler()).build();

    @AfterEach void clearContext() { SecurityContextHolder.clearContext(); }

    @Test void credentialRejectedAfterAuthenticationChallengesTheBearer() throws Exception {
        authenticateBearer();
        mvc.perform(get("/revoked").header(HttpHeaders.AUTHORIZATION, "Bearer fixture"))
            .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("token_revoked"))
            .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\""));
    }

    @Test void privilegeDenialAndPolicyBoundaryKeepTheirOriginalReason() throws Exception {
        authenticateBearer();
        mvc.perform(get("/denied/NO_COMPLETE_AUTHORIZATION").header(HttpHeaders.AUTHORIZATION, "Bearer fixture"))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NO_COMPLETE_AUTHORIZATION"))
            .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"insufficient_scope\""));
        mvc.perform(get("/denied/SECURITY_BOUNDARY").header(HttpHeaders.AUTHORIZATION, "Bearer fixture"))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("SECURITY_BOUNDARY"))
            .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
        mvc.perform(get("/conflict").header(HttpHeaders.AUTHORIZATION, "Bearer fixture"))
            .andExpect(status().isConflict()).andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
    }

    @Test void sessionAndUnrelatedBearerHeaderDoNotReceiveAChallenge() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated("actor", null, List.of()));
        mvc.perform(get("/denied/NO_COMPLETE_AUTHORIZATION"))
            .andExpect(status().isForbidden()).andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
        mvc.perform(get("/revoked").header(HttpHeaders.AUTHORIZATION, "Bearer fixture"))
            .andExpect(status().isUnauthorized()).andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
    }

    private void authenticateBearer() {
        Jwt jwt = Jwt.withTokenValue("fixture").header("alg", "RS256").subject("actor").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }

    @Profile("bearer-challenge-test-probe")
    @RestController
    static class Probe {
        @GetMapping("/revoked") String revoked() { throw new VerifiedCredentialContext.Rejected("expired"); }

        @GetMapping("/denied/{reason}") String denied(@PathVariable("reason") String reason) {
            throw new PbacExecutionService.AuthorizationRejected(new PolicyModel.Decision(
                PolicyModel.Outcome.DENY, reason, Set.of(), Set.of(), Set.of()));
        }

        @GetMapping("/conflict") ProblemDetail conflict() {
            return ProblemDetail.forStatus(HttpStatus.CONFLICT);
        }
    }
}
