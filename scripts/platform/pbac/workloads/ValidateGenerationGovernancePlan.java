import java.nio.file.*;import java.time.*;import java.util.*;
import tools.jackson.databind.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
/** Pure current-config checksum + real typed Plan validator. No JDBC or startup. */
public final class ValidateGenerationGovernancePlan {
 static final ObjectMapper JSON=new ObjectMapper();
 public static void main(String[] args)throws Exception{
  if(args.length!=4)throw new IllegalArgumentException("plan registry validationInstant approvedMaximumSeconds required");
  var registry=registry(JSON.readTree(Files.readAllBytes(Path.of(args[1]))));
  var plan=HumanWorkloadGovernanceMaintenanceCli.readPlan(JSON.readTree(Files.readAllBytes(Path.of(args[0]))));
  ReviewedHumanWorkloadGovernancePlan.validate(plan,registry,Instant.parse(args[2]),Duration.ofSeconds(Long.parseLong(args[3])));
  System.out.println("Typed governance plan and actual versioned executable registry validated; no authorization issued");
 }
 static OperationRegistry registry(JsonNode snapshot){
  var head=snapshot.get("head");long revision=head.path("revision").longValue();String digest=head.path("digest").asText();
  if(revision<1||!digest.matches("[a-f0-9]{64}")||!(head.path("enabled").asText().equals("1")||head.path("enabled").asText().equals("true")))throw new IllegalArgumentException("Enabled current registry required");
  var definitions=new TreeMap<String,JsonNode>();for(var d:snapshot.get("definitions"))if(definitions.put(d.path("action").asText(),d)!=null||d.path("revision").longValue()!=revision)throw new IllegalArgumentException("Partial/duplicate definitions");
  var bindings=new TreeMap<String,JsonNode>();var points=new HashMap<String,Set<String>>();for(var b:snapshot.get("bindings")){if(bindings.put(b.path("executionPoint").asText(),b)!=null||b.path("revision").longValue()!=revision)throw new IllegalArgumentException("Partial/duplicate bindings");points.computeIfAbsent(b.path("action").asText(),k->new TreeSet<>()).add(b.path("executionPoint").asText());}
  var canonical=new StringBuilder();var operations=new ArrayList<OperationRegistry.Operation>();var templates=new HashSet<String>();
  for(var entry:definitions.entrySet()){
   String action=entry.getKey();var d=entry.getValue();var attributes=new HashMap<PolicyModel.Attribute,AttributeSchema.Type>();var raw=tree(d.get("attributes"));
   if(!raw.isArray())throw new IllegalArgumentException("Attribute array required");for(var a:raw){if(a.size()!=3)throw new IllegalArgumentException("Exact attribute fields required");if(attributes.put(new PolicyModel.Attribute(PolicyModel.Namespace.valueOf(a.path("namespace").asText()),a.path("name").asText()),AttributeSchema.Type.valueOf(a.path("type").asText()))!=null)throw new IllegalArgumentException("Duplicate attribute");}
   var schema=new AttributeSchema(attributes);var rawFields=tree(d.get("fieldCapabilities"));FieldAccess.Capabilities fields=null;
   if(!rawFields.isNull()){if(rawFields.size()!=2||!rawFields.has("readable")||!rawFields.has("writable"))throw new IllegalArgumentException("Exact field capabilities required");fields=new FieldAccess.Capabilities(strings(rawFields.get("readable")),strings(rawFields.get("writable")));}
   boolean template=d.path("tenantTemplateAllowed").asText().equals("1")||d.path("tenantTemplateAllowed").asText().equals("true");if(template)templates.add(action);
   canonical.append(action).append('\t').append(d.path("resourceType").asText()).append('\t').append(revision).append('\t').append(template).append('\t').append(JdbcOperationConfiguration.attributes(schema));if(fields!=null)canonical.append('\t').append(JdbcOperationConfiguration.fields(fields));canonical.append('\n');
   var execution=points.remove(action);if(execution==null||execution.isEmpty())throw new IllegalArgumentException("Missing execution mapping");operations.add(new OperationRegistry.Operation(action,d.path("resourceType").asText(),execution,schema,fields));
  }
  if(!points.isEmpty())throw new IllegalArgumentException("Unknown execution action");for(var e:bindings.entrySet())canonical.append(e.getKey()).append('\t').append(e.getValue().path("action").asText()).append('\t').append(revision).append('\n');
  if(!JdbcOperationConfiguration.sha(canonical.toString()).equals(digest))throw new IllegalArgumentException("Current configuration checksum mismatch");
  var registry=new OperationRegistry(operations,revision+":"+digest,templates);var modules=OperationContracts.modules();OperationContracts.validateEntryChecks(modules);var expected=new HashSet<String>();
  for(var module:modules)for(var contract:module.operations()){expected.addAll(contract.executionPoints());var op=registry.requireExecutionPoints(contract.executionPoints());if(!op.resourceType().equals(contract.resourceType())||!op.attributeSchema().equals(contract.attributeSchema())||!Objects.equals(op.fieldCapabilities(),contract.fieldCapabilities()))throw new IllegalArgumentException("Registry disagrees with actual execution contract");}
  var actual=new HashSet<String>();operations.forEach(o->actual.addAll(o.executionPoints()));if(!actual.equals(expected))throw new IllegalArgumentException("Missing or unknown execution point");return registry;
 }
 static JsonNode tree(JsonNode value){return value.isString()?JSON.readTree(value.asText()):value;}
 static Set<String> strings(JsonNode values){if(!values.isArray())throw new IllegalArgumentException("Explicit field array required");var result=new TreeSet<String>();for(var v:values)if(!v.isString()||!result.add(v.asText()))throw new IllegalArgumentException("Typed unique fields required");return result;}
}
