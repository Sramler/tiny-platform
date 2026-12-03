import java.nio.file.*;import java.sql.*;import java.time.*;import java.util.*;
import org.springframework.jdbc.core.*;import org.springframework.jdbc.core.namedparam.*;import org.springframework.jdbc.datasource.*;
import org.springframework.orm.jpa.*;import org.springframework.orm.jpa.persistenceunit.*;import org.springframework.orm.jpa.vendor.*;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.transaction.support.*;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;
import com.tiny.platform.core.oauth.security.TokenSecurityStateService;
import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog;
import com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository;
import tools.jackson.databind.*;

/** Native strong invalidation and native session deletion, without deserializing old attributes. */
public final class SessionCutoverMaintenance {
 static final ObjectMapper M=new ObjectMapper();
 static String hash(byte[] bytes)throws Exception{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));}
 static String table(String value){if(!value.matches("[A-Za-z][A-Za-z0-9_]{0,63}"))throw new IllegalArgumentException("Reviewed session table required");return value;}
 static Map<String,Object> snapshot(JdbcTemplate j,String sessionTable){
  var humans=j.query("SELECT u.id,COALESCE(s.token_version,0),s.token_not_before FROM `user` u LEFT JOIN user_token_security_state s ON s.user_id=u.id AND s.scope_type='GLOBAL' AND s.normalized_tenant_id=0 AND s.normalized_scope_id=0 ORDER BY u.id",(r,n)->{var entry=new TreeMap<String,Object>();entry.put("subjectId",Long.toString(r.getLong(1)));entry.put("globalTokenVersion",Long.toString(r.getLong(2)));entry.put("globalTokenNotBefore",r.getObject(3,LocalDateTime.class)==null?null:r.getObject(3,LocalDateTime.class).toString());return entry;});
  var sessions=j.queryForList("SELECT SESSION_ID FROM `"+table(sessionTable)+"` ORDER BY SESSION_ID",String.class);
  return new TreeMap<>(Map.of("humans",humans,"sessionIds",sessions,"sessionTable",sessionTable));
 }
 @SuppressWarnings("unchecked")
 static Map<String,Object> invalidate(Connection connection,Map<String,Object> reviewed,String command,String intentSha,String operator,String database,String uid,Runnable fence)throws Exception{
  if(!UUID.fromString(command).toString().equals(command)||!intentSha.matches("[a-f0-9]{64}")||operator==null||operator.isBlank()||operator.length()>160)throw new IllegalArgumentException("Exact reviewed cutover identity required");
  var source=new SingleConnectionDataSource(connection,true);var factory=new LocalContainerEntityManagerFactoryBean();factory.setDataSource(source);factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());factory.setManagedTypes(PersistenceManagedTypes.of(AuthorizationAuditLog.class.getName()));factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto","none","hibernate.show_sql",false));factory.afterPropertiesSet();
  try{var entity=SharedEntityManagerCreator.createSharedEntityManager(factory.getObject());var manager=new JpaTransactionManager(factory.getObject());manager.setDataSource(source);var audit=new JpaRepositoryFactory(entity).getRepository(AuthorizationAuditLogRepository.class);var j=new JdbcTemplate(source);var tx=new TransactionTemplate(manager);tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
   return tx.execute(status->{try{
    fence.run();TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fence.run();}});if(j.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE",Long.class)!=0)throw new IllegalStateException("Explicit prepublication cutover head0 required");
    var existing=j.queryForList("SELECT intent_sha256,receipt_document FROM pbac_session_cutover_receipt WHERE command_id=? FOR UPDATE",command);
    if(!existing.isEmpty()){
     if(!intentSha.equals(existing.getFirst().get("intent_sha256")))throw new IllegalArgumentException("Cutover command changed");
     Map<String,Object> prior=M.readValue(existing.getFirst().get("receipt_document").toString(),Map.class);
     if(!"PBAC_NATIVE_SESSION_CUTOVER".equals(prior.get("kind"))||!command.equals(prior.get("commandId"))||!database.equals(prior.get("database"))||!uid.equals(prior.get("deploymentUid"))||!operator.equals(prior.get("operatorIdentity"))||!hash(M.writeValueAsBytes(reviewed)).equals(prior.get("sourceSnapshotSha256")))throw new IllegalArgumentException("Exact original cutover receipt required");
     fence.run();return prior;
    }
    String sessionTable=table((String)reviewed.get("sessionTable"));
    j.queryForList("SELECT id FROM `user` ORDER BY id FOR UPDATE");j.queryForList("SELECT SESSION_ID FROM `"+sessionTable+"` ORDER BY SESSION_ID FOR UPDATE");
    var actual=snapshot(j,sessionTable);if(!hash(M.writeValueAsBytes(actual)).equals(hash(M.writeValueAsBytes(reviewed))))throw new IllegalStateException("Reviewed identity/security/session snapshot changed");
    var service=new TokenSecurityStateService(new NamedParameterJdbcTemplate(source));var sessions=new JdbcIndexedSessionRepository(j,new TransactionTemplate(manager));sessions.setTableName(sessionTable);
    var now=LocalDateTime.now(Clock.systemUTC());var humans=(List<Map<String,Object>>)actual.get("humans");
    for(var human:humans){String notBefore=(String)human.get("globalTokenNotBefore");if(notBefore!=null&&LocalDateTime.parse(notBefore).isAfter(now))throw new IllegalStateException("Future strong boundary cannot be reduced");service.revokeAllUserTokens(Long.parseLong((String)human.get("subjectId")),"PBAC_FORWARD_CUTOVER:"+command,null);}
    for(var id:(List<String>)actual.get("sessionIds"))sessions.deleteById(id);
    if(j.queryForObject("SELECT COUNT(*) FROM `"+sessionTable+"`",Long.class)!=0)throw new IllegalStateException("Old session store not empty");
    var receipt=new TreeMap<String,Object>();receipt.put("commandId",command);receipt.put("kind","PBAC_NATIVE_SESSION_CUTOVER");receipt.put("humanCount",humans.size());receipt.put("deletedSessionCount",((List<?>)actual.get("sessionIds")).size());receipt.put("operatorIdentity",operator);receipt.put("runtimeActorFabricated",false);receipt.put("attributesDeserialized",false);receipt.put("sourceSnapshotSha256",hash(M.writeValueAsBytes(reviewed)));receipt.put("database",database);receipt.put("deploymentUid",uid);
    for(var human:humans){long previous=Long.parseLong((String)human.get("globalTokenVersion"));long current=j.queryForObject("SELECT token_version FROM user_token_security_state WHERE user_id=? AND scope_type='GLOBAL' AND normalized_tenant_id=0 AND normalized_scope_id=0",Long.class,Long.parseLong((String)human.get("subjectId")));if(current!=(previous==0?2:previous+1))throw new IllegalStateException("Exact native global strong version increment required");}
    if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Owning audit transaction required");
    var event=new AuthorizationAuditLog();event.setEventType("PBAC_SESSION_CUTOVER");event.setActorUserId(null);event.setScopeType("PLATFORM");event.setScopeId(null);event.setTenantId(null);event.setModule("offline-session-cutover");event.setResourcePermission("INVALIDATE_OLD_LINEAGE");event.setResult("SUCCESS");event.setCreatedAt(LocalDateTime.now(Clock.systemUTC()));event.setEventDetail(M.writeValueAsString(receipt));audit.saveAndFlush(event);
    j.update("INSERT INTO pbac_session_cutover_receipt(command_id,intent_sha256,operator_identity,database_name,deployment_uid,source_snapshot_sha256,receipt_document,created_at) VALUES(?,?,?,?,?,?,?,UTC_TIMESTAMP(6))",command,intentSha,operator,database,uid,receipt.get("sourceSnapshotSha256"),M.writeValueAsString(receipt));
    fence.run();return receipt;
   }catch(Exception failure){throw new IllegalStateException("Cutover failed; owning transaction must roll back",failure);}});
  }finally{factory.destroy();}
 }
 public static void main(String[] args){try{run(args);System.out.println("NATIVE_SESSION_CUTOVER_CONFIRMED actualStrongService=true actualJdbcSessionRepository=true attributesDeserialized=false");}catch(Exception failure){System.err.println("NATIVE_SESSION_CUTOVER_NOT_CONFIRMED reconcile exact command receipt before retry; credentials suppressed");System.exit(1);}}
 static void run(String[] args)throws Exception{
  if(args.length!=5)throw new IllegalArgumentException("python bridge intent freeze transport required");Path python=Path.of(args[0]).toRealPath(),bridge=Path.of(args[1]),intentPath=Path.of(args[2]),freeze=Path.of(args[3]),transport=Path.of(args[4]);byte[] raw=ForwardDdlMaintenance.privateBytes(intentPath);var intent=M.readTree(raw);
  if(!"PBAC_SESSION_CUTOVER_CHANGE_TICKET".equals(intent.path("kind").asText())||!intent.path("approved").asBoolean()||!"standard_cluster".equals(intent.path("environment").asText()))throw new IllegalArgumentException("Dedicated reviewed cutover ticket required");
  ForwardDdlMaintenance.pinned(freeze,intent.path("writerFreezeSha256").asText());ForwardDdlMaintenance.pinned(transport,intent.path("transportSha256").asText());ForwardDdlMaintenance.pinned(bridge,intent.path("bridgeSha256").asText());var settings=M.readTree(ForwardDdlMaintenance.privateBytes(transport));Set<String> keys=new HashSet<>();settings.properties().forEach(e->keys.add(e.getKey()));if(!keys.equals(Set.of("jdbcUrl","username","password","storedTimeZone")))throw new IllegalArgumentException("Exact transport contract required");String database=intent.path("database").asText(),url=settings.path("jdbcUrl").asText();if(!database.matches("[a-zA-Z][a-zA-Z0-9_]{0,63}")||!url.startsWith("jdbc:mysql://")||!java.net.URI.create(url.substring(5)).getPath().equals("/"+database))throw new IllegalArgumentException("Exact target JDBC database required");
  try(var fence=new ForwardDdlMaintenance.Fence(python,bridge,intentPath,freeze);var connection=DriverManager.getConnection(url,settings.path("username").asText(),settings.path("password").asText())){
   try(var statement=connection.createStatement();var rows=statement.executeQuery("SELECT CONNECTION_ID(),@@server_uuid,DATABASE()")){if(!rows.next()||!database.equals(rows.getString(3))||!intent.path("serverUuid").asText().equals(rows.getString(2)))throw new IllegalStateException("Actual cutover target differs");fence.send(Map.of("operation","BIND","connectionId",rows.getLong(1),"serverUuid",rows.getString(2)));}
   Map<String,Object> reviewed=M.convertValue(intent.get("sourceSnapshot"),Map.class);if(!hash(M.writeValueAsBytes(reviewed)).equals(intent.path("sourceSnapshotSha256").asText()))throw new IllegalArgumentException("Exact reviewed snapshot digest required");
   invalidate(connection,reviewed,intent.path("commandId").asText(),hash(raw),intent.path("operatorIdentity").asText(),database,intent.path("deploymentUid").asText(),fence::check);
  }
 }
}
