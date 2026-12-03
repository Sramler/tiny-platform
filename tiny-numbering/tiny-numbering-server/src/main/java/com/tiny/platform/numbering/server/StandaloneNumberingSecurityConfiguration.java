package com.tiny.platform.numbering.server;

import com.tiny.platform.core.oauth.security.NativeJwtCredentialAdmission;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.springframework.context.annotation.*;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.filter.OncePerRequestFilter;

/** Standalone host accepts signed bearer API requests; the browser BFF remains in the platform host. */
@Configuration(proxyBeanMethods=false)
public class StandaloneNumberingSecurityConfiguration {
    @Bean public SecurityFilterChain numberingSecurity(HttpSecurity http,NativeJwtCredentialAdmission admission,com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort riskFacts)throws Exception {
        var boundary=new OncePerRequestFilter(){
            protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)throws ServletException,IOException {
                var authentication=SecurityContextHolder.getContext().getAuthentication();
                admission.clear();
                try{
                    // Capture before admission clears the servlet's resource-server principal.
                    if(authentication instanceof JwtAuthenticationToken bearer){try(var scope=admission.bind(bearer.getToken());var risk=com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPip.bind(riskFacts)){chain.doFilter(request,response);}}
                    else if(request.getRequestURI().equals("/actuator/health"))chain.doFilter(request,response);
                    else revoked(response);
                }catch(VerifiedCredentialContext.Rejected rejected){revoked(response);}finally{admission.clear();}
            }
        };
        http.sessionManagement(session->session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .csrf(csrf->csrf.disable()).authorizeHttpRequests(authorize->authorize.requestMatchers("/actuator/health").permitAll().anyRequest().authenticated())
            .oauth2ResourceServer(oauth->oauth.jwt(Customizer.withDefaults())).addFilterAfter(boundary,BearerTokenAuthenticationFilter.class);
        return http.build();
    }
    private static void revoked(HttpServletResponse response)throws IOException {response.setStatus(401);response.setHeader("Cache-Control","no-store");response.setContentType("application/json");response.getWriter().write("{\"error\":\"token_revoked\"}");}
}
