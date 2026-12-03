import java.nio.file.*;import java.nio.file.attribute.*;import java.nio.charset.StandardCharsets;import java.security.*;import java.time.*;import java.sql.*;import java.io.*;import java.util.*;
import tools.jackson.databind.*;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.*;import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.context.annotation.*;import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog;import com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository;
import com.tiny.platform.accesscontrol.domain.pbac.*;
/** Offline maintenance only. No application component scan, worker lifecycle, HTTP API or policy bootstrap. */
public final class WorkloadRegistrationMaintenanceCli {
 @Configuration(proxyBeanMethods=false) @EnableTransactionManagement static class Transactions{}
 private static final ObjectMapper MAPPER=new ObjectMapper();
 private static final Set<String> BINDING=Set.of("environment","database","namespace","deploymentUid","serverUuid","headEpoch","headDigest","writerFreezeSha256","operatorIdentity");
 static String sha(byte[] b)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
 static byte[] privateBytes(Path p)throws IOException{
  if(Files.isSymbolicLink(p)||!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))throw new IllegalArgumentException("Private regular evidence required");
  for(var permission:Files.getPosixFilePermissions(p))if(permission.name().startsWith("GROUP_")||permission.name().startsWith("OTHERS_"))throw new IllegalArgumentException("Evidence0600 required");
  if(Files.size(p)>4*1024*1024)throw new IllegalArgumentException("Bounded evidence required");return Files.readAllBytes(p);
 }
 static JsonNode pinned(Path p,String digest)throws Exception{byte[] bytes=privateBytes(p);if(!digest.matches("[a-f0-9]{64}")||!sha(bytes).equals(digest))throw new IllegalArgumentException("Reviewed artifact digest mismatch");return MAPPER.readTree(bytes);}
 static void exactKeys(JsonNode n,Set<String> keys){var actual=new HashSet<String>();actual.addAll(n.propertyNames());if(!actual.equals(keys))throw new IllegalArgumentException("Exact typed operational document required");}
 static ReviewedWorkloadRegistration.TargetBinding binding(JsonNode n){exactKeys(n,BINDING);return new ReviewedWorkloadRegistration.TargetBinding(n.get("environment").asText(),n.get("database").asText(),n.get("namespace").asText(),n.get("deploymentUid").asText(),n.get("serverUuid").asText(),n.get("headEpoch").longValue(),n.get("headDigest").asText(),n.get("writerFreezeSha256").asText(),n.get("operatorIdentity").asText());}
 static final class Fence implements AutoCloseable,ReviewedWorkloadRegistration.LiveFence {
  final Process process;final BufferedReader output;final BufferedWriter input;final ReviewedWorkloadRegistration.TargetBinding initial;
  Fence(Path repo,Path python,Path bridge,Path intent,Path freeze)throws Exception{
   process=new ProcessBuilder(python.toString(),bridge.toString(),"--repo",repo.toString(),"--intent",intent.toString(),"--freeze",freeze.toString()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
   output=process.inputReader(StandardCharsets.UTF_8);input=process.outputWriter(StandardCharsets.UTF_8);try{initial=read("READY");}catch(Exception failure){process.destroy();throw failure;}
  }
  private ReviewedWorkloadRegistration.TargetBinding read(String event)throws IOException{
   // Bounded wait without exposing subprocess diagnostics/transport credentials.
   long until=System.nanoTime()+Duration.ofSeconds(25).toNanos();while(!output.ready()){if(!process.isAlive()||System.nanoTime()>until)throw new IllegalStateException("Maintenance operational fence unavailable");try{Thread.sleep(10);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException("Fence interrupted");}}
   String line=output.readLine();if(line==null||line.length()>8192)throw new IllegalStateException("Invalid fence response");var response=MAPPER.readTree(line);if(!event.equals(response.path("event").asText()))throw new IllegalStateException("Operational authority rejected");return binding(response.get("binding"));
  }
  private ReviewedWorkloadRegistration.TargetBinding request(Map<String,Object> value){try{input.write(MAPPER.writeValueAsString(value));input.newLine();input.flush();return read("VERIFIED");}catch(IOException e){throw new IllegalStateException("Operational fence unavailable");}}
  void bind(long id,String uuid){if(!initial.equals(request(Map.of("operation","BIND","connectionId",id,"serverUuid",uuid))))throw new IllegalStateException("Operational target drift");}
  public ReviewedWorkloadRegistration.TargetBinding recheck(){return request(Map.of("operation","CHECK"));}
  public void close(){try{input.close();}catch(IOException ignored){}process.destroy();}
 }
 public static void main(String[] args){try{run(args);System.out.println("WORKLOAD_REGISTER_COMMITTED fivePrincipals=true auditActorUserNull=true policyUnchanged=true");}catch(Exception failure){System.err.println("WORKLOAD_REGISTER_NOT_CONFIRMED reconcile original principal set and audit before retry; no credential or transport diagnostics logged");System.exit(1);}}
 static void run(String[] args)throws Exception{
  if(args.length!=8)throw new IllegalArgumentException("repo python bridge intent freeze registration schemas transport required");
  Path repo=Path.of(args[0]).toRealPath(),python=Path.of(args[1]).toRealPath(),bridge=Path.of(args[2]).toRealPath(),intentPath=Path.of(args[3]),freeze=Path.of(args[4]),registration=Path.of(args[5]),schemas=Path.of(args[6]),transport=Path.of(args[7]);
  JsonNode intent=MAPPER.readTree(privateBytes(intentPath));if(!intent.path("approved").asBoolean()||!"PBAC_WORKLOAD_REGISTRATION_CHANGE_TICKET".equals(intent.path("kind").asText())||!"standard_cluster".equals(intent.path("environment").asText()))throw new IllegalArgumentException("Approved workload intent required");
  privateBytes(freeze);if(!sha(privateBytes(bridge)).equals(intent.path("maintenanceBridgeSha256").asText()))throw new IllegalArgumentException("Reviewed executable fence required");
  JsonNode review=pinned(registration,intent.path("registrationSha256").asText()),contract=pinned(schemas,intent.path("schemasSha256").asText()),settings=pinned(transport,intent.path("transportSha256").asText());
  exactKeys(settings,Set.of("jdbcUrl","username","password","storedTimeZone"));String planSha=intent.path("approvedPlanSha256").asText();if(!planSha.matches("[a-f0-9]{64}")||!planSha.equals(review.path("planSha256").asText())||!intent.path("database").asText().equals(review.path("businessDatabase").asText())||!review.path("catalogSha256").asText().equals(intent.path("catalogSha256").asText()))throw new IllegalArgumentException("Reviewed business plan binding required");
  String url=settings.get("jdbcUrl").asText();if(!url.startsWith("jdbc:mysql://")||url.contains("\n")||url.contains("\r")||url.matches("(?i).*([?&](user|password)=|://[^/]*@).*") )throw new IllegalArgumentException("Explicit reviewed MySQL transport required");ZoneId zone=ZoneId.of(settings.get("storedTimeZone").asText());
  var operations=new ArrayList<OperationRegistry.Operation>();for(JsonNode o:contract.get("operations")){var attributes=new HashMap<PolicyModel.Attribute,AttributeSchema.Type>();for(JsonNode a:o.get("attributes"))attributes.put(new PolicyModel.Attribute(PolicyModel.Namespace.valueOf(a.get("namespace").asText()),a.get("name").asText()),AttributeSchema.Type.valueOf(a.get("type").asText()));var points=new HashSet<String>();for(JsonNode point:o.get("executionPoints"))points.add(point.asText());operations.add(new OperationRegistry.Operation(o.get("action").asText(),o.get("resource").asText(),points,new AttributeSchema(attributes)));}var registry=new OperationRegistry(operations);
  var principals=new ArrayList<ReviewedWorkloadRegistration.Principal>();for(JsonNode w:review.get("workloads")){if(!w.path("expectedPrincipalAbsent").asBoolean()||!w.path("expectedGrantSetAbsent").asBoolean())throw new IllegalArgumentException("Absent-only registration required");var grants=new ArrayList<ReviewedWorkloadRegistration.Grant>();for(JsonNode g:w.get("grants")){if(!g.path("officialCodecValidated").asBoolean()||!g.path("semanticEvidenceSha256").asText().matches("[a-f0-9]{64}"))throw new IllegalArgumentException("Reviewed semantic evidence required");grants.add(new ReviewedWorkloadRegistration.Grant(g.get("scopeType").asText(),g.get("scopeId").isNull()?null:g.get("scopeId").longValue(),g.get("action").asText(),g.get("resourceType").asText(),MAPPER.writeValueAsString(g.get("condition"))));}principals.add(new ReviewedWorkloadRegistration.Principal(w.get("principal").asText(),w.get("credentialDigest").asText(),Instant.parse(w.get("startsAt").asText()),Instant.parse(w.get("expiresAt").asText()),grants));}
  try(var fence=new Fence(repo,python,bridge,intentPath,freeze);Connection connection=DriverManager.getConnection(url,settings.get("username").asText(),settings.get("password").asText())){
   var reviewedBinding=new TreeMap<String,Object>();for(String key:BINDING)reviewedBinding.put(key,intent.get(key).isIntegralNumber()?intent.get(key).longValue():intent.get(key).asText());if(!fence.initial.equals(binding(MAPPER.valueToTree(reviewedBinding))))throw new IllegalStateException("Authoritative target differs from reviewed intent");
   connection.setNetworkTimeout(Runnable::run,25000);var source=new SingleConnectionDataSource(connection,true);var jdbc=new JdbcTemplate(source);fence.bind(jdbc.queryForObject("SELECT CONNECTION_ID()",Long.class),jdbc.queryForObject("SELECT @@server_uuid",String.class));
   registerOnSingleConnection(connection,registry,principals,zone,fence.initial,fence,planSha);
  }
 }

 /** Shared CLI/owned verification kernel: one physical connection, one EMF, one mandatory audit transaction. */
 static void registerOnSingleConnection(Connection connection,OperationRegistry registry,List<ReviewedWorkloadRegistration.Principal> principals,ZoneId zone,ReviewedWorkloadRegistration.TargetBinding target,ReviewedWorkloadRegistration.LiveFence fence,String planSha)throws Exception{
  var source=new SingleConnectionDataSource(connection,true);
   var factory=new LocalContainerEntityManagerFactoryBean();factory.setDataSource(source);factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());factory.setManagedTypes(PersistenceManagedTypes.of(AuthorizationAuditLog.class.getName()));factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto","none","hibernate.show_sql",false));factory.afterPropertiesSet();
   try{var entity=SharedEntityManagerCreator.createSharedEntityManager(factory.getObject());var manager=new JpaTransactionManager(factory.getObject());manager.setDataSource(source);var repository=new JpaRepositoryFactory(entity).getRepository(AuthorizationAuditLogRepository.class);
    try(var context=new AnnotationConfigApplicationContext()){context.register(Transactions.class);context.registerBean("transactionManager",org.springframework.transaction.PlatformTransactionManager.class,()->manager);context.registerBean(OfflineWorkloadAudit.class,()->new OfflineWorkloadAudit(repository,MAPPER,Clock.systemUTC()));context.refresh();
     new ReviewedWorkloadRegistration(source,manager,registry,context.getBean(OfflineWorkloadAudit.class),entity,zone).register(target,fence,planSha,principals);
    }
   }finally{factory.destroy();}
 }
}
