import java.nio.file.*;import java.util.*;
import tools.jackson.databind.ObjectMapper;
import org.springframework.mock.web.MockHttpServletRequest;
import com.tiny.platform.accesscontrol.adapter.web.pbac.*;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.Invocation;
class ValidateAuxiliaryCarrierBindings {
 public static void main(String[] args)throws Exception{
  var mapper=new ObjectMapper();var captured=mapper.readTree(Files.readString(Path.of(args[0]))).get("relations");
  var schemas=mapper.readTree(Files.readString(Path.of(args[1]))).get("operations");var pointAction=new HashMap<String,String>();
  for(var operation:schemas)for(var point:operation.get("executionPoints")){String old=pointAction.put(point.asString(),operation.get("action").asString());if(old!=null&&!old.equals(operation.get("action").asString()))throw new IllegalStateException("Ambiguous actual registry point");}
  var permissions=new HashMap<Long,String>();for(var p:captured.get("permission"))permissions.put(p.get("id").asLong(),p.get("permission_code").asString());
  var apis=new HashMap<Long,tools.jackson.databind.JsonNode>();for(var a:captured.get("api_endpoint"))apis.put(a.get("id").asLong(),a);
  var registered=captured.get("api_resource_binding");
  if(registered==null||!registered.isArray()||registered.isEmpty())throw new IllegalStateException("Fresh captured api_resource_binding data required; static declarations are retired");
  var routes=new ArrayList<TinyAuthorizationManager.Route>();
  for(var row:registered){
   var variables=new LinkedHashMap<String,TinyAuthorizationManager.VariableType>();
   var types=mapper.readTree(row.get("variable_types").asString());
   for(var property:types.properties())variables.put(property.getKey(),TinyAuthorizationManager.VariableType.valueOf(property.getValue().asString()));
   routes.add(new TinyAuthorizationManager.Route(row.get("binding_id").asString(),row.get("http_method").asString(),row.get("route_template").asString(),variables,row.get("tenant_execution_point").asString(),row.get("platform_execution_point").asString(),row.get("resource_expression").asString(),TinyAuthorizationManager.Scope.valueOf(row.get("scope").asString()),TinyAuthorizationManager.AuthenticationCheck.valueOf(row.get("credential_admission").asString())));
  }
  var bindings=new TinyAuthorizationManager.Binding(routes);
  var output=new ArrayList<Map<String,Object>>();
  for(var requirement:captured.get("api_endpoint_permission_requirement")){
   String source=permissions.get(requirement.get("permission_id").asLong());if(source==null||!Set.of("dict:platform:manage","idempotent:ops:view","scheduling:audit:view","system:audit:auth:view","system:audit:auth:export","system:audit:authentication:view","system:audit:authentication:export","system:menu:list","system:menu:delete","system:menu:batch-delete").contains(source))continue;
   var api=apis.get(requirement.get("api_endpoint_id").asLong());if(api.get("enabled").asInt()!=1)continue;
   String path=api.get("uri").asString().replace("{ruleCode}","owned").replace("{version}","1").replace("{allocationId}","1").replace("{id}","1").replace("{aggregateType}","ORDER").replace("{aggregateId}","1");
   path=path.replaceAll("\\{[A-Za-z][A-Za-z0-9_]*\\}","1");if(path.contains("{"))throw new IllegalStateException("Unreviewed URI variable shape");
   var request=new MockHttpServletRequest(api.get("method").asString(),path);
   List<Optional<Invocation>> hits=List.of(bindings.resolve(request));
   var found=hits.stream().flatMap(Optional::stream).toList();if(found.size()!=1)continue;
   String action=pointAction.get(found.getFirst().executionPoint());if(action==null)throw new IllegalStateException("Unregistered native point");
   var row=new LinkedHashMap<String,Object>();row.put("sourcePermissionId",requirement.get("permission_id").asLong());row.put("sourceAction",source);row.put("apiEndpointId",api.get("id").asLong());row.put("requirementId",requirement.get("id").asLong());row.put("method",api.get("method").asString());row.put("uri",api.get("uri").asString());row.put("tenantId",api.get("tenant_id").isNull()?null:api.get("tenant_id").asLong());row.put("targetAction",action);row.put("executionPoint",found.getFirst().executionPoint());row.put("originalGroup",requirement.get("requirement_group").asInt());row.put("originalNegated",requirement.get("negated").asInt()!=0);output.add(row);
  }
  var artifact=new LinkedHashMap<String,Object>();artifact.put("schemaVersion","pbac-auxiliary-actual-carrier-native-binding-1");artifact.put("evidenceLevel","CAPTURED_ENABLED_OLD_API_REQUIREMENT_AND_INSTALLED_NATIVE_METADATA");artifact.put("bindings",output);artifact.put("applyAllowed",false);Files.writeString(Path.of(args[2]),mapper.writerWithDefaultPrettyPrinter().writeValueAsString(artifact));
  System.out.println("Auxiliary actual carrier/native bindings validated: "+output.size());
 }
}
