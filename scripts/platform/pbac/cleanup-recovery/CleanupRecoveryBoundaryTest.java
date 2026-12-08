import java.util.*;import tools.jackson.databind.ObjectMapper;
/** Pure typed-input/credential protocol checks. No JDBC, credentials, live process or grant access. */
public final class CleanupRecoveryBoundaryTest {
 static int checks;
 static void rejects(Runnable work){try{work.run();throw new AssertionError("Unexpected acceptance");}catch(IllegalArgumentException | IllegalStateException expected){checks++;}}
 public static void main(String[] args)throws Exception{
  rejects(()->BoundCleanupCredential.validate(null));rejects(()->BoundCleanupCredential.validate("short"));rejects(()->BoundCleanupCredential.validate("${UNREVIEWED_ENVIRONMENT_CREDENTIAL}"));BoundCleanupCredential.validate("unit-test-not-real-credential-32chars");checks++;
  BoundCleanupCredential.validateLaunch(List.of("java","--spring.profiles.active=dev","--server.port=9000"),BoundCleanupCredential.KEY);checks++;
  rejects(()->BoundCleanupCredential.validateLaunch(List.of("java","-Dspring.profiles.active=dev","--spring.profiles.active=dev"),BoundCleanupCredential.KEY));
  rejects(()->BoundCleanupCredential.validateLaunch(List.of("java","--spring.profiles.active=dev","--spring.config.location=/tmp/unreviewed"),BoundCleanupCredential.KEY));
  CleanupRecoveryMaintenanceCli.validateUrl("jdbc:mysql://127.0.0.1:3306/tiny_web?serverTimezone=Asia/Shanghai&characterEncoding=UTF-8");checks++;
  rejects(()->CleanupRecoveryMaintenanceCli.validateUrl("jdbc:mysql://127.0.0.1:3306/tiny_web\n"));
  rejects(()->CleanupRecoveryMaintenanceCli.requireKnownTriggerWrites("CALL unrelated()"));
  rejects(()->CleanupRecoveryMaintenanceCli.requireKnownTriggerWrites("UPDATE other_table SET value=1"));
  var json=new ObjectMapper();var node=json.readTree("{\"commandId\":\"11111111-1111-4111-8111-111111111111\",\"generationId\":\"22222222-2222-4222-8222-222222222222\",\"generationRevision\":\"1\",\"cleanupRevision\":\"0\",\"physicalOwner\":null,\"physicalEpoch\":\"0\"}");
  if(CleanupRecoveryMaintenanceCli.command(node).physicalEpoch()!=0)throw new AssertionError();checks++;
  var bad=(tools.jackson.databind.node.ObjectNode)node.deepCopy();bad.put("cleanupRevision","01");rejects(()->CleanupRecoveryMaintenanceCli.command(bad));
  var extra=(tools.jackson.databind.node.ObjectNode)node.deepCopy();extra.put("credential","not-accepted");rejects(()->CleanupRecoveryMaintenanceCli.command(extra));
  var owner=(tools.jackson.databind.node.ObjectNode)node.deepCopy();owner.put("physicalEpoch","1");rejects(()->CleanupRecoveryMaintenanceCli.command(owner));
  System.out.println("Cleanup recovery boundary checks: "+checks);
 }
}
