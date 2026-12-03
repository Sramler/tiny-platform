package com.tiny.platform.application.controller.resource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
@TestConfiguration @EnableWebSecurity
public class ResourceControllerRbacTestConfig {
    @Bean SecurityFilterChain testSecurityFilterChain(HttpSecurity http)throws Exception{
        return http.csrf(csrf->csrf.disable()).authorizeHttpRequests(auth->auth
            .requestMatchers(request->com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("UiActionNavigation").resolve(request).isPresent())
            .access(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("UiActionNavigation"))
            .requestMatchers(request->com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("Carrier").resolve(request).isPresent())
            .access(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("Carrier")).anyRequest().denyAll()).build();
    }
}
