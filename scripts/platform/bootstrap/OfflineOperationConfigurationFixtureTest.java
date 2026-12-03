import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;
import java.nio.file.*;
/** Frozen pre-conversion values for tests only. Never packaged in a runtime artifact. */
public final class OfflineOperationConfigurationFixtureTest {
 private OfflineOperationConfigurationFixtureTest() {}
 public static OperationRegistry load() {
  Path root=Path.of("").toAbsolutePath();while(root!=null&&!Files.isDirectory(root.resolve(".agent")))root=root.getParent();
  if(root==null)throw new IllegalStateException("Repository test input required");
  try {
   var definitions=new ArrayList<OperationRegistry.Operation>();
   for(String line:Files.readAllLines(root.resolve("docs/acceptance/operation-contract-ownership-20261031/before-runtime-operation-contracts.tsv"))){
    var p=line.split("\t",-1);var points=new TreeSet<String>(Arrays.asList(p[2].substring(1,p[2].length()-1).split(", ")));
    var attributes=new HashMap<PolicyModel.Attribute,AttributeSchema.Type>();
    var match=java.util.regex.Pattern.compile("Attribute\\[namespace=([A-Z]+), name=([^]]+)\\]=([A-Z]+)").matcher(p[3]);
    while(match.find())attributes.put(new PolicyModel.Attribute(PolicyModel.Namespace.valueOf(match.group(1)),match.group(2)),AttributeSchema.Type.valueOf(match.group(3)));
    definitions.add(new OperationRegistry.Operation(p[0],p[1],points,new AttributeSchema(attributes)));
   }
   return new OperationRegistry(definitions,"frozen-test-configuration",definitions.stream().map(OperationRegistry.Operation::action).filter(a->!a.startsWith("platform:")&&!a.startsWith("workflow:platform:")).collect(java.util.stream.Collectors.toSet()));
  }catch(java.io.IOException failure){throw new IllegalStateException(failure);}
 }
 public static OperationRegistry compose(Collection<OperationRegistry.Module> extensions){var list=new ArrayList<OperationRegistry.Operation>(load().operations());for(var m:extensions)list.addAll(m.operations());return new OperationRegistry(list);}
}
