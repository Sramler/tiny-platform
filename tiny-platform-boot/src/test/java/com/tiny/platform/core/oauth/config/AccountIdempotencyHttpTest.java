package com.tiny.platform.core.oauth.config;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.tiny.platform.application.config.IdempotentHostConfiguration;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler;
import com.tiny.platform.infrastructure.idempotent.core.context.IdempotentExecutionContextProvider;
import com.tiny.platform.infrastructure.idempotent.core.engine.IdempotentEngine;
import com.tiny.platform.infrastructure.idempotent.core.key.IdempotentKey;
import com.tiny.platform.infrastructure.idempotent.metrics.IdempotentMetricsService;
import com.tiny.platform.infrastructure.idempotent.repository.database.DatabaseIdempotentRepository;
import liquibase.integration.spring.SpringLiquibase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import com.tiny.platform.infrastructure.idempotent.sdk.annotation.Idempotent;
import com.tiny.platform.infrastructure.idempotent.sdk.aspect.IdempotentAspect;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = AccountIdempotencyHttpTest.Fixture.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "tiny.idempotent.legacy-actor-aliases[42][0]=previous-login")
class AccountIdempotencyHttpTest {
    @LocalServerPort int port;
    @Autowired JwtEncoder encoder;
    @Autowired DatabaseIdempotentRepository store;
    @Autowired AtomicInteger executions;

    @Test void sessionAndSignedBearerRetryTheSameWriteOnlyOnceInEitherOrder() throws Exception {
        var session = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        var bearer = HttpClient.newHttpClient();
        String csrf = send(session, request("/csrf").GET().build()).body();
        var login = send(session, request("/login").header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString("username=current-login&password=fixture-password&_csrf="
                + URLEncoder.encode(csrf, StandardCharsets.UTF_8))).build());
        assertThat(login.statusCode()).isEqualTo(302);
        csrf = send(session, request("/csrf").GET().build()).body();
        Instant now = Instant.now();
        String jwt = encoder.encode(JwtEncoderParameters.from(JwtClaimsSet.builder().issuer("https://fixture.example")
            .subject("opaque-account-subject").claim("username", "current-login").claim("userId", 42L)
            .issuedAt(now).expiresAt(now.plusSeconds(90)).build())).getTokenValue();

        for (boolean sessionFirst : List.of(true, false)) {
            int before = executions.get();
            String key = sessionFirst ? "session-first" : "bearer-first";
            var browserRequest = write(key).header("X-CSRF-TOKEN", csrf).build();
            var tokenRequest = write(key).header("Authorization", "Bearer " + jwt).build();
            var first = sessionFirst ? send(session, browserRequest) : send(bearer, tokenRequest);
            var retry = sessionFirst ? send(bearer, tokenRequest) : send(session, browserRequest);
            assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
            assertThat(retry.statusCode()).as(retry.body()).isEqualTo(409);
            assertThat(executions.get()).isEqualTo(before + 1);
        }

        // This persisted spelling predates the rename and is absent from both current credentials.
        int before = executions.get();
        var oldKey = IdempotentKey.of("http", "previous-login|POST /write", "old-operation");
        assertThat(store.checkAndSet(oldKey, 60)).isTrue();
        var expiry = store.getRecord(oldKey).getExpireAt();
        assertThat(send(bearer, write("old-operation").header("Authorization", "Bearer " + jwt).build()).statusCode()).isEqualTo(409);
        assertThat(send(session, write("old-operation").header("X-CSRF-TOKEN", csrf).build()).statusCode()).isEqualTo(409);
        assertThat(executions.get()).isEqualTo(before);
        assertThat(store.getRecord(oldKey).getExpireAt()).isEqualTo(expiry);
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(java.time.Duration.ofSeconds(10));
    }

    private HttpRequest.Builder write(String key) {
        return request("/write").header("X-Idempotency-Key", key).POST(HttpRequest.BodyPublishers.noBody());
    }

    private static HttpResponse<String> send(HttpClient client, HttpRequest request) throws Exception {
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @RestController
    static class Probe {
        private final AtomicInteger executions;
        Probe(AtomicInteger executions) { this.executions = executions; }
        @GetMapping("/csrf") String csrf(CsrfToken csrf) { return csrf.getToken(); }
        @PostMapping("/write") @Idempotent(timeout = 60, failOpen = false)
        public String write() { return Integer.toString(executions.incrementAndGet()); }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity @EnableWebMvc @EnableAspectJAutoProxy(proxyTargetClass = true)
    @Import({IdempotentHostConfiguration.class, OAuthServerExceptionHandler.class, Probe.class})
    static class Fixture {
        @Bean TomcatServletWebServerFactory servletWebServerFactory() throws Exception {
            var factory = new TomcatServletWebServerFactory(0);
            factory.setAddress(java.net.InetAddress.getByName("127.0.0.1"));
            return factory;
        }
        @Bean ServletRegistrationBean<DispatcherServlet> dispatcherRegistration(org.springframework.web.context.WebApplicationContext context) {
            return new ServletRegistrationBean<>(new DispatcherServlet(context), "/");
        }
        @Bean AtomicInteger executions() { return new AtomicInteger(); }
        @Bean(destroyMethod = "shutdown") EmbeddedDatabase database() {
            return new EmbeddedDatabaseBuilder().generateUniqueName(true).setType(EmbeddedDatabaseType.H2).build();
        }
        @Bean SpringLiquibase migration(EmbeddedDatabase database) {
            var migration = new SpringLiquibase();
            migration.setDataSource(database);
            migration.setChangeLog("classpath:db/changelog/025-create-idempotent-token-table.yaml");
            return migration;
        }
        @Bean @DependsOn("migration") DatabaseIdempotentRepository store(EmbeddedDatabase database) {
            return new DatabaseIdempotentRepository(new JdbcTemplate(database));
        }
        @Bean IdempotentAspect aspect(DatabaseIdempotentRepository store, IdempotentExecutionContextProvider actors) {
            return new IdempotentAspect(new IdempotentEngine(store), List.of(), new IdempotentMetricsService(null), null, actors);
        }
        @Bean SecurityFilterChain security(HttpSecurity http) throws Exception {
            return http.authorizeHttpRequests(auth -> auth.requestMatchers("/csrf").permitAll().anyRequest().authenticated())
                .formLogin(login -> login.permitAll()).oauth2ResourceServer(server -> server.jwt(jwt -> {})).build();
        }
        @Bean UserDetailsService accounts() {
            return name -> {
                if (!"current-login".equals(name)) throw new UsernameNotFoundException(name);
                return new SecurityUser(42L, null, name, "{noop}fixture-password", List.of(), true, true, true, true);
            };
        }
        @Bean RSAKey signingKey() throws Exception {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            var key = generator.generateKeyPair();
            return new RSAKey.Builder((RSAPublicKey) key.getPublic()).privateKey((RSAPrivateKey)key.getPrivate()).keyID("fixture").build();
        }
        @Bean JwtEncoder encoder(RSAKey key) { return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key))); }
        @Bean JwtDecoder decoder(RSAKey key) throws Exception { return NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey()).build(); }
    }
}
