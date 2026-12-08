import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.*;
import java.util.*;
import tools.jackson.databind.*;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.*;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.context.annotation.*;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog;
import com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;

/** Reviewed local installation entry. Never registered with the application; no legacy source fallback. */
public final class HumanWorkloadGovernanceMaintenanceCli {
    @Configuration(proxyBeanMethods=false) @EnableTransactionManagement static class Transactions {}
    static final ObjectMapper JSON=new ObjectMapper();
    private static final Set<String> MODES=Set.of("SNAPSHOT","VERIFY_PROVISION","APPLY_PROVISION","VERIFY_REVOKE","APPLY_REVOKE");
    private static final List<String> TABLES=List.of("role_navigation_grant","role_navigation_revision","role_navigation_receipt","role","role_permission","role_assignment","pbac_grant_condition",
            "pbac_source_authorization_receipt","pbac_source_authorization","pbac_grant_limit_receipt",
            "pbac_authorization_source_revision","pbac_human_policy_governance_receipt","pbac_human_policy_governance_lifecycle_receipt",
            "authorization_audit_log","runtime_version_signal");
    public static void main(String[] args){try{run(args);System.out.println("HUMAN_WORKLOAD_MAINTENANCE_RESULT_WRITTEN inspect exact mode and durable receipt before claiming authorization");}
        catch(Exception failure){System.err.println("HUMAN_WORKLOAD_MAINTENANCE_NOT_CONFIRMED reconcile immutable receipt and current state before retry; credentials and transport omitted");
            for(Throwable cause=failure;cause!=null;cause=cause.getCause()){
                if(cause instanceof RollbackEvidenceMismatch)System.err.println("Rollback evidence fields differ: "+cause.getMessage());
                var trace=cause.getStackTrace();
                System.err.println(cause.getClass().getSimpleName()+(trace.length==0?"":" at "+trace[0]));
            }
            System.exit(1);}}
    static void run(String[] args)throws Exception{
        if(args.length!=9)throw new IllegalArgumentException("repo intent freeze original-command runtime-manifest transport plan rollback-evidence output required");
        Path repo=Path.of(args[0]).toRealPath(),intentPath=Path.of(args[1]),freeze=Path.of(args[2]),original=Path.of(args[3]),runtime=Path.of(args[4]),transportPath=Path.of(args[5]),planPath=Path.of(args[6]),rollbackPath=Path.of(args[7]),output=Path.of(args[8]);
        byte[] intentBytes=WorkloadRegistrationMaintenanceCli.privateBytes(intentPath),planBytes=WorkloadRegistrationMaintenanceCli.privateBytes(planPath);
        JsonNode intent=JSON.readTree(intentBytes),p=JSON.readTree(planBytes);
        String mode=text(intent,"mode");
        if(!MODES.contains(mode)||!"HUMAN_WORKLOAD_GOVERNANCE_CHANGE_TICKET".equals(text(intent,"kind"))
                ||!intent.path("approved").isBoolean()||(!mode.equals("SNAPSHOT")&&!intent.path("approved").booleanValue()))throw new IllegalArgumentException("Explicit reviewed maintenance mode required");
        String planSha=sha(planBytes),runtimeSha=text(intent,"runtimeSha256");
        if(!planSha.equals(text(intent,"approvedPlanSha256")))throw new IllegalArgumentException("Exact reviewed plan required");
        var runtimeVerifier=new ReviewedHumanGovernanceRuntime(runtime,runtimeSha);
        var settings=WorkloadRegistrationMaintenanceCli.pinned(transportPath,text(intent,"transportSha256"));
        WorkloadRegistrationMaintenanceCli.exactKeys(settings,Set.of("jdbcUrl","username","password","storedTimeZone"));
        String url=text(settings,"jdbcUrl");
        if(!url.startsWith("jdbc:mysql://127.0.0.1:")||url.contains("\n")||url.contains("\r")||url.matches("(?i).*([?&](user|password)=|://[^/]*@).*"))throw new IllegalArgumentException("Explicit local loopback transport required");
        ZoneId zone=ZoneId.of(text(settings,"storedTimeZone"));
        if(!zone.getId().equals(text(intent,"storedTimeZone")))throw new IllegalArgumentException("Actual runtime stored timezone required");
        if(Files.exists(output,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(output.getParent()))throw new IllegalArgumentException("Fresh private output required before mutation");
        try(Connection connection=DriverManager.getConnection(url,text(settings,"username"),text(settings,"password"))){
            // The audit fingerprint streams millions of rows. Keep the JDBC wait bounded independently of the writer fence.
            connection.setNetworkTimeout(Runnable::run,90000);
            var source=new SingleConnectionDataSource(connection,true);
            var factory=new LocalContainerEntityManagerFactoryBean();factory.setDataSource(source);factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());factory.setManagedTypes(PersistenceManagedTypes.of(AuthorizationAuditLog.class.getName()));factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto","none","hibernate.show_sql",false));factory.afterPropertiesSet();
            try{
                var entity=SharedEntityManagerCreator.createSharedEntityManager(factory.getObject());var manager=new JpaTransactionManager(factory.getObject());manager.setDataSource(source);
                var registry=new JdbcOperationConfiguration(source,manager);
                Runnable evidenceVerifier=()->{
                    runtimeVerifier.run();
                    try {
                        WorkloadRegistrationMaintenanceCli.pinned(planPath,planSha);
                        WorkloadRegistrationMaintenanceCli.pinned(transportPath,text(intent,"transportSha256"));
                        if(mode.startsWith("APPLY_"))WorkloadRegistrationMaintenanceCli.pinned(rollbackPath,text(intent,"rollbackEvidenceSha256"));
                    }catch(Exception e){throw new IllegalStateException("Reviewed plan/transport/rollback evidence changed",e);}
                };
                var fence=new LocalHumanGovernanceFence(connection,repo,intentPath,freeze,original,evidenceVerifier,()->registry.get().configurationVersion());
                var binding=WorkloadRegistrationMaintenanceCli.binding(intent.get("binding"));String version=text(intent,"registryVersion");
                var repository=new JpaRepositoryFactory(entity).getRepository(AuthorizationAuditLogRepository.class);
                try(var context=new AnnotationConfigApplicationContext()){
                    context.register(Transactions.class);context.registerBean("transactionManager",org.springframework.transaction.PlatformTransactionManager.class,()->manager);
                    context.registerBean(OfflineHumanWorkloadGovernanceAudit.class,()->new OfflineHumanWorkloadGovernanceAudit(repository,JSON,Clock.systemUTC()));context.refresh();
                    var tool=new ReviewedHumanWorkloadGovernance(source,manager,registry,context.getBean(OfflineHumanWorkloadGovernanceAudit.class),entity,Clock.systemUTC(),zone);
                    var result=new LinkedHashMap<String,Object>();result.put("mode",mode);result.put("planSha256",planSha);result.put("runtimeSha256",runtimeSha);result.put("binding",binding);result.put("registryVersion",version);result.put("recordedAt",Instant.now().toString());
                    if(mode.equals("SNAPSHOT")){
                        WorkloadRegistrationMaintenanceCli.exactKeys(p,Set.of("proposerId","reviewerId"));long proposer=positive(p,"proposerId"),reviewer=positive(p,"reviewerId");if(proposer==reviewer)throw new IllegalArgumentException("Distinct subjects required");
                        result.put("navigationCatalog",tool.navigationSnapshot(binding,runtimeSha,version,fence));
                        result.put("proposer",new ReviewedHumanWorkloadGovernancePlan.Actor(proposer,tool.actorSnapshot(proposer,binding,runtimeSha,version,fence)));
                        result.put("reviewer",new ReviewedHumanWorkloadGovernancePlan.Actor(reviewer,tool.actorSnapshot(reviewer,binding,runtimeSha,version,fence)));
                    } else {
                        fence.recheck();String before=fingerprint(connection);fence.recheck();
                        boolean verify=mode.startsWith("VERIFY_");String operation=mode.endsWith("PROVISION")?"PROVISION":"REVOKE";
                        if(!verify){
                            var rollback=WorkloadRegistrationMaintenanceCli.pinned(rollbackPath,text(intent,"rollbackEvidenceSha256"));
                            var mismatches=new ArrayList<String>();
                            if(!rollback.path("committed").isBoolean()||rollback.path("committed").booleanValue())mismatches.add("rollback status");
                            if(!("VERIFY_"+operation).equals(rollback.path("mode").asText()))mismatches.add("operation");
                            if(!planSha.equals(rollback.path("planSha256").asText()))mismatches.add("plan digest");
                            if(!runtimeSha.equals(rollback.path("runtimeSha256").asText()))mismatches.add("runtime digest");
                            if(!before.equals(rollback.path("beforeSha256").asText())||!before.equals(rollback.path("afterSha256").asText()))mismatches.add("database fingerprint");
                            if(!version.equals(rollback.path("registryVersion").asText()))mismatches.add("registry version");
                            if(!binding.equals(WorkloadRegistrationMaintenanceCli.binding(rollback.get("binding"))))mismatches.add("deployment binding");
                            if(!mismatches.isEmpty())throw new RollbackEvidenceMismatch(String.join(", ",mismatches));
                        }
                        Object receipt;
                        if(operation.equals("PROVISION")){
                            var plan=readPlan(p);if(!plan.target().equals(binding)||!plan.runtimeSha256().equals(runtimeSha)||!plan.registryVersion().equals(version))throw new IllegalArgumentException("Plan and reviewed maintenance target differ");
                            receipt=tool.provision(plan,Duration.ofSeconds(positive(intent,"approvedMaximumSeconds")),fence,verify);
                        }else{
                            WorkloadRegistrationMaintenanceCli.exactKeys(p,Set.of("provisionCommandId","expectedInputSha256"));
                            receipt=tool.revoke(UUID.fromString(text(p,"provisionCommandId")),text(p,"expectedInputSha256"),binding,runtimeSha,version,fence,verify);
                        }
                        fence.recheck();String after=fingerprint(connection);fence.recheck();
                        if(verify&&!before.equals(after))throw new IllegalStateException("Rollback database state did not restore");
                        result.put("beforeSha256",before);result.put("afterSha256",after);result.put("result",receipt);result.put("committed",!verify);result.put("autoIncrementGapsMayRemain",verify);
                    }
                    Files.createFile(output,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));Files.writeString(output,JSON.writeValueAsString(result),StandardOpenOption.WRITE);
                }
            }finally{factory.destroy();}
        }
    }
    static ReviewedHumanWorkloadGovernancePlan.Plan readPlan(JsonNode p){
        WorkloadRegistrationMaintenanceCli.exactKeys(p,Set.of("commandId","ticket","target","runtimeSha256","registryVersion","proposer","reviewer","workload","governedScope","startsAt","endsAt","proposerCapabilities","reviewerCapabilities","grantLimits","proposerNavigation","reviewerNavigation"));
        var scope=p.get("governedScope");WorkloadRegistrationMaintenanceCli.exactKeys(scope,Set.of("kind","id"));
        var limits=p.get("grantLimits");WorkloadRegistrationMaintenanceCli.exactKeys(limits,Set.of("mode","limits"));
        var entries=new ArrayList<GrantAuthorityLimits.Entry>();var codec=new PolicyReleaseCodec();
        for(var e:limits.get("limits")){
            WorkloadRegistrationMaintenanceCli.exactKeys(e,Set.of("action","resourceType","condition","fieldRules"));
            FieldAccess.Rules fields=null;if(!e.get("fieldRules").isNull()){var f=e.get("fieldRules");WorkloadRegistrationMaintenanceCli.exactKeys(f,Set.of("readable","writable"));fields=new FieldAccess.Rules(strings(f.get("readable")),strings(f.get("writable")));}
            entries.add(new GrantAuthorityLimits.Entry(text(e,"action"),text(e,"resourceType"),codec.decodeCondition(JSON.writeValueAsBytes(e.get("condition"))),fields));
        }
        return new ReviewedHumanWorkloadGovernancePlan.Plan(UUID.fromString(text(p,"commandId")),text(p,"ticket"),WorkloadRegistrationMaintenanceCli.binding(p.get("target")),text(p,"runtimeSha256"),text(p,"registryVersion"),actor(p.get("proposer")),actor(p.get("reviewer")),text(p,"workload"),new PolicyModel.Scope(PolicyModel.ScopeKind.valueOf(text(scope,"kind")),text(scope,"id")),Instant.parse(text(p,"startsAt")),Instant.parse(text(p,"endsAt")),capabilities(p.get("proposerCapabilities")),capabilities(p.get("reviewerCapabilities")),new GrantAuthorityLimits(GrantAuthorityLimits.Mode.valueOf(text(limits,"mode")),entries),navigation(p.get("proposerNavigation")),navigation(p.get("reviewerNavigation")));
    }
    private static ReviewedHumanWorkloadGovernancePlan.Navigation navigation(JsonNode n){WorkloadRegistrationMaintenanceCli.exactKeys(n,Set.of("catalogRevision","selectedKeys"));return new ReviewedHumanWorkloadGovernancePlan.Navigation(text(n,"catalogRevision"),strings(n.get("selectedKeys")));}
    private static ReviewedHumanWorkloadGovernancePlan.Actor actor(JsonNode n){WorkloadRegistrationMaintenanceCli.exactKeys(n,Set.of("userId","snapshotSha256"));return new ReviewedHumanWorkloadGovernancePlan.Actor(positive(n,"userId"),text(n,"snapshotSha256"));}
    private static List<ReviewedHumanWorkloadGovernancePlan.Capability> capabilities(JsonNode n){if(!n.isArray())throw new IllegalArgumentException("Explicit capability array required");var values=new ArrayList<ReviewedHumanWorkloadGovernancePlan.Capability>();for(var c:n){WorkloadRegistrationMaintenanceCli.exactKeys(c,Set.of("executionPoint","action","resourceType"));values.add(new ReviewedHumanWorkloadGovernancePlan.Capability(text(c,"executionPoint"),text(c,"action"),text(c,"resourceType")));}return values;}
    private static Set<String> strings(JsonNode n){if(!n.isArray())throw new IllegalArgumentException("Explicit field array required");var values=new HashSet<String>();for(var v:n)if(!v.isString()||!values.add(v.asText()))throw new IllegalArgumentException("Unique typed fields required");return values;}
    private static final class RollbackEvidenceMismatch extends IllegalStateException {
        RollbackEvidenceMismatch(String fields){super(fields);}
    }
    private record TableFingerprint(String definition,String rows,SortedMap<String,Object> triggers) {}
    static String fingerprint(Connection c)throws Exception{
        var tables=new TreeMap<String,Object>();
        for(String table:TABLES){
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
            try(var statement=c.createStatement(java.sql.ResultSet.TYPE_FORWARD_ONLY,java.sql.ResultSet.CONCUR_READ_ONLY)){
                if(audit)statement.setFetchSize(Integer.MIN_VALUE); // Connector/J streams this ordered result.
                try(var rows=statement.executeQuery("SELECT * FROM `"+table+"`"+(audit?" ORDER BY `id`":""))){
                    var metadata=rows.getMetaData();
                    while(rows.next()){
                        if(!audit&&hashes.size()>=1000000)throw new IllegalStateException("Maintenance fingerprint row budget exceeded");
                        var value=new ArrayList<Object>();
                        for(int i=1;i<=metadata.getColumnCount();i++)value.add(Arrays.asList(metadata.getColumnName(i),metadata.getColumnTypeName(i),rows.getString(i)));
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
                        requireKnownTriggerWrites(rows.getString(4));
                        var values=new ArrayList<String>();for(int i=2;i<=9;i++)values.add(rows.getString(i));
                        triggers.put(rows.getString(1),values);
                    }
                }
            }
            tables.put(table,new TableFingerprint(sha(ddl.getBytes(StandardCharsets.UTF_8)),audit?HexFormat.of().formatHex(auditDigest.digest()):sha(JSON.writeValueAsBytes(hashes)),triggers));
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
        if(java.util.regex.Pattern.compile("(?i)\\bCALL\\s").matcher(body).find())throw new IllegalStateException("Unbounded trigger procedure is not covered by rollback inventory");
        var writes=java.util.regex.Pattern.compile("(?i)\\b(?:INSERT\\s+INTO|REPLACE\\s+INTO|UPDATE|DELETE\\s+FROM)\\s+`?([a-z0-9_]+)`?([.]?)").matcher(body.replaceAll("(?i)ON\\s+DUPLICATE\\s+KEY\\s+UPDATE", "ON_DUPLICATE_ASSIGN"));
        while(writes.find())if(!writes.group(2).isEmpty()||!TABLES.contains(writes.group(1).toLowerCase(Locale.ROOT)))
            throw new IllegalStateException("Trigger writes outside reviewed rollback inventory");
    }
    private static String text(JsonNode n,String key){var v=n.get(key);if(v==null||!v.isString()||v.asText().isBlank())throw new IllegalArgumentException("Explicit typed "+key+" required");return v.asText();}
    private static long positive(JsonNode n,String key){var v=n.get(key);if(v==null||!v.isIntegralNumber()||!v.canConvertToLong()||v.longValue()<1)throw new IllegalArgumentException("Explicit positive "+key+" required");return v.longValue();}
    private static String sha(byte[] b)throws Exception{return WorkloadRegistrationMaintenanceCli.sha(b);}
}
