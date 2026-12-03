package com.tiny.platform.infrastructure.scheduling.service;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
/** Regression for log disclosure, now through the native bounded structured log channel. */
class SchedulingServiceGetTaskInstanceLogTest {
 @Test void structuredLogsRemoveFilesystemPathsAndStackTraces(){
  String safe=SchedulingExecutionLogStore.sanitize("java.lang.RuntimeException: /var/log/private/file.log\n at com.example.Foo.main(Foo.java:12)");
  assertThat(safe).doesNotContain("/var/log/private","Foo.java");
 }
 @Test void structuredLogsRemoveTransportCredentials(){
  assertThat(SchedulingExecutionLogStore.sanitize("access_token=abc123, password=xyz, Authorization=Bearer secret-token")).doesNotContain("abc123","xyz","secret-token");
 }
 @Test void obsoleteBareIdLogServiceHasNoPublicEntryPoint(){
  assertThat(java.util.Arrays.stream(SchedulingService.class.getMethods()).map(java.lang.reflect.Method::getName)).doesNotContain("getTaskInstanceLog","getTaskHistory","executionControlScope","listExecutionLogs","getChainRuns");
 }
}
