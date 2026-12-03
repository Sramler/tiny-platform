package com.tiny.platform.migration;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;
class NativeDemoRetryConfigurationMigrationTest {
 @Test void canonicalSchemaIncludesTrustedFactsAndIndependentActions(){
  String schema=NativeDemoRetryConfigurationMigration.attributes();
  for(String key:java.util.List.of("subject", "dispatchRevision","selectedCount","recentTotp"))assertTrue(schema.toLowerCase().contains(key.toLowerCase()));
  assertEquals("demo:generation:retry",NativeDemoRetryConfigurationMigration.action(false));
  assertEquals("platform:demo:generation:retry",NativeDemoRetryConfigurationMigration.action(true));
  assertEquals("demo.generation.retry.tenant",NativeDemoRetryConfigurationMigration.point(false));
 }
 @Test void migrationRegistersWithoutGrantingAndKeepsImmutableReceipt() throws Exception {
  Path root=Path.of("").toAbsolutePath();while(!Files.isDirectory(root.resolve(".agent")))root=root.getParent();
  String source=Files.readString(root.resolve("tiny-platform-migration/src/main/java/com/tiny/platform/migration/NativeDemoRetryConfigurationMigration.java"));
  for(String forbidden:java.util.List.of("INSERT INTO role_","UPDATE role_","INSERT INTO pbac_workload_source","UPDATE user","INSERT INTO pbac_policy"))assertFalse(source.contains(forbidden));
  assertTrue(source.contains("new AttributeSchema(facts)"));assertTrue(source.contains("Full configuration digest differs"));
  String migration=Files.readString(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/525-native-demo-retry-configuration.yaml"));
  assertTrue(migration.contains("BEFORE UPDATE"));assertTrue(migration.contains("BEFORE DELETE"));assertTrue(migration.contains("after_dispatch_revision=before_dispatch_revision+1"));
 }
}
