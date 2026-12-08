import java.nio.file.*;import java.nio.charset.StandardCharsets;import java.nio.file.attribute.PosixFilePermissions;import java.sql.*;import java.time.*;import java.util.*;
import tools.jackson.databind.*;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.orm.jpa.*;import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog;
import com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import com.tiny.platform.core.oauth.security.pbac.WorkloadCredentialAuthenticator;
import com.tiny.platform.infrastructure.export.demo.*;
import com.tiny.platform.infrastructure.export.pbac.NativeExportRetentionRecovery;
import com.tiny.platform.infrastructure.export.pbac.NativeExportRetentionRecoveryMaintenance;

/** Offline exact diagnostic recovery. Does not start the application, clean rows or grant any authority. */
public final class CleanupRecoveryMaintenanceCli {
 @org.springframework.context.annotation.Configuration(proxyBeanMethods=false) @org.springframework.transaction.annotation.EnableTransactionManagement static class Transactions {}
 static final List<String> TABLES=List.of("native_demo_usage_generation","native_demo_cleanup_recovery_receipt","authorization_audit_log","demo_export_usage","pbac_workload_source","pbac_workload_source_grant","pbac_workload_source_head","pbac_workload_source_approval_receipt","pbac_delegation","pbac_policy_head","pbac_export_dataset_watermark","pbac_export_row_revision","operation_configuration_head","operation_definition","operation_execution_binding");
 static final List<String> EXPORT_TABLES=List.of("pbac_export_job","pbac_export_retention_recovery_receipt","pbac_export_download",
     "pbac_export_artifact","pbac_export_artifact_chunk","pbac_export_sheet","pbac_export_manifest","authorization_audit_log",
     "pbac_workload_source","pbac_workload_source_grant","pbac_workload_source_head","pbac_workload_source_approval_receipt",
     "pbac_delegation","pbac_policy_head","operation_configuration_head","operation_definition","operation_execution_binding");
 static final ObjectMapper JSON=new ObjectMapper();
 public static void main(String[] args){try{run(args);System.out.println("CLEANUP_RECOVERY_EVIDENCE_WRITTEN");}catch(Exception failure){System.err.println("CLEANUP_RECOVERY_NOT_CONFIRMED: inspect original immutable receipt before any retry; credentials omitted");System.exit(1);}}
 static void run(String[] a)throws Exception{
  if(a.length!=9)throw new IllegalArgumentException("repo intent freeze original-command runtime-manifest transport plan rollback-evidence output required");
  Path repo=Path.of(a[0]).toRealPath(),intentPath=Path.of(a[1]),freeze=Path.of(a[2]),original=Path.of(a[3]),runtime=Path.of(a[4]),transport=Path.of(a[5]),planPath=Path.of(a[6]),rollback=Path.of(a[7]),output=Path.of(a[8]);
  JsonNode intent=JSON.readTree(WorkloadRegistrationMaintenanceCli.privateBytes(intentPath));String mode=text(intent,"mode");
  String kind=text(intent,"kind");
  boolean disposeTest="NATIVE_EXPORT_TEST_ARTIFACT_DISPOSAL_TICKET".equals(kind);
  boolean export=disposeTest||"NATIVE_EXPORT_RETENTION_RECOVERY_TICKET".equals(kind);
  if(!Set.of("VERIFY_RECOVERY","APPLY_RECOVERY").contains(mode)||!export&&!"NATIVE_DEMO_CLEANUP_RECOVERY_TICKET".equals(kind)||!intent.path("approved").isBoolean()||!intent.path("approved").booleanValue())throw new IllegalArgumentException("Exact reviewed recovery ticket required");
  String workload=export?"export-worker":"demo-generator";
  var tables=export?EXPORT_TABLES:TABLES;
  byte[] planBytes=WorkloadRegistrationMaintenanceCli.privateBytes(planPath);String planSha=WorkloadRegistrationMaintenanceCli.sha(planBytes),runtimeSha=text(intent,"runtimeSha256");
  if(!planSha.equals(text(intent,"approvedPlanSha256")))throw new IllegalArgumentException("Reviewed exact plan required");
  var plan=JSON.readTree(planBytes);
  var command=export?null:command(plan);
  var retention=export?retentionCommand(plan):null;
  var verifier=new ReviewedHumanGovernanceRuntime(runtime,runtimeSha);
  var settings=WorkloadRegistrationMaintenanceCli.pinned(transport,text(intent,"transportSha256"));WorkloadRegistrationMaintenanceCli.exactKeys(settings,Set.of("jdbcUrl","username","password","storedTimeZone"));
  String url=text(settings,"jdbcUrl");validateUrl(url);
  ZoneId zone=ZoneId.of(text(settings,"storedTimeZone"));if(!zone.getId().equals(text(intent,"storedTimeZone")))throw new IllegalArgumentException("Runtime zone mismatch");
  if(Files.exists(output,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(output.getParent()))throw new IllegalArgumentException("Fresh private output required");
  String credential=BoundCleanupCredential.read(repo,original,intent,workload);boolean verify=mode.equals("VERIFY_RECOVERY");
  try(Connection c=DriverManager.getConnection(url,text(settings,"username"),text(settings,"password"))){
   c.setNetworkTimeout(Runnable::run,90000);var source=new SingleConnectionDataSource(c,true);var factory=new LocalContainerEntityManagerFactoryBean();factory.setDataSource(source);factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());factory.setManagedTypes(PersistenceManagedTypes.of(AuthorizationAuditLog.class.getName()));factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto","none","hibernate.show_sql",false));factory.afterPropertiesSet();
   try{
    var entity=SharedEntityManagerCreator.createSharedEntityManager(factory.getObject());var tx=new JpaTransactionManager(factory.getObject());tx.setDataSource(source);var registry=new JdbcOperationConfiguration(source,tx);
    Runnable evidence=()->{verifier.run();try{WorkloadRegistrationMaintenanceCli.pinned(planPath,planSha);WorkloadRegistrationMaintenanceCli.pinned(transport,text(intent,"transportSha256"));BoundCleanupCredential.read(repo,original,intent,workload);if(!verify)WorkloadRegistrationMaintenanceCli.pinned(rollback,text(intent,"rollbackEvidenceSha256"));}catch(Exception ex){throw new IllegalStateException("Frozen evidence changed",ex);}};
    var fence=new LocalHumanGovernanceFence(c,repo,intentPath,freeze,original,evidence,()->registry.get().configurationVersion());var target=fence.recheck();String before=fingerprint(c,tables);fence.recheck();
    if(!verify){JsonNode prior=WorkloadRegistrationMaintenanceCli.pinned(rollback,text(intent,"rollbackEvidenceSha256"));if(export&&!kind.equals(prior.path("kind").asText())||!"VERIFY_RECOVERY".equals(prior.path("mode").asText())||!prior.path("committed").isBoolean()||prior.path("committed").booleanValue()||!planSha.equals(prior.path("planSha256").asText())||!runtimeSha.equals(prior.path("runtimeSha256").asText())||!target.registryVersion().equals(prior.path("registryVersion").asText())||!before.equals(prior.path("beforeSha256").asText())||!before.equals(prior.path("afterSha256").asText())||!target.target().equals(JSON.treeToValue(prior.get("binding"),ReviewedWorkloadRegistration.TargetBinding.class)))throw new IllegalArgumentException("Exact successful rollback evidence required");}
    var audit=new JpaRepositoryFactory(entity).getRepository(AuthorizationAuditLogRepository.class);
    try(var context=new org.springframework.context.annotation.AnnotationConfigApplicationContext()){
    context.register(Transactions.class);context.registerBean("transactionManager",org.springframework.transaction.PlatformTransactionManager.class,()->tx);
    context.registerBean(CleanupRecoveryAudit.class,()->new CleanupRecoveryAudit(audit,JSON,target.target().operatorIdentity(),source,tx));context.refresh();
    var credentials=new WorkloadCredentialAuthenticator(Map.of(workload,credential));
    var boundAudit=context.getBean(NativeDemoCleanupRecoveryMaintenance.BoundAudit.class);
    var review=new NativeDemoCleanupRecoveryMaintenance.Review(target.target().operatorIdentity(),text(intent,"ticket"),WorkloadRegistrationMaintenanceCli.sha(JSON.writeValueAsBytes(target.target())),runtimeSha,planSha);
    var deadline=Instant.parse(text(JSON.readTree(WorkloadRegistrationMaintenanceCli.privateBytes(freeze)),"validUntil"));
    Object receipt;
    if (export) {
        var maintenance = new NativeExportRetentionRecoveryMaintenance(source,tx,registry.get(),credentials,Clock.systemUTC(),zone,JSON,boundAudit);
        receipt = disposeTest
            ? maintenance.disposeTestArtifact(retention,review,()->fence.recheck(),deadline,verify)
            : maintenance.recover(retention,review,()->fence.recheck(),deadline,verify);
    } else {
        receipt = new NativeDemoCleanupRecoveryMaintenance(source,tx,registry.get(),credentials,Clock.systemUTC(),zone,JSON,boundAudit)
            .recover(command,review,()->fence.recheck(),deadline,verify);
    }
    fence.recheck();String after=fingerprint(c,tables);fence.recheck();if(verify&&!before.equals(after))throw new IllegalStateException("Rollback did not restore exact rows");
    var result=new LinkedHashMap<String,Object>();result.put("mode",mode);result.put("kind",kind);result.put("planSha256",planSha);result.put("runtimeSha256",runtimeSha);result.put("binding",target.target());result.put("registryVersion",target.registryVersion());result.put("beforeSha256",before);result.put("afterSha256",after);result.put("committed",!verify);result.put("result",receipt);result.put("autoIncrementGapsMayRemain",verify);
    Files.createFile(output,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));Files.writeString(output,JSON.writeValueAsString(result));
    }
   }finally{factory.destroy();}
  }
 }
 static NativeDemoCleanupRecovery.Command command(JsonNode p){WorkloadRegistrationMaintenanceCli.exactKeys(p,Set.of("commandId","generationId","generationRevision","cleanupRevision","physicalOwner","physicalEpoch"));return new NativeDemoCleanupRecovery.Command(UUID.fromString(text(p,"commandId")),UUID.fromString(text(p,"generationId")),number(p,"generationRevision"),number(p,"cleanupRevision"),p.get("physicalOwner").isNull()?null:UUID.fromString(text(p,"physicalOwner")),number(p,"physicalEpoch"));}
 static NativeExportRetentionRecovery.Command retentionCommand(JsonNode p){
  WorkloadRegistrationMaintenanceCli.exactKeys(p,Set.of("commandId","jobId","status","delegationId","inputHash","leaseOwner","leaseToken","retentionRevision"));
  return new NativeExportRetentionRecovery.Command(UUID.fromString(text(p,"commandId")),UUID.fromString(text(p,"jobId")),text(p,"status"),
      UUID.fromString(text(p,"delegationId")),text(p,"inputHash"),p.get("leaseOwner").isNull()?null:UUID.fromString(text(p,"leaseOwner")),
      number(p,"leaseToken"),number(p,"retentionRevision"));
 }
 static long number(JsonNode p,String k){if(!p.path(k).isString())throw new IllegalArgumentException("String revision required");String v=p.path(k).asText();if(!v.matches("0|[1-9][0-9]*"))throw new IllegalArgumentException("Canonical revision required");return Long.parseLong(v);}
 static String text(JsonNode p,String k){var v=p.get(k);if(v==null||!v.isString()||v.asText().isBlank())throw new IllegalArgumentException("Typed required field");return v.asText();}
    static String fingerprint(Connection c)throws Exception{
        return fingerprint(c,TABLES);
    }
    static String fingerprint(Connection c,List<String> inventory)throws Exception{
        var tables=new TreeMap<String,Object>();
        for(String table:inventory){
            String ddl;
            try(var statement=c.createStatement();var rows=statement.executeQuery("SHOW CREATE TABLE `"+table+"`")){
                if(!rows.next())throw new IllegalStateException("Missing maintenance table");
                ddl=normalizeTableDefinition(rows.getString(2));
                if(!ddl.contains("ENGINE=InnoDB"))throw new IllegalStateException("Every maintained table must be transactional");
            }
            boolean audit="authorization_audit_log".equals(table);
            if(audit&&!ddl.contains("PRIMARY KEY (`id`)"))
                throw new IllegalStateException("Audit fingerprint requires a unique primary key");
            var auditDigest=java.security.MessageDigest.getInstance("SHA-256");
            var rowDigest=java.security.MessageDigest.getInstance("SHA-256");
            var hashes=new ArrayList<String>();
            try(var statement=c.createStatement(ResultSet.TYPE_FORWARD_ONLY,ResultSet.CONCUR_READ_ONLY)){
                if(audit)statement.setFetchSize(Integer.MIN_VALUE); // Connector/J streams this ordered result.
                try(var rows=statement.executeQuery("SELECT * FROM `"+table+"`"+(audit?" ORDER BY `id`":""))){
                    var metadata=rows.getMetaData();
                    while(rows.next()){
                        if(!audit&&hashes.size()>=1000000)throw new IllegalStateException("Maintenance fingerprint row budget exceeded");
                        var value=new ArrayList<Object>();
                        for(int i=1;i<=metadata.getColumnCount();i++) {
                            Object column = switch(metadata.getColumnType(i)) {
                                case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB -> {
                                    byte[] bytes = rows.getBytes(i);
                                    yield bytes == null ? null : new TreeMap<>(Map.of("sha256", sha(bytes), "length", bytes.length));
                                }
                                default -> rows.getString(i);
                            };
                            value.add(Arrays.asList(metadata.getColumnName(i),metadata.getColumnTypeName(i),column));
                        }
                        byte[] encoded=JSON.writeValueAsBytes(value);
                        if(audit)auditDigest.update(rowDigest.digest(encoded));
                        else hashes.add(sha(encoded));
                    }
                }
            }
            Collections.sort(hashes);
            var triggers=new TreeMap<String,Object>();
            try(var statement=c.prepareStatement("SELECT TRIGGER_NAME,ACTION_TIMING,EVENT_MANIPULATION,ACTION_STATEMENT,SQL_MODE,DEFINER,CHARACTER_SET_CLIENT,COLLATION_CONNECTION,DATABASE_COLLATION FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=DATABASE() AND EVENT_OBJECT_TABLE=? ORDER BY TRIGGER_NAME")){
                statement.setString(1,table);
                try(var rows=statement.executeQuery()){
                    while(rows.next()){
                        requireKnownTriggerWrites(rows.getString(4),inventory);
                        var values=new ArrayList<String>();for(int i=2;i<=9;i++)values.add(rows.getString(i));
                        triggers.put(rows.getString(1),values);
                    }
                }
            }
            tables.put(table,new TreeMap<>(Map.of("definition",sha(ddl.getBytes(StandardCharsets.UTF_8)),"rows",audit?HexFormat.of().formatHex(auditDigest.digest()):sha(JSON.writeValueAsBytes(hashes)),"triggers",triggers)));
        }
        // Enabled server events are independent writers, even when no event session is visible at this instant.
        try(var statement=c.createStatement();var rows=statement.executeQuery("SELECT COUNT(*) FROM information_schema.EVENTS WHERE STATUS='ENABLED'")){
            if(!rows.next()||rows.getLong(1)!=0)throw new IllegalStateException("Enabled database events require an explicit stopped-writer contract");
        }
        return sha(JSON.writeValueAsBytes(tables));
    }
    static String normalizeTableDefinition(String ddl){
        // Only the table's next-ID option is nontransactional; preserve AUTO_INCREMENT column semantics.
        return ddl.replaceAll("(?m)(?<=\\s)AUTO_INCREMENT=[0-9]+(?=\\s|$)","AUTO_INCREMENT=<counter>");
    }
    static void requireKnownTriggerWrites(String body){
        requireKnownTriggerWrites(body,TABLES);
    }
    static void requireKnownTriggerWrites(String body,List<String> inventory){
        if(java.util.regex.Pattern.compile("(?i)\\bCALL\\s").matcher(body).find())throw new IllegalStateException("Unbounded trigger procedure is not covered by rollback inventory");
        var writes=java.util.regex.Pattern.compile("(?i)\\b(?:INSERT\\s+INTO|REPLACE\\s+INTO|UPDATE|DELETE\\s+FROM)\\s+`?([a-z0-9_]+)`?([.]?)").matcher(body.replaceAll("(?i)ON\\s+DUPLICATE\\s+KEY\\s+UPDATE", "ON_DUPLICATE_ASSIGN"));
        while(writes.find())if(!writes.group(2).isEmpty()||!inventory.contains(writes.group(1).toLowerCase(Locale.ROOT)))
            throw new IllegalStateException("Trigger writes outside reviewed rollback inventory");
    }
 static String sha(byte[] bytes)throws Exception{return WorkloadRegistrationMaintenanceCli.sha(bytes);}
 static void validateUrl(String url){if(!url.startsWith("jdbc:mysql://127.0.0.1:")||url.contains("\r")||url.contains("\n")||url.matches("(?i).*([?&](user|password)=|://[^/]*@).*"))throw new IllegalArgumentException("Exact loopback transport required");}
}
