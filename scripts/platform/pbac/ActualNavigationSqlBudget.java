import java.nio.file.*;import java.time.*;import java.util.*;
import tools.jackson.databind.json.JsonMapper;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.application.pbac.*;
class ActualNavigationSqlBudget {
 public static void main(String[]args)throws Exception{
  if(args.length!=2)throw new IllegalArgumentException("source-plan.json actual-application-schemas.json required; no static authorization fallback");
  var registry=actualConfiguration(Path.of(args[1]));
  var input=JsonMapper.builder().build().readTree(Files.readAllBytes(Path.of(args[0])));var codec=new PolicyReleaseCodec();var now=Instant.now();
  record Source(PolicyModel.Scope scope,List<String> actors,PolicyModel.Condition condition){}
  var sources=new ArrayList<Source>();var contexts=new LinkedHashMap<PolicyModel.Scope,Set<String>>();
  for(var row:input.path("entries")){if(!row.path("targetAction").asString().equals(((registry).requireExecutionPoints(Set.of("menu.navigation.structural","menu.navigation.tree")).action())))continue;var scope=row.path("tenantId").isNull()?new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"):new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,row.path("tenantId").asString());var actors=new ArrayList<String>();for(var actor:row.path("actors"))actors.add(actor.asString());sources.add(new Source(scope,actors,codec.decodeCondition(row.path("conditionDocument").asString().getBytes(java.nio.charset.StandardCharsets.UTF_8))));contexts.computeIfAbsent(scope,k->new LinkedHashSet<>()).addAll(actors);}
  var profileRows=new ArrayList<Map<String,Object>>();
  int cases=0,maxSql=0,maxParams=0,rowsChecked=0;long maxNanos=0,maxSqlNanos=0;
  org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate jdbc=null;
  if(System.getenv("DB_NAME")!=null){String db=System.getenv("DB_NAME");if(!db.matches("tp_pbac_[a-f0-9]{32}"))throw new IllegalArgumentException("Owned SQL only");var ds=new org.springframework.jdbc.datasource.DriverManagerDataSource("jdbc:mysql://"+System.getenv().getOrDefault("DB_HOST","127.0.0.1")+":"+System.getenv().getOrDefault("DB_PORT","3306")+"/"+db+"?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC",System.getenv().getOrDefault("DB_USER","root"),System.getenv("DB_PASSWORD"));jdbc=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(ds);}
  for(var context:contexts.entrySet())for(var actor:context.getValue()){
   var scope=context.getKey();var grants=new ArrayList<PolicyModel.Grant>();var policies=new ArrayList<PolicyModel.Policy>();int i=0;
   for(var source:sources){if(!source.scope().equals(scope))continue;var subjects=source.actors().stream().map(a->(PolicyModel.Condition)new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),new PolicyModel.Text(a))).toList();if(!subjects.isEmpty())policies.add(new PolicyModel.Policy("finite-source-policy-"+i,scope,((registry).requireExecutionPoints(Set.of("menu.navigation.structural","menu.navigation.tree")).action()),("menu-navigation"),PolicyModel.Effect.ALLOW,new PolicyModel.All(List.of(new PolicyModel.Any(subjects),source.condition())),Set.of()));if(source.actors().contains(actor))grants.add(new PolicyModel.Grant("current-source-"+i,"owned-current-native",actor,scope,((registry).requireExecutionPoints(Set.of("menu.navigation.structural","menu.navigation.tree")).action()),("menu-navigation"),source.condition(),now.minusSeconds(1),now.plusSeconds(60)));i++;}
   var request=new PolicyModel.Request(actor,scope,scope,((registry).requireExecutionPoints(Set.of("menu.navigation.structural","menu.navigation.tree")).action()),("menu-navigation"),true,Map.of(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),new PolicyModel.Text(actor)),now);
   var bindings=new SqlPolicyQueryCompiler.Bindings("m.tenant_id",Map.of(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id"),"m.id"),com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("menu.carrier.create").attributeSchema());
   long started=System.nanoTime();var plan=new SqlPolicyQueryCompiler().compile(request,grants,policies,List.of(),bindings,now.plusSeconds(60));maxNanos=Math.max(maxNanos,System.nanoTime()-started);maxSql=Math.max(maxSql,plan.predicate().length());maxParams=Math.max(maxParams,plan.parameters().size());cases++;
   if(jdbc!=null){
    long sqlStarted=System.nanoTime();var actual=new HashSet<String>(jdbc.query("SELECT CAST(m.id AS CHAR) FROM menu m WHERE "+plan.predicate(),plan.parameters(),(rs,n)->rs.getString(1)));long coldNanos=System.nanoTime()-sqlStarted;maxSqlNanos=Math.max(maxSqlNanos,coldNanos);
    if(System.getenv("PBAC_NAV_PROFILE_OUTPUT")!=null){
     var report=new LinkedHashMap<String,Object>();report.put("caseOrdinal",cases);report.put("scopeKind",scope.kind().name());report.put("sqlSha256",java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(plan.predicate().getBytes(java.nio.charset.StandardCharsets.UTF_8))));report.put("sqlBytes",plan.predicate().getBytes(java.nio.charset.StandardCharsets.UTF_8).length);report.put("parameters",plan.parameters().size());report.put("newConnectionQueryMs",coldNanos/1000000.0);
     var dataSource=jdbc.getJdbcTemplate().getDataSource();long connectionStart=System.nanoTime();
     try(var connection=dataSource.getConnection()){
      report.put("connectionOpenMs",(System.nanoTime()-connectionStart)/1000000.0);
      var reuse=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(new org.springframework.jdbc.datasource.SingleConnectionDataSource(connection,true));
      var timings=new ArrayList<Double>();for(int repeat=0;repeat<3;repeat++){long q=System.nanoTime();var rows=new HashSet<String>(reuse.query("SELECT CAST(m.id AS CHAR) FROM menu m WHERE "+plan.predicate(),plan.parameters(),(rs,n)->rs.getString(1)));if(!rows.equals(actual))throw new AssertionError("Reused connection query changed rows");timings.add((System.nanoTime()-q)/1000000.0);}report.put("reusedConnectionQueryMs",timings);
      report.put("explainAnalyze",reuse.query("EXPLAIN ANALYZE SELECT CAST(m.id AS CHAR) FROM menu m WHERE "+plan.predicate(),plan.parameters(),(rs,n)->rs.getString(1)));
      report.put("indexes",reuse.queryForList("SHOW INDEX FROM menu",Map.of()));
     }profileRows.add(report);
    }
    var all=jdbc.query("SELECT CAST(id AS CHAR),CAST(tenant_id AS CHAR) FROM menu",Map.of(),(rs,n)->new String[]{rs.getString(1),rs.getString(2)});
    String owner=scope.kind()==PolicyModel.ScopeKind.PLATFORM?"NULL":scope.id();
    for(String value:List.of("NULL","''","' '","'owned-nonmatching'")){
     var denied=jdbc.query("SELECT m.id FROM (SELECT "+value+" AS id,"+owner+" AS tenant_id) m WHERE "+plan.predicate(),plan.parameters(),(rs,n)->rs.getString(1));
     if(!denied.isEmpty())throw new AssertionError("Unavailable/noncanonical NAV SQL fact became ALLOW");rowsChecked++;
    }
    var pdp=new PolicyDecisionPoint();for(var menu:all){var facts=new HashMap<>(request.facts());facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id"),new PolicyModel.Text(menu[0]));var rowScope=menu[1]==null?new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"):new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,menu[1]);var rowRequest=new PolicyModel.Request(actor,scope,rowScope,request.action(),request.resourceType(),true,facts,now);boolean expected=pdp.evaluate(rowRequest,grants,policies,List.of(),Set.of()).outcome()==PolicyModel.Outcome.ALLOW;if(actual.contains(menu[0])!=expected)throw new AssertionError("Actual NAV SQL differed from full official PDP");rowsChecked++;}
   }
  }
  if(System.getenv("PBAC_NAV_PROFILE_OUTPUT")!=null){var out=Path.of(System.getenv("PBAC_NAV_PROFILE_OUTPUT"));if(Files.exists(out))throw new IllegalArgumentException("Profile output must be new");Files.writeString(out,JsonMapper.builder().build().writeValueAsString(Map.of("ownedOnly",true,"timingIncludesResultMaterialization",true,"cases",profileRows)));Files.setPosixFilePermissions(out,java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));}
  System.out.println("Actual assigned actor/scope NAV SQL compiler budget PASS: contexts="+cases+", maxSql="+maxSql+", maxParameters="+maxParams+", maxCompileMs="+maxNanos/1000000+", actualSqlPdpRows="+rowsChecked+", maxQueryMs="+maxSqlNanos/1000000);
 }
 static OperationRegistry actualConfiguration(Path file)throws Exception{
  if(!file.isAbsolute()||Files.isSymbolicLink(file)||!Files.isRegularFile(file)||Files.size(file)>4194304)throw new IllegalArgumentException("Bounded actual application schema evidence required");
  var document=JsonMapper.builder().build().readTree(Files.readAllBytes(file));
  if(!"ACTUAL_APPLICATION_REGISTRY_ATTRIBUTE_SCHEMAS".equals(document.path("evidenceLevel").asString()))throw new IllegalArgumentException("Actual application schema evidence required");
  var definitions=new ArrayList<OperationRegistry.Operation>();
  for(var item:document.path("operations")){
   var attributes=new LinkedHashMap<PolicyModel.Attribute,AttributeSchema.Type>();
   for(var attribute:item.path("attributes"))attributes.put(new PolicyModel.Attribute(PolicyModel.Namespace.valueOf(attribute.path("namespace").asString()),attribute.path("name").asString()),AttributeSchema.Type.valueOf(attribute.path("type").asString()));
   var points=new HashSet<String>();for(var point:item.path("executionPoints"))points.add(point.asString());
   definitions.add(new OperationRegistry.Operation(item.path("action").asString(),item.path("resource").asString(),points,new AttributeSchema(attributes)));
  }
  if(definitions.isEmpty())throw new IllegalArgumentException("Nonempty actual schema snapshot required");
  return new OperationRegistry(definitions,"reviewed-actual-evidence");
 }
}
