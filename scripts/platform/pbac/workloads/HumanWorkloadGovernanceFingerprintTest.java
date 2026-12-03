import java.nio.file.*;
import tools.jackson.databind.ObjectMapper;
/** Structural rollback-inventory verification, no datasource or writes. */
public final class HumanWorkloadGovernanceFingerprintTest {
    public static void main(String[] args)throws Exception {
        String first="CREATE TABLE `role` (`id` bigint NOT NULL AUTO_INCREMENT, PRIMARY KEY (`id`)) ENGINE=InnoDB AUTO_INCREMENT=4000 DEFAULT CHARSET=utf8mb4";
        String second=first.replace("AUTO_INCREMENT=4000","AUTO_INCREMENT=4002");
        String normalized=HumanWorkloadGovernanceMaintenanceCli.normalizeTableDefinition(first);
        if(!normalized.equals(HumanWorkloadGovernanceMaintenanceCli.normalizeTableDefinition(second)))throw new AssertionError("Rollback ID gap treated as row drift");
        if(!normalized.contains("NOT NULL AUTO_INCREMENT,"))throw new AssertionError("Column auto-increment semantics erased");
        if(normalized.equals(HumanWorkloadGovernanceMaintenanceCli.normalizeTableDefinition(first.replace("bigint","int"))))throw new AssertionError("Structural schema drift hidden");
        HumanWorkloadGovernanceMaintenanceCli.requireKnownTriggerWrites("INSERT INTO pbac_authorization_source_revision(source_kind) VALUES('ROLE') ON DUPLICATE KEY UPDATE generation=generation+1");
        reject(()->HumanWorkloadGovernanceMaintenanceCli.requireKnownTriggerWrites("INSERT INTO untracked_audit(id) VALUES(1)"));
        reject(()->HumanWorkloadGovernanceMaintenanceCli.requireKnownTriggerWrites("UPDATE another_schema.role SET enabled=0"));
        reject(()->HumanWorkloadGovernanceMaintenanceCli.requireKnownTriggerWrites("CALL mutate_extra_tables()"));
        int live=0;
        if(args.length==1){var evidence=new ObjectMapper().readTree(Files.readAllBytes(Path.of(args[0])));for(var row:evidence.path("rows")){HumanWorkloadGovernanceMaintenanceCli.requireKnownTriggerWrites(row.get(2).asText());live++;}}
        System.out.println("HUMAN_GOVERNANCE_FINGERPRINT_PASS checks=7 capturedTriggerDefinitions="+live+" NO_DATABASE_NO_PROVISION");
    }
    private static void reject(Runnable action){try{action.run();}catch(IllegalStateException expected){return;}throw new AssertionError("Untracked trigger mutation accepted");}
}
