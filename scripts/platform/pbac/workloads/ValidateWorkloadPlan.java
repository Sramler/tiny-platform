import java.nio.file.*;import java.util.*;import tools.jackson.databind.ObjectMapper;
import com.tiny.platform.accesscontrol.domain.pbac.*;import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
public class ValidateWorkloadPlan {
 public static void main(String[] args)throws Exception{
  var mapper=new ObjectMapper();var plan=mapper.readTree(Files.readString(Path.of(args[0])));var schemas=mapper.readTree(Files.readString(Path.of(args[1])));var attributes=new HashMap<String,AttributeSchema>();
  for(var op:schemas.get("operations")){var m=new HashMap<PolicyModel.Attribute,AttributeSchema.Type>();for(var a:op.get("attributes"))m.put(new PolicyModel.Attribute(PolicyModel.Namespace.valueOf(a.get("namespace").asText()),a.get("name").asText()),AttributeSchema.Type.valueOf(a.get("type").asText()));attributes.put(op.get("action").asText(),new AttributeSchema(m));}
  var codec=new PolicyReleaseCodec();int count=0;for(var w:plan.get("workloads"))for(var g:w.get("grants")){var c=codec.decodeCondition(mapper.writeValueAsBytes(g.get("condition")));attributes.get(g.get("action").asText()).validate(c);count++;}
  System.out.println("OFFICIAL_CODEC_AND_ACTUAL_SCHEMA_PASS grants="+count+" NO_DB_OR_DEPLOYMENT");
 }
}
