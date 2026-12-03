package com.tiny.platform.accesscontrol.domain.pbac;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import static org.junit.jupiter.api.Assertions.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
class FieldAccessTest {
 static final Instant NOW=Instant.parse("2026-11-05T00:00:00Z");
 static final Scope SCOPE=new Scope(ScopeKind.PLATFORM,"platform");
 static final Attribute OWNER=new Attribute(Namespace.RESOURCE,"owner");
 static final FieldAccess.Capabilities CAP=new FieldAccess.Capabilities(Set.of("name","secret"),Set.of("name","secret"));
 Request request(String owner){return new Request("1",SCOPE,SCOPE,"demo:usage:update","demo",true,Map.of(OWNER,new Text(owner)),NOW);}
 Grant grant(String id,Condition condition,Condition restriction,Set<String> fields){var rules=new FieldAccess.Rules(fields,fields);return new Grant(id,id,"1",SCOPE,"demo:usage:update","demo",condition,NOW.minusSeconds(1),NOW.plusSeconds(60),new SourceAuthorization(id,SCOPE,"demo:usage:update","demo",List.of(new Policy(id,SCOPE,"demo:usage:update","demo",Effect.ALLOW,restriction,Set.of())),rules));}
 FieldAccess.Effective resolve(List<Request> requests,Grant... grants){return FieldAccess.resolve(CAP,requests,List.of(grants),List.of(),List.of());}
 @Test void createRequiresExplicitWriteEvenForReadableOrNullSuppliedFields(){var e=new FieldAccess.Effective(Set.of("secret"),Set.of("name"));assertDoesNotThrow(()->e.requireWritableFields(Set.of("name")));assertThrows(FieldAccess.Denied.class,()->e.requireWritableFields(Set.of("secret")));assertThrows(FieldAccess.Denied.class,()->e.requireWritableFields(Set.of("unknown")));assertThrows(FieldAccess.Denied.class,()->new FieldAccess.Effective(Set.of(),Set.of()).requireWritableFields(Set.of("name")));}
 @Test void hiddenClientFieldsRejectBothMatchingAndDifferentGuesses(){var e=new FieldAccess.Effective(Set.of("name"),Set.of());var before=Map.<String,Object>of("name","visible","secret","hidden");assertThrows(FieldAccess.Denied.class,()->e.merge(before,Map.of("secret","hidden")));assertThrows(FieldAccess.Denied.class,()->e.merge(before,Map.of("secret","guess")));assertEquals(before,e.merge(before,Map.of("name","visible")));assertEquals(before,e.mergeActual(before,before));}
 @Test void unrelatedRowGrantCannotSupplyFields(){var own=grant("own",new Equal(OWNER,new Text("a")),new Constant(true),Set.of("name"));var other=grant("other",new Equal(OWNER,new Text("b")),new Constant(true),Set.of("secret"));assertEquals(Set.of("name"),resolve(List.of(request("a")),own,other).readable());}
 @Test void partialPdpEvidenceDoesNotSupplyFields(){var own=grant("own",new Constant(true),new Constant(true),Set.of("name"));var partial=grant("partial",new Constant(true),new Constant(false),Set.of("secret"));assertEquals(Set.of("name"),resolve(List.of(request("a")),own,partial).readable());}
 @Test void beforeAndAfterMustMatchSameSource(){var a=grant("a",new Equal(OWNER,new Text("a")),new Constant(true),Set.of("name"));var b=grant("b",new Equal(OWNER,new Text("b")),new Constant(true),Set.of("name"));assertTrue(resolve(List.of(request("a"),request("b")),a,b).writable().isEmpty());}
 @Test void missingFieldRulesNeverDefaultToAll(){var source=new SourceAuthorization("s",SCOPE,"demo:usage:update","demo",List.of());var g=new Grant("s","s","1",SCOPE,"demo:usage:update","demo",new Constant(true),NOW.minusSeconds(1),NOW.plusSeconds(1),source);assertTrue(resolve(List.of(request("a")),g).readable().isEmpty());}
 @Test void projectionOmitsSecretsAndMergePreservesMissingFields(){var e=new FieldAccess.Effective(Set.of("name"),Set.of("name"));var original=Map.<String,Object>of("name","old","secret","hidden");assertEquals(Map.of("name","old"),e.project(original));assertEquals(Map.of("name","new","secret","hidden"),e.merge(original,Map.of("name","new")));assertThrows(FieldAccess.Denied.class,()->e.merge(original,Map.of("secret","changed")));assertThrows(IllegalArgumentException.class,()->e.merge(original,Map.of("unknown","value")));}
 @Test void explicitDenyRejectsEvenWithFieldSource(){var g=grant("s",new Constant(true),new Constant(true),Set.of("name"));var deny=new Policy("deny",SCOPE,"demo:usage:update","demo",Effect.DENY,new Constant(true),Set.of());assertThrows(FieldAccess.Denied.class,()->FieldAccess.resolve(CAP,List.of(request("a")),List.of(g),List.of(deny),List.of()));}
 @Test void rulesCannotExceedExecutableSchema(){assertThrows(IllegalArgumentException.class,()->CAP.validate(new FieldAccess.Rules(Set.of("newField"),Set.of())));}
 @Test void cannotInjectDifferentRulesThanSource(){var g=grant("s",new Constant(true),new Constant(true),Set.of("name"));assertThrows(IllegalArgumentException.class,()->new Grant(g.id(),g.sourceId(),g.subjectId(),g.scope(),g.action(),g.resourceType(),g.condition(),g.startsAt(),g.endsAt(),g.authorization(),new FieldAccess.Rules(Set.of("secret"),Set.of())));}
}
