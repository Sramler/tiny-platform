package com.tiny.platform.testsupport;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;
import java.nio.file.*;
/** Frozen pre-conversion values for tests only. Never packaged in a runtime artifact. */
public final class OperationConfigurationFixture {
 private OperationConfigurationFixture() {}
 public static OperationRegistry load() {
  Path root=Path.of("").toAbsolutePath();while(root!=null&&!Files.isDirectory(root.resolve(".agent")))root=root.getParent();
  if(root==null)throw new IllegalStateException("Repository test input required");
  try {
   var configuredFields=new HashMap<String,FieldAccess.Capabilities>();
   var fieldLines=Files.readAllLines(root.resolve("docs/acceptance/authorization-product-review-20261105/test-operation-field-capabilities.tsv"));
   for(String fieldLine:fieldLines.subList(1,fieldLines.size())){
    var fieldParts=fieldLine.split("\\t",-1);
    if(fieldParts.length!=3)throw new IllegalArgumentException("Exact test field configuration required");
    configuredFields.put(fieldParts[0],new FieldAccess.Capabilities(fieldParts[1].isEmpty()?Set.of():Set.of(fieldParts[1].split(",")),fieldParts[2].isEmpty()?Set.of():Set.of(fieldParts[2].split(","))));
   }
   var definitions=new ArrayList<OperationRegistry.Operation>();
   var operationLines=new ArrayList<>(Files.readAllLines(root.resolve("docs/acceptance/operation-contract-ownership-20261031/before-runtime-operation-contracts.tsv")));
   operationLines.addAll(Files.readAllLines(root.resolve("docs/acceptance/configured-action-authorization-20261109/test-result-discard-operations.tsv")));
   for(String line:operationLines){
    var p=line.split("\t",-1);if(Set.of("system:user:credential:read","system:user:credential:replace").contains(p[0]))continue;var points=new TreeSet<String>(Arrays.asList(p[2].substring(1,p[2].length()-1).split(", ")));
    for(String bindingLine:Files.readAllLines(root.resolve("docs/acceptance/configured-action-authorization-20261109/test-execution-bindings.tsv")).stream().skip(1).toList()){
     var binding=bindingLine.split("\t",-1);if(binding[1].equals(p[0]))points.add(binding[0]);
    }
    var attributes=new HashMap<PolicyModel.Attribute,AttributeSchema.Type>();
    var match=java.util.regex.Pattern.compile("Attribute\\[namespace=([A-Z]+), name=([^]]+)\\]=([A-Z]+)").matcher(p[3]);
    while(match.find())attributes.put(new PolicyModel.Attribute(PolicyModel.Namespace.valueOf(match.group(1)),match.group(2)),AttributeSchema.Type.valueOf(match.group(3)));
    definitions.add(new OperationRegistry.Operation(p[0],p[1],points,new AttributeSchema(attributes),configuredFields.get(p[0])));
   }
   var membershipRead=definitions.stream().filter(operation->operation.action().equals("identity:membership:list")).findFirst().orElseThrow();
   for(var binding:Map.of("join","join","invite","invite","accept","invitation.accept").entrySet()) {
    definitions.add(new OperationRegistry.Operation("identity:membership:"+binding.getKey(),membershipRead.resourceType(),
        Set.of("tenant-membership."+binding.getValue()),membershipRead.attributeSchema()));
   }
   var workloadFacts=new HashMap<PolicyModel.Attribute,AttributeSchema.Type>();
   workloadFacts.put(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT);
   for(String name:List.of("id","principalId","generation","targetAction","targetResourceType","targetScopeType","targetScopeId"))workloadFacts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,name),name.equals("generation")?AttributeSchema.Type.INTEGER:AttributeSchema.Type.TEXT);
   for(String op:List.of("read","propose","approve","revoke"))definitions.add(new OperationRegistry.Operation("platform:workload-source:"+op,"workload-source",Set.of("workload-source."+op),new AttributeSchema(workloadFacts)));
   return new OperationRegistry(definitions,"frozen-test-configuration",definitions.stream().map(OperationRegistry.Operation::action).filter(a->!a.startsWith("platform:")&&!a.startsWith("workflow:platform:")&&!a.equals("scheduling:result:discard")).collect(java.util.stream.Collectors.toSet()));
  }catch(java.io.IOException failure){throw new IllegalStateException(failure);}
 }
 public static OperationRegistry compose(Collection<OperationRegistry.Module> extensions){var list=new ArrayList<OperationRegistry.Operation>(load().operations());for(var m:extensions)list.addAll(m.operations());return new OperationRegistry(list);}
}
