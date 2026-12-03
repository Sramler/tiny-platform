package com.tiny.platform.migration;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;
import java.nio.file.*;
/** Migration 517 historical inputs, independent of the growing runtime test catalog.
 * The migration test checks the unchanged production BEFORE_DIGEST before any mutations. */
final class Migration517OperationFixture {
 private Migration517OperationFixture() {}
 public static OperationRegistry load() {
  try {
   var configuredFields=new HashMap<String,FieldAccess.Capabilities>();
   var fieldLines=lines("fields.tsv");
   for(String fieldLine:fieldLines.subList(1,fieldLines.size())){
    var fieldParts=fieldLine.split("\\t",-1);
    if(fieldParts.length!=3)throw new IllegalArgumentException("Exact test field configuration required");
    configuredFields.put(fieldParts[0],new FieldAccess.Capabilities(fieldParts[1].isEmpty()?Set.of():Set.of(fieldParts[1].split(",")),fieldParts[2].isEmpty()?Set.of():Set.of(fieldParts[2].split(","))));
   }
   var definitions=new ArrayList<OperationRegistry.Operation>();
   var operationLines=new ArrayList<>(lines("operations.tsv"));
   operationLines.addAll(lines("discard-operations.tsv"));
   for(String line:operationLines){
    var p=line.split("\t",-1);if(Set.of("system:user:credential:read","system:user:credential:replace").contains(p[0]))continue;var points=new TreeSet<String>(Arrays.asList(p[2].substring(1,p[2].length()-1).split(", ")));
    for(String bindingLine:lines("bindings.tsv").stream().skip(1).toList()){
     var binding=bindingLine.split("\t",-1);if(binding[1].equals(p[0]))points.add(binding[0]);
    }
    var attributes=new HashMap<PolicyModel.Attribute,AttributeSchema.Type>();
    var match=java.util.regex.Pattern.compile("Attribute\\[namespace=([A-Z]+), name=([^]]+)\\]=([A-Z]+)").matcher(p[3]);
    while(match.find())attributes.put(new PolicyModel.Attribute(PolicyModel.Namespace.valueOf(match.group(1)),match.group(2)),AttributeSchema.Type.valueOf(match.group(3)));
    definitions.add(new OperationRegistry.Operation(p[0],p[1],points,new AttributeSchema(attributes),configuredFields.get(p[0])));
   }
   return new OperationRegistry(definitions,"frozen-test-configuration",definitions.stream().map(OperationRegistry.Operation::action).filter(a->!a.startsWith("platform:")&&!a.startsWith("workflow:platform:")&&!a.equals("scheduling:result:discard")).collect(java.util.stream.Collectors.toSet()));
  }catch(java.io.IOException failure){throw new IllegalStateException(failure);}
 }
 private static List<String> lines(String name) throws java.io.IOException {
  try (var input=Migration517OperationFixture.class.getResourceAsStream("/migration-517-input/"+name)) {
   if(input==null)throw new IllegalStateException("Missing immutable migration 517 fixture: "+name);
   return new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().toList();
  }
 }
}
