import java.nio.file.*;
import tools.jackson.databind.json.JsonMapper;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
/** Official storage codec gate. Actual typed schema checks remain bound to the exported application catalog. */
class ValidateFirstPolicyDocument {
 public static void main(String[] args)throws Exception {
  var codec=new PolicyReleaseCodec();var release=codec.decode(Files.readAllBytes(Path.of(args[0])));
  if(release.epoch()!=1)throw new IllegalArgumentException("First release epoch1 required");
  if(release.policies().isEmpty())throw new IllegalArgumentException("Explicit reviewed policies required");
  var ids=new java.util.HashSet<String>();for(var policy:release.policies())if(!ids.add(policy.id()))throw new IllegalArgumentException("Duplicate policy");
  var constraints=new java.util.HashSet<String>();for(var constraint:release.platformConstraints())if(!constraints.add(constraint.id()))throw new IllegalArgumentException("Duplicate constraint");
  System.out.println("Official first policy document codec PASS");
 }
}
