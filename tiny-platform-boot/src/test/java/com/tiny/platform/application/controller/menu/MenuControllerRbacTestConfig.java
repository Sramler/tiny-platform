package com.tiny.platform.application.controller.menu;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
@TestConfiguration
@Profile("rbac-test")
@EnableWebSecurity
public class MenuControllerRbacTestConfig {
    @Bean public SecurityFilterChain testSecurityFilterChain(HttpSecurity http) throws Exception {
        http.csrf(csrf->csrf.disable()).authorizeHttpRequests(c->c
            .requestMatchers(request->com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("Menu").resolve(request).isPresent())
            .access(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("Menu"))
            .anyRequest().denyAll());return http.build();
    }
}
