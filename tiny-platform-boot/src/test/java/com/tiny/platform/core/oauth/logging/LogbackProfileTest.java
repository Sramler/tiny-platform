package com.tiny.platform.core.oauth.logging;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import ch.qos.logback.classic.AsyncAppender;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.core.status.Status;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.logging.LoggingInitializationContext;
import org.springframework.boot.logging.logback.LogbackLoggingSystem;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class LogbackProfileTest {

    private static final String AUDIT_LOGGER =
            "com.tiny.platform.core.oauth.service.impl.AuthenticationAuditServiceImpl";
    private static final String INFO = "profile-probe-info";
    private static final String ERROR = "profile-probe-error";
    private static final String AUDIT = "profile-probe-audit";
    private static final String THROWABLE = "profile-probe-throwable";
    private static final String CONTEXT = "traceId=trace-probe spanId=span-probe correlationId=corr-probe requestId=req-probe";

    @TempDir
    Path directory;

    @ParameterizedTest
    @CsvSource({
        "dev, true, true, , tiny-platform",
        "prod, false, true, , tiny-platform",
        "test, false, true, , tiny-platform",
        "'', false, false, , tiny-platform",
        "'dev,prod', false, true, profile-probe, profile-probe"
    })
    void loadsTheProfileWithoutWarningsAndRoutesLogs(String profiles, boolean development,
                                                    boolean loadApplicationConfig, String appNameOverride,
                                                    String expectedPrefix) throws Exception {
        Path output = directory.resolve("console.log");
        // Boot's logging system restarts the global LoggerContext. Isolate it from other tests.
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-DLOG_PATH=" + directory));
        if (appNameOverride != null) {
            command.add("-DAPP_NAME=" + appNameOverride);
        }
        command.addAll(List.of("-cp",
                System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                Probe.class.getName(), profiles, Boolean.toString(development), Boolean.toString(loadApplicationConfig)));
        var process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile());
        process.environment().remove("APP_NAME");
        process.environment().remove("SPRING_APPLICATION_NAME");
        Process probe = process.start();
        try {
            assertThat(probe.waitFor(20, TimeUnit.SECONDS)).as("Logback probe completed").isTrue();
            String console = Files.readString(output);
            assertThat(probe.exitValue()).as(console).isZero();
            String main = Files.readString(directory.resolve(expectedPrefix + ".log"));
            String error = Files.readString(directory.resolve(expectedPrefix + "-error.log"));
            String audit = Files.readString(directory.resolve(expectedPrefix + "-audit.log"));
            if (List.of(profiles.split(",")).contains("prod")) {
                assertThat(messages(console)).containsExactly(INFO, ERROR, AUDIT);
                assertThat(messages(main)).containsExactly(INFO, ERROR);
                assertThat(messages(error)).containsExactly(ERROR);
                assertThat(messages(audit)).containsExactly(AUDIT);
                assertThat(new JsonMapper().readTree(error).path("error").path("stack_trace").asString())
                        .contains(THROWABLE);
            } else {
                assertThat(console).contains(INFO, ERROR, AUDIT, CONTEXT);
                if (development) {
                    assertThat(console).containsPattern("\\.emit:\\d+ traceId=trace-probe");
                } else {
                    assertThat(console).doesNotContain(".emit:");
                }
                assertThat(main).contains(INFO, ERROR, CONTEXT).doesNotContain(AUDIT);
                assertThat(error).contains(ERROR, THROWABLE, CONTEXT).doesNotContain(INFO, AUDIT);
                assertThat(audit).contains(AUDIT, CONTEXT).doesNotContain(INFO, ERROR);
            }
        } finally {
            if (probe.isAlive()) {
                probe.destroyForcibly().waitFor();
            }
        }
    }

    private static List<String> messages(String ndjson) {
        var json = new JsonMapper();
        return ndjson.lines().map(line -> {
            var event = json.readTree(line);
            assertThat(event.path("service").path("name").asString()).isEqualTo("tiny-platform");
            assertThat(event.path("traceId").asString()).isEqualTo("trace-probe");
            assertThat(event.path("spanId").asString()).isEqualTo("span-probe");
            assertThat(event.path("correlationId").asString()).isEqualTo("corr-probe");
            assertThat(event.path("requestId").asString()).isEqualTo("req-probe");
            assertThat(event.path("activeTenantId").asString()).isEqualTo("42");
            assertThat(event.path("userId").asString()).isEqualTo("7");
            assertThat(event.path("clientIp").asString()).isEqualTo("127.0.0.1");
            assertThat(event.has("unapproved")).isFalse();
            assertThat(event.path("log").path("level").asString()).isIn("INFO", "ERROR");
            return event.path("message").asString();
        }).toList();
    }

    public static class Probe {
        public static void main(String[] args) throws Exception {
            var environment = new StandardEnvironment();
            if (Boolean.parseBoolean(args[2])) {
                // The test classpath shadows the shipped application.yaml.
                var application = new YamlPropertySourceLoader().load("application",
                        new FileSystemResource("src/main/resources/application.yaml"));
                application.forEach(environment.getPropertySources()::addLast);
                assertThat(environment.getProperty("spring.application.name")).isEqualTo("tiny-platform");
            }
            if (!args[0].isEmpty()) {
                environment.setActiveProfiles(args[0].split(","));
            }
            if (List.of(environment.getActiveProfiles()).contains("prod")) {
                new YamlPropertySourceLoader().load("prod", new FileSystemResource("src/main/resources/application-prod.yaml"))
                        .forEach(environment.getPropertySources()::addFirst);
            }
            var logging = new LogbackLoggingSystem(Probe.class.getClassLoader());
            logging.beforeInitialize();
            logging.initialize(new LoggingInitializationContext(environment), "classpath:logback-spring.xml", null);
            var context = (LoggerContext) LoggerFactory.getILoggerFactory();
            try {
                var root = context.getLogger(Logger.ROOT_LOGGER_NAME);
                assertThat(root.getAppender("STDOUT")).isNotNull();
                if (Boolean.parseBoolean(args[1])) {
                    assertThat(root.getAppender("FILE")).isNotNull();
                    assertThat(root.getAppender("ERROR_FILE")).isNotNull();
                    assertThat(root.getAppender("ASYNC_FILE")).isNull();
                    assertThat(root.getAppender("ASYNC_ERROR_FILE")).isNull();
                } else {
                    assertThat(root.getAppender("FILE")).isNull();
                    assertThat(root.getAppender("ERROR_FILE")).isNull();
                    for (String name : new String[]{"ASYNC_FILE", "ASYNC_ERROR_FILE"}) {
                        assertThat(root.getAppender(name)).isInstanceOfSatisfying(AsyncAppender.class,
                                appender -> assertThat(appender.isIncludeCallerData()).isFalse());
                    }
                }
                emit();
                context.stop();
                assertThat(context.getStatusManager().getCopyOfStatusList())
                        .filteredOn(status -> status.getLevel() >= Status.WARN).isEmpty();
            } finally {
                logging.cleanUp();
            }
        }

        private static void emit() {
            MDC.put("traceId", "trace-probe");
            MDC.put("spanId", "span-probe");
            MDC.put("correlationId", "corr-probe");
            MDC.put("requestId", "req-probe");
            MDC.put("activeTenantId", "42");
            MDC.put("userId", "7");
            MDC.put("clientIp", "127.0.0.1");
            MDC.put("unapproved", "drop-probe");
            try {
                var logger = LoggerFactory.getLogger(Probe.class);
                logger.info(INFO);
                logger.error(ERROR, new IllegalStateException(THROWABLE));
                LoggerFactory.getLogger(AUDIT_LOGGER).info(AUDIT);
            } finally {
                MDC.clear();
            }
        }
    }
}
