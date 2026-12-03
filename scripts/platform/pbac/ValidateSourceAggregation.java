import java.nio.file.*;import java.time.*;import java.util.*;
import tools.jackson.databind.json.JsonMapper;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import com.tiny.platform.accesscontrol.domain.pbac.*;
/** Actual-source distribution probe. No credentials, SQL, or policy publication. */
class ValidateSourceAggregation {
 static List<Map<PolicyModel.Attribute,PolicyModel.Value>> witnesses(PolicyModel.Condition c){
  if(c instanceof PolicyModel.Equal e)return List.of(Map.of(e.attribute(),e.expected()));
  if(c instanceof PolicyModel.Same s)return List.of(Map.of(s.left(),new PolicyModel.Text("owned-match"),s.right(),new PolicyModel.Text("owned-match")));
  if(c instanceof PolicyModel.Not n)return witnesses(n.condition());
  List<PolicyModel.Condition> children=c instanceof PolicyModel.All a?a.conditions():c instanceof PolicyModel.Any a?a.conditions():List.of();
  var result=new ArrayList<Map<PolicyModel.Attribute,PolicyModel.Value>>();var combined=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
  for(var child:children)for(var facts:witnesses(child)){result.add(facts);combined.putAll(facts);}
  if(!combined.isEmpty())result.add(combined);return result;
 }
 public static void main(String[] args)throws Exception{
  var mapper=JsonMapper.builder().build();var input=mapper.readTree(Files.readAllBytes(Path.of(args[0])));var codec=new PolicyReleaseCodec();int groups=0,cases=0,tightened=0;var now=Instant.parse("2026-10-09T00:00:00Z");
  for(var row:input.path("entries")){
   var compact=codec.decodeCondition(row.path("conditionDocument").asString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
   var originals=new ArrayList<PolicyModel.Condition>();for(var wire:row.path("originalConditions"))originals.add(codec.decodeCondition(wire.asString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
   var original=originals.size()==1?originals.getFirst():new PolicyModel.Any(originals);
   var samples=new ArrayList<Map<PolicyModel.Attribute,PolicyModel.Value>>();samples.add(Map.of());samples.addAll(witnesses(original));
   var scope=row.path("tenantId").isNull()?new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"):new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,row.path("tenantId").asString());
   var actors=new ArrayList<String>();for(var actor:row.path("actors"))actors.add(actor.asString());if(actors.isEmpty())actors.add("owned-unassigned-probe");
   for(var actor:actors)for(var sample:samples){
    var facts=new HashMap<>(sample);facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),new PolicyModel.Text(actor));
    var variants=new ArrayList<Map<PolicyModel.Attribute,PolicyModel.Value>>();variants.add(facts);
    for(var key:List.copyOf(facts.keySet())){var absent=new HashMap<>(facts);absent.remove(key);variants.add(absent);var nullFact=new HashMap<>(facts);nullFact.put(key,null);variants.add(nullFact);var negative=new HashMap<>(facts);negative.put(key,new PolicyModel.Text("owned-negative"));variants.add(negative);var wrongType=new HashMap<>(facts);wrongType.put(key,new PolicyModel.Flag(true));variants.add(wrongType);}
    for(var variant:variants){
     
     // Request copies facts; absent represents an unavailable/null trusted PIP fact.
     var expected=PolicyModel.Match.FALSE;for(var source:originals){var match=source.evaluate(variant);if(match==PolicyModel.Match.UNKNOWN){expected=PolicyModel.Match.UNKNOWN;break;}if(match==PolicyModel.Match.TRUE)expected=PolicyModel.Match.TRUE;}if(compact.evaluate(variant)!=expected)throw new AssertionError("Source aggregation changed UNKNOWN-priority condition MATCH");
     var requestFacts=new HashMap<>(variant);requestFacts.values().removeIf(Objects::isNull);
     var request=new PolicyModel.Request(actor,scope,scope,row.path("targetAction").asString(),"owned-resource",true,requestFacts,now);
     var policies=List.of(new PolicyModel.Policy("owned-equivalence-policy",scope,request.action(),request.resourceType(),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
     var before=new ArrayList<PolicyModel.Grant>();int seq=0;for(var c:originals)before.add(new PolicyModel.Grant("source-"+(seq++),"owned-source",actor,scope,request.action(),request.resourceType(),c,now.minusSeconds(1),now.plusSeconds(1)));
     var after=List.of(new PolicyModel.Grant("compact","owned-source",actor,scope,request.action(),request.resourceType(),compact,now.minusSeconds(1),now.plusSeconds(1)));
     var pdp=new PolicyDecisionPoint();var oldOutcome=pdp.evaluate(request,before,policies,List.of(),Set.of()).outcome();var newOutcome=pdp.evaluate(request,after,policies,List.of(),Set.of()).outcome();if(newOutcome!=oldOutcome)throw new AssertionError("Source aggregation changed official PDP outcome");if(oldOutcome==PolicyModel.Outcome.ALLOW && newOutcome!=PolicyModel.Outcome.ALLOW)tightened++;
     var navigation=new NavigationDependencyProjection();var oldState=navigation.assess(request,before,policies,List.of());var newState=navigation.assess(request,after,policies,List.of());if(oldState!=newState)throw new AssertionError("Source aggregation changed navigation dependency state");if(expected==PolicyModel.Match.UNKNOWN && NavigationDependencyProjection.navigationRequirementSatisfied(newState,true))throw new AssertionError("UNKNOWN became negated NO_SOURCE");cases++;
    }
   }groups++;
  }
  if(groups!=663)throw new AssertionError("Full actual source distribution required");System.out.println("Official independent-source MATCH/PDP/navigation-state exact equivalence PASS: "+groups+" groups, "+cases+" actor/scope/positive/negative/missing/null/wrong-type cases; tightened="+tightened);
 }
}
