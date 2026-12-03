import java.time.*;
import java.util.*;
import tools.jackson.databind.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;

/** Pure command-envelope/freeze tests. Does not open JDBC, inspect host state, or grant permissions. */
public final class HumanGovernanceMaintenanceBoundaryTest {
    private static final ObjectMapper JSON=new ObjectMapper();private static int checks;
    public static void main(String[] args)throws Exception{
        Instant now=Instant.parse("2026-01-01T00:00:00Z");
        var freeze=new LinkedHashMap<String,Object>(Map.of("kind","LOCAL_DEV_WRITERS_FROZEN","validUntil",now.plusSeconds(1800).toString(),"allWriterEntrancesDeclared",true,"databaseSessionDrain","NO_OTHER_TARGET_DATABASE_SESSIONS","writerEntrances",List.of(Map.of("name","backend","processMarker","TinyPlatformBootApplication","ports",List.of(9000)))));
        LocalHumanGovernanceFence.validateFreeze(JSON.valueToTree(freeze),now);checks++;
        reject(()->LocalHumanGovernanceFence.validateFreeze(JSON.valueToTree(freeze),now.plusSeconds(1800)));
        var missing=new LinkedHashMap<>(freeze);missing.put("writerEntrances",List.of(Map.of("name","other","processMarker","unrelated","ports",List.of())));reject(()->LocalHumanGovernanceFence.validateFreeze(JSON.valueToTree(missing),now));
        var ports=new LinkedHashMap<>(freeze);ports.put("writerEntrances",List.of(Map.of("name","backend","processMarker","TinyPlatformBootApplication","ports",List.of("9000"))));reject(()->LocalHumanGovernanceFence.validateFreeze(JSON.valueToTree(ports),now));
        var duplicates=new LinkedHashMap<>(freeze);var writer=Map.of("name","backend","processMarker","TinyPlatformBootApplication","ports",List.of(9000));duplicates.put("writerEntrances",List.of(writer,writer));reject(()->LocalHumanGovernanceFence.validateFreeze(JSON.valueToTree(duplicates),now));
        var undeclared=new LinkedHashMap<>(freeze);undeclared.put("allWriterEntrancesDeclared",false);reject(()->LocalHumanGovernanceFence.validateFreeze(JSON.valueToTree(undeclared),now));
        String host="00112233-4455-6677-8899-AABBCCDDEEFF";
        if(!LocalHumanGovernanceFence.hostUuid("\"IOPlatformUUID\" = \""+host+"\"").equals(host.toLowerCase(Locale.ROOT)))throw new AssertionError();checks++;
        reject(()->LocalHumanGovernanceFence.hostUuid("unavailable"));
        reject(()->LocalHumanGovernanceFence.hostUuid("\"IOPlatformUUID\" = \""+host+"\"\n\"IOPlatformUUID\" = \""+host+"\""));
        if(!Arrays.equals(LocalHumanGovernanceFence.processLine("  31845 /path/java -cp /classes TinyPlatformBootApplication"),new String[]{"31845","/path/java -cp /classes TinyPlatformBootApplication"}))throw new AssertionError("Real ps whitespace rejected");checks++;
        reject(()->LocalHumanGovernanceFence.processLine("not-a-pid command"));
        reject(()->LocalHumanGovernanceFence.processLine("31845"));
        String sha="a".repeat(64);
        var plan=new LinkedHashMap<String,Object>();plan.put("commandId",UUID.randomUUID().toString());plan.put("ticket","explicit-review");
        plan.put("target",Map.of("environment","local-dev","database","explicit_db","namespace","local-dev:501","deploymentUid",sha,"serverUuid",host,"headEpoch",17,"headDigest",sha,"writerFreezeSha256",sha,"operatorIdentity","501:operator@"+host));
        plan.put("runtimeSha256",sha);plan.put("registryVersion","actual-version");plan.put("proposer",Map.of("userId",11,"snapshotSha256",sha));plan.put("reviewer",Map.of("userId",22,"snapshotSha256",sha));plan.put("workload","explicit-workload");plan.put("governedScope",Map.of("kind","PLATFORM","id","platform"));plan.put("startsAt",now.toString());plan.put("endsAt",now.plusSeconds(1800).toString());
        plan.put("proposerCapabilities",List.of(Map.of("executionPoint","workload-source.propose","action","test:source:propose","resourceType","workload-source")));plan.put("reviewerCapabilities",List.of(Map.of("executionPoint","workload-source.approve","action","test:source:approve","resourceType","workload-source")));
        Condition condition=new Equal(new Attribute(Namespace.RESOURCE,"product"),new Text("explicit-product"));
        plan.put("grantLimits",Map.of("mode","BOUNDED","limits",List.of(Map.of("action","test:record:edit","resourceType","record","condition",JSON.readTree(new PolicyReleaseCodec().encodeCondition(condition)),"fieldRules",Map.of("readable",List.of("title"),"writable",List.of("title"))))));
        plan.put("proposerNavigation",Map.of("catalogRevision",sha,"selectedKeys",List.of("MENU:1","UI_ACTION:2")));plan.put("reviewerNavigation",Map.of("catalogRevision",sha,"selectedKeys",List.of("MENU:1","UI_ACTION:3")));
        var definitions=new ArrayList<OperationRegistry.Operation>();
        for(String point:com.tiny.platform.accesscontrol.application.pbac.WorkloadSourceGovernance.POINTS)definitions.add(new OperationRegistry.Operation("test:source:"+point.substring(point.indexOf('.')+1),"workload-source",Set.of(point),com.tiny.platform.accesscontrol.application.pbac.WorkloadSourceGovernance.SCHEMA));
        definitions.add(new OperationRegistry.Operation("test:record:edit","record",Set.of("record.edit"),new AttributeSchema(Map.of(new Attribute(Namespace.RESOURCE,"product"),AttributeSchema.Type.TEXT)),new FieldAccess.Capabilities(Set.of("title"),Set.of("title"))));
        var registry=new OperationRegistry(definitions,"actual-version");
        plan.put("proposerCapabilities",List.of("read","propose","revoke").stream().map(v->Map.of("executionPoint","workload-source."+v,"action","test:source:"+v,"resourceType","workload-source")).toList());
        plan.put("reviewerCapabilities",List.of("read","approve").stream().map(v->Map.of("executionPoint","workload-source."+v,"action","test:source:"+v,"resourceType","workload-source")).toList());
        var parsed=HumanWorkloadGovernanceMaintenanceCli.readPlan(JSON.valueToTree(plan));
        ReviewedHumanWorkloadGovernancePlan.validate(parsed,registry,now,Duration.ofMinutes(30));checks++;
        var forgedTarget=new LinkedHashMap<>(JSON.convertValue(plan.get("target"),Map.class));forgedTarget.put("namespace","standard_cluster");var forged=new LinkedHashMap<>(plan);forged.put("target",forgedTarget);reject(()->ReviewedHumanWorkloadGovernancePlan.validate(HumanWorkloadGovernanceMaintenanceCli.readPlan(JSON.valueToTree(forged)),registry,now,Duration.ofMinutes(30)));
        if(!parsed.grantLimits().limits().getFirst().condition().equals(condition)||!parsed.grantLimits().limits().getFirst().fieldRules().writable().equals(Set.of("title")))throw new AssertionError("Official condition/field rules lost");checks++;
        if(!parsed.proposerNavigation().selectedKeys().equals(Set.of("MENU:1","UI_ACTION:2")))throw new AssertionError("Explicit selection lost");checks++;
        var noNavigation=new LinkedHashMap<>(plan);noNavigation.remove("proposerNavigation");reject(()->HumanWorkloadGovernanceMaintenanceCli.readPlan(JSON.valueToTree(noNavigation)));
        var extra=new LinkedHashMap<>(plan);extra.put("skipValidation",true);reject(()->HumanWorkloadGovernanceMaintenanceCli.readPlan(JSON.valueToTree(extra)));
        var badActor=new LinkedHashMap<>(plan);badActor.put("reviewer",Map.of("userId","22","snapshotSha256",sha));reject(()->HumanWorkloadGovernanceMaintenanceCli.readPlan(JSON.valueToTree(badActor)));
        System.out.println("HUMAN_GOVERNANCE_MAINTENANCE_BOUNDARY_PASS checks="+checks+" NO_DATABASE_NO_HOST_MUTATION");
    }
    private static void reject(Runnable action){try{action.run();}catch(IllegalArgumentException|IllegalStateException expected){checks++;return;}throw new AssertionError("Invalid maintenance input accepted");}
}
