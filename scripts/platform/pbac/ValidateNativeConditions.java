import java.nio.file.*;import java.util.*;import tools.jackson.databind.json.JsonMapper;import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;import com.tiny.platform.accesscontrol.domain.pbac.*;
/** Validates wire documents against the attribute schemas exported by the actual app. No registry synthesis. */
class ValidateNativeConditions {
 public static void main(String[] args)throws Exception{
  if(args.length!=2)throw new IllegalArgumentException("Actual schema artifact and per-edge native input required");
  var mapper=JsonMapper.builder().build();var schema=mapper.readTree(Files.readAllBytes(Path.of(args[0])));
  if(!schema.path("evidenceLevel").asString().equals("ACTUAL_APPLICATION_REGISTRY_ATTRIBUTE_SCHEMAS"))throw new IllegalArgumentException("Actual schema export required");
  Map<String,AttributeSchema> schemas=new HashMap<>();
  for(var operation:schema.path("operations")){
   Map<PolicyModel.Attribute,AttributeSchema.Type> attributes=new LinkedHashMap<>();
   for(var attribute:operation.path("attributes")){
    var key=new PolicyModel.Attribute(PolicyModel.Namespace.valueOf(attribute.path("namespace").asString()),attribute.path("name").asString());
    if(attributes.putIfAbsent(key,AttributeSchema.Type.valueOf(attribute.path("type").asString()))!=null)throw new IllegalArgumentException("Duplicate actual schema attribute");
   }
   if(schemas.putIfAbsent(operation.path("action").asString(),new AttributeSchema(attributes))!=null)throw new IllegalArgumentException("Duplicate actual action");
  }
  var input=mapper.readTree(Files.readAllBytes(Path.of(args[1])));var codec=new PolicyReleaseCodec();int validated=0;
  for(var edge:input.has("entries")?input.path("entries"):input.path("grants")){
   if(!edge.has("conditionDocument"))continue;
   if(!edge.has("targetAction") && edge.path("targetActions").size()!=1)throw new IllegalArgumentException("Single exact target per condition required");
   var action=edge.has("targetAction")?edge.path("targetAction").asString():edge.path("targetActions").get(0).asString();var registered=schemas.get(action);
   if(registered==null)throw new IllegalArgumentException("Unregistered action");
   var decoded=codec.decodeCondition(edge.path("conditionDocument").asString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
   registered.validate(decoded);codec.decodeCondition(codec.encodeCondition(decoded));validated++;
  }
  if(validated==0)throw new IllegalArgumentException("No native conditions validated");
  System.out.println("Actual registered schema + PolicyReleaseCodec conditions PASS: "+validated);
 }
}
