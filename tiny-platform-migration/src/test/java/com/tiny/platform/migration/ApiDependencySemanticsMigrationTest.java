package com.tiny.platform.migration;
import java.util.*;
import java.sql.Connection;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class ApiDependencySemanticsMigrationTest {
 @Test void currentRequiresPositiveActionInEveryGroup(){
  var first=Map.<String,Object>of("requirement_group",0,"negated",0,"permission_code","read");
  var second=Map.<String,Object>of("requirement_group",1,"negated",1,"permission_code","read");
  assertEquals(Set.of("read"),ApiDependencySemanticsMigration.mandatoryPositiveActions(List.of(first)));
  assertTrue(ApiDependencySemanticsMigration.mandatoryPositiveActions(List.of(first,second)).isEmpty());
  assertTrue(ApiDependencySemanticsMigration.mandatoryPositiveActions(List.of()).isEmpty());
 }
 @Test void manifestIncludesEveryReviewedIdentityAndOnlyFourRetirements()throws Exception{
  try(var in=getClass().getResourceAsStream(ApiDependencySemanticsMigration.FILE)){
   var rows=JsonMapper.builder().build().readTree(in).path("rows");assertEquals(965,rows.size());var retired=new HashSet<Long>();var keys=new HashSet<String>();
   for(var row:rows){ApiDependencySemanticsMigration.validateRow(row);assertTrue(keys.add(row.path("kind")+":"+row.path("ownerId")+":"+row.path("apiEndpointId")));if(row.path("retire").asBoolean())retired.add(row.path("ownerId").asLong());}
   assertEquals(Set.of(5793L,5794L,9440L,9445L),retired);
  }
 }
 @Test void driftBeforeMutationFailsEntireMigrationWithoutWrites()throws Exception{
  var c=mock(Connection.class);var db=mock(Database.class);when(db.getConnection()).thenReturn(new JdbcConnection(c));when(c.getAutoCommit()).thenReturn(false);
  try(var templates=mockConstruction(JdbcTemplate.class,(jdbc,context)->{when(jdbc.queryForMap("SELECT DATABASE() db,@@server_uuid server_uuid")).thenReturn(Map.of("db","tiny_web","server_uuid","dc67ad14-9914-11f0-8286-9863279b9310"));when(jdbc.queryForList("SELECT revision FROM operation_configuration_head WHERE id=1 AND enabled=TRUE FOR SHARE")).thenReturn(List.of(Map.of("revision",4)));})){
   assertThrows(CustomChangeException.class,()->new ApiDependencySemanticsMigration().execute(db));
   assertTrue(mockingDetails(templates.constructed().getFirst()).getInvocations().stream().noneMatch(i->i.getMethod().getName().equals("update")));
   assertTrue(mockingDetails(templates.constructed().getFirst()).getInvocations().stream().anyMatch(i->i.getArguments().length>0&&i.getArgument(0) instanceof String sql&&sql.contains("owner_menu_type")));
   verify(c,never()).commit();verify(c,never()).rollback(); // Liquibase owns rollback; migration propagates failure.
  }
 }
 @Test void writeFailurePropagatesToLiquibaseWithoutCommittingPartialMigration()throws Exception{
  var manifest=JsonMapper.builder().build().readTree(getClass().getResourceAsStream(ApiDependencySemanticsMigration.FILE)).path("rows");
  var byApi=new HashMap<Long,tools.jackson.databind.JsonNode>();var byOwner=new HashMap<Long,List<Map<String,Object>>>();
  var ownerRows=new HashMap<Long,tools.jackson.databind.JsonNode>();
  for(var row:manifest){ownerRows.put(row.path("ownerId").asLong(),row);byApi.put(row.path("apiEndpointId").asLong(),row);byOwner.computeIfAbsent(row.path("ownerId").asLong(),ignored->new ArrayList<>()).add(Map.of("requirement_group",0,"negated",0,"permission_code",row.path("action").asText()));}
  var c=mock(Connection.class);var db=mock(Database.class);when(db.getConnection()).thenReturn(new JdbcConnection(c));when(c.getAutoCommit()).thenReturn(false);
  var writes=new java.util.concurrent.atomic.AtomicInteger();
  try(var templates=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->{
   if(call.getArguments().length==0||!(call.getArgument(0) instanceof String sql))return RETURNS_DEFAULTS.answer(call);
   if(call.getMethod().getName().equals("queryForMap"))return Map.of("db","tiny_web","server_uuid","dc67ad14-9914-11f0-8286-9863279b9310");
   if(sql.contains("owner_menu_type")){var row=ownerRows.get(((Number)call.getArgument(1)).longValue());var values=new HashMap<String,Object>();values.put("owner_menu_type",row.path("ownerMenuType").isNull()?null:row.path("ownerMenuType").asLong());values.put("owner_ui_parent",row.path("ownerUiParent").isNull()?null:row.path("ownerUiParent").asLong());values.put("enabled",row.path("ownerEnabled").asInt());values.put("dependency_declared",row.path("ownerDeclared").asInt());values.put("owner_path",row.path("ownerPath").isNull()?null:row.path("ownerPath").asText());values.put("owner_parent",row.path("ownerParent").isNull()?null:row.path("ownerParent").asLong());values.put("owner_presentation",row.path("ownerPresentation").asText());return List.of(values);}
   if(call.getMethod().getName().equals("update")){if(writes.incrementAndGet()==2)throw new IllegalStateException("simulated update failure");return 1;}
   if(call.getMethod().getName().equals("queryForList")){
    if(sql.startsWith("SELECT r.requirement_group"))return byOwner.get(((Number)call.getArgument(1)).longValue());
    if(sql.startsWith("SELECT e.execution_point")){var row=byApi.get(((Number)call.getArgument(1)).longValue());return List.of(Map.of("execution_point",row.path("executionPoint").asText(),"action",row.path("action").asText()));}
    return List.of(Map.of("revision",4));
   }return RETURNS_DEFAULTS.answer(call);
  }))){assertThrows(CustomChangeException.class,()->new ApiDependencySemanticsMigration().execute(db));assertEquals(2,writes.get());verify(c,never()).commit();}
 }
 @Test void refusesAutocommitSoPartialChangesCannotBeCommitted()throws Exception{
  var c=mock(Connection.class);var db=mock(Database.class);when(db.getConnection()).thenReturn(new JdbcConnection(c));when(c.getAutoCommit()).thenReturn(true);
  assertThrows(CustomChangeException.class,()->new ApiDependencySemanticsMigration().execute(db));verify(c,never()).prepareStatement(anyString());
 }
}
