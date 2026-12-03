package com.tiny.platform.infrastructure.scheduling.controller;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import com.tiny.platform.accesscontrol.adapter.web.pbac.*;
@TestConfiguration @Profile("rbac-test") @EnableWebSecurity
public class SchedulingControllerRbacTestConfig {
 @Bean public SecurityFilterChain testSecurityFilterChain(HttpSecurity http)throws Exception{
  http.csrf(csrf->csrf.disable()).authorizeHttpRequests(c->c
    .requestMatchers(request->com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("SchedulingRuntime").resolve(request).isPresent()).access(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("SchedulingRuntime"))
    .requestMatchers(request->com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("SchedulingDispatch").resolve(request).isPresent()).access(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("SchedulingDispatch"))
    .anyRequest().authenticated());return http.build();
 }
}
