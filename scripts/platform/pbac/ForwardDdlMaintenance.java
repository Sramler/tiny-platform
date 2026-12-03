import java.io.*;
import java.nio.file.*;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import liquibase.changelog.*;
import liquibase.changelog.visitor.AbstractChangeExecListener;
import liquibase.database.Database;
import liquibase.integration.spring.SpringLiquibase;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.*;

/** Offline DDL only: no Boot, scheduler, engine, PEP or workload registration. */
public final class ForwardDdlMaintenance {
 static final ObjectMapper M=new ObjectMapper();
 static byte[] privateBytes(Path p)throws Exception {
  if(Files.isSymbolicLink(p)||!Files.isRegularFile(p))throw new IllegalArgumentException("Private regular evidence required");
  var permissions=Files.getPosixFilePermissions(p);
  if(permissions.stream().anyMatch(v->v.name().startsWith("GROUP_")||v.name().startsWith("OTHERS_")))throw new IllegalArgumentException("Private evidence permissions required");
  if(Files.size(p)>4*1024*1024)throw new IllegalArgumentException("Bounded evidence required");
  return Files.readAllBytes(p);
 }
 static void pinned(Path p,String expected)throws Exception {
  String actual=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(privateBytes(p)));
  if(!actual.equals(expected))throw new IllegalArgumentException("Reviewed evidence digest changed");
 }
 static final class Fence implements AutoCloseable {
  final Process process;final BufferedReader reader;final BufferedWriter writer;
  final ExecutorService reads=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"ddl-fence-reader");t.setDaemon(true);return t;});
  final String server;
  boolean rejected;
  Fence(Path python,Path bridge,Path intent,Path freeze)throws Exception {
   process=new ProcessBuilder(python.toString(),bridge.toString(),"--intent",intent.toString(),"--freeze",freeze.toString()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
   reader=process.inputReader();writer=process.outputWriter();server=receive("READY").path("serverUuid").asText();
  }
  JsonNode receive(String event)throws Exception {
   String line=reads.submit(reader::readLine).get(30,TimeUnit.SECONDS);
   if(line==null||line.length()>8192)throw new IllegalStateException("Bounded live fence response required");
   var n=M.readTree(line);if(!event.equals(n.path("event").asText()))throw new IllegalStateException("Live DDL fence rejected");return n;
  }
  void send(Map<String,Object> input)throws Exception {
   writer.write(M.writeValueAsString(input));writer.newLine();writer.flush();
   if(!server.equals(receive("VERIFIED").path("serverUuid").asText()))throw new IllegalStateException("Maintenance server changed");
  }
  void check(){if(rejected)throw new IllegalStateException("Earlier maintenance fence rejected");try{send(Map.of("operation","CHECK"));}catch(Exception e){rejected=true;throw new IllegalStateException("Current all-writer/session fence rejected",e);}}
  public void close(){process.destroy();reads.shutdownNow();}
 }
 public static void migrate(Connection connection,Runnable fence,String changeLog)throws Exception {
  if(!connection.getAutoCommit())throw new IllegalArgumentException("Explicit DDL connection required");
  var source=new SingleConnectionDataSource(connection,true);
  var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog(changeLog);
  migration.setDropFirst(false);migration.setClearCheckSums(false);
  migration.setCustomizer(l->l.setChangeExecListener(new AbstractChangeExecListener(){
   @Override public void willRun(ChangeSet s,DatabaseChangeLog log,Database db,ChangeSet.RunStatus status){fence.run();}
   @Override public void ran(ChangeSet s,DatabaseChangeLog log,Database db,ChangeSet.ExecType type){fence.run();}
  }));
  fence.run();migration.afterPropertiesSet();fence.run();
 }
 public static void main(String[] args){try{run(args);System.out.println("FORWARD_DDL_CONFIRMED springLiquibaseOnly=true workloadStarted=false");}
  catch(Exception failure){System.err.println("FORWARD_DDL_NOT_CONFIRMED implicitCommitsPossible=true reconcile changelog and backup before any retry; transport diagnostics suppressed");System.exit(1);}}
 static void run(String[] args)throws Exception {
  if(args.length!=5)throw new IllegalArgumentException("python bridge intent freeze transport required");
  Path python=Path.of(args[0]).toRealPath(),bridge=Path.of(args[1]).toRealPath(),intentPath=Path.of(args[2]),freeze=Path.of(args[3]),transport=Path.of(args[4]);
  var intent=M.readTree(privateBytes(intentPath));
  if(!"PBAC_FORWARD_DDL_CHANGE_TICKET".equals(intent.path("kind").asText())||!intent.path("approved").asBoolean()||!"standard_cluster".equals(intent.path("environment").asText()))throw new IllegalArgumentException("Explicit forward DDL ticket required");
  pinned(freeze,intent.path("writerFreezeSha256").asText());pinned(transport,intent.path("transportSha256").asText());pinned(bridge,intent.path("bridgeSha256").asText());
  var masterResources=Collections.list(ForwardDdlMaintenance.class.getClassLoader().getResources("db/changelog/db.changelog-master.yaml"));
  if(masterResources.size()!=1)throw new IllegalStateException("One exact frozen master resource required");
  try(var stream=masterResources.getFirst().openStream()){
   String masterSha=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(stream.readAllBytes()));
   if(!masterSha.equals(intent.path("masterResourceSha256").asText()))throw new IllegalStateException("Reviewed master resource changed");
  }
  var settings=M.readTree(privateBytes(transport));Set<String> keys=new HashSet<>();settings.properties().forEach(e->keys.add(e.getKey()));
  if(!keys.equals(Set.of("jdbcUrl","username","password","storedTimeZone")))throw new IllegalArgumentException("Exact transport contract required");
  String database=intent.path("database").asText(),url=settings.path("jdbcUrl").asText();
  if(!database.matches("[a-zA-Z][a-zA-Z0-9_]{0,63}")||!url.startsWith("jdbc:mysql://")||!java.net.URI.create(url.substring(5)).getPath().equals("/"+database))throw new IllegalArgumentException("Exact reviewed JDBC database required");
  try(var fence=new Fence(python,bridge,intentPath,freeze);var connection=DriverManager.getConnection(url,settings.path("username").asText(),settings.path("password").asText())){
   try(var stmt=connection.createStatement();var result=stmt.executeQuery("SELECT CONNECTION_ID(),@@server_uuid,DATABASE()")){
    if(!result.next()||!database.equals(result.getString(3))||!intent.path("serverUuid").asText().equals(result.getString(2)))throw new IllegalStateException("Actual DDL server/database differs");
    fence.send(Map.of("operation","BIND","connectionId",result.getLong(1),"serverUuid",result.getString(2)));
   }
   migrate(connection,fence::check,"classpath:db/changelog/db.changelog-master.yaml");
   fence.check();
  }
 }
}
