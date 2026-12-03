import com.tiny.platform.accesscontrol.domain.pbac.OperationContracts;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.util.*;

/** Offline, explicit installation authority. Never registered as a web endpoint or Spring bean.
 * This is NOT a policy publishing credential and cannot initialize any other action.
 * Stop every writer before prepare/apply; the connection fence is checked again at commit.
 */
public final class PlatformUserCreateInitialization {
    static final String ACTION = "platform:user:create", KEY = "PLATFORM_USER_CREATE";
    static final Path SOURCE = Path.of("scripts/platform/bootstrap/PlatformUserCreateInitialization.java");
    static final PolicyReleaseCodec CODEC = new PolicyReleaseCodec();
    static final JsonMapper JSON = JsonMapper.builder().build();
    static OperationRegistry registry(Connection c) {
        return new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration(
            new org.springframework.jdbc.datasource.SingleConnectionDataSource(c,true)).readInExistingJdbcTransaction();
    }
    public record Plan(String commandId, String operator, String ticket, String serverUuid, String database,
                       long subject, long role, long epoch, String baseDigest, String subjectSnapshot,
                       String runtimeDigest, String candidateDigest, Instant expiresAt) {}
    record Active(long epoch, String digest, PolicyRelease release) {}

    public static void main(String[] args) throws Exception {
        if (args.length < 2 || !Set.of("prepare", "verify-rollback", "apply").contains(args[0]))
            throw new IllegalArgumentException("prepare PLAN SUBJECT ROLE OPERATOR TICKET | verify-rollback PLAN | apply PLAN");
        Path file = Path.of(args[1]);
        String password = System.getenv("DB_PASSWORD");
        if (password == null || password.isEmpty()) throw new IllegalStateException("DB_PASSWORD required");
        // Deliberately local-dev only. Cluster initialization needs separately pinned transport/deployment evidence.
        try (Connection c = DriverManager.getConnection("jdbc:mysql://127.0.0.1:3306/tiny_web?serverTimezone=UTC&useSSL=false",
                Objects.requireNonNullElse(System.getenv("DB_USER"), "root"), password)) {
            c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            if (!"1".equals(scalar(c, "SELECT GET_LOCK('pbac.platform-create.initialization',0)")))
                throw new IllegalStateException("Initialization already running");
            c.setAutoCommit(false);
            try {
                fence(c);
                if (args[0].equals("prepare")) {
                    if (args.length != 6 || Files.exists(file)) throw new IllegalArgumentException("New plan path and exact subject/role/operator/ticket required");
                    long subject = Long.parseLong(args[2]), role = Long.parseLong(args[3]);
                    text(args[4], 100); text(args[5], 200);
                    requireOpen(c);
                    Active active = active(c);
                    PolicyRelease candidate = candidate(c,active, subject);
                    Plan plan = new Plan(UUID.randomUUID().toString(), args[4], args[5], scalar(c,"SELECT @@server_uuid"),
                            scalar(c,"SELECT DATABASE()"), subject, role, active.epoch(), active.digest(),
                            subject(c,subject,role), runtimeDigest(), sha(CODEC.encode(candidate)), Instant.now().plusSeconds(1800));
                    c.rollback();
                    Files.createFile(file, java.nio.file.attribute.PosixFilePermissions.asFileAttribute(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")));
                    Files.write(file,JSON.writeValueAsBytes(plan));
                    System.out.println("Prepared bounded plan; no database writes. SHA256="+sha(Files.readAllBytes(file)));
                    return;
                }
                if (args.length != 2 || !Files.getPosixFilePermissions(file).equals(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")))
                    throw new IllegalArgumentException("Restricted 0600 plan required");
                byte[] bytes = Files.readAllBytes(file);
                Plan plan = JSON.readValue(bytes, Plan.class);
                validate(c,plan);
                requireOpen(c);
                Active active = active(c);
                if(active.epoch()!=plan.epoch() || !active.digest().equals(plan.baseDigest())) throw new IllegalStateException("Policy head drift");
                if(!subject(c,plan.subject(),plan.role()).equals(plan.subjectSnapshot())) throw new IllegalStateException("Subject or source assignment drift");
                PolicyRelease candidate = candidate(c,active,plan.subject());
                byte[] document = CODEC.encode(candidate);
                if(!sha(document).equals(plan.candidateDigest())) throw new IllegalStateException("Candidate drift");
                long permission = Long.parseLong(scalar(c,"SELECT id FROM permission WHERE tenant_id IS NULL AND enabled=TRUE AND permission_code=? FOR UPDATE",ACTION));
                if(!"0".equals(scalar(c,"SELECT COUNT(*) FROM role_permission WHERE role_id=? AND permission_id=?",plan.role(),permission)))
                    throw new IllegalStateException("Existing source must use ordinary governance");
                long relation = insert(c,"INSERT INTO role_permission(tenant_id,role_id,permission_id) VALUES(NULL,?,?)",plan.role(),permission);
                PlatformUserCreateInitialization.requireLegacySourceModel(c);
                update(c,"INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,?,0)",relation,new String(CODEC.encodeCondition(condition(plan.subject())),StandardCharsets.UTF_8));
                update(c,"INSERT INTO pbac_policy_release(epoch,document,digest,actor_id) VALUES(?,?,?,?)",candidate.epoch(),document,sha(document),plan.operator());
                update(c,"UPDATE pbac_policy_head SET epoch=? WHERE id=1 AND epoch=?",candidate.epoch(),plan.epoch());
                // Permanent technical audit and replay tombstone, in the source/policy transaction.
                update(c,"INSERT INTO pbac_platform_create_initialization(initialization_key,command_id,operator_identity,ticket,plan_sha256,server_uuid,subject_id,role_id,role_permission_id,base_epoch,result_epoch,result_digest) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
                        KEY,plan.commandId(),plan.operator(),plan.ticket(),sha(bytes),plan.serverUuid(),plan.subject(),plan.role(),relation,plan.epoch(),candidate.epoch(),sha(document));
                validate(c,plan); fence(c);
                if(args[0].equals("verify-rollback")) {
                    c.rollback();
                    if(!"0".equals(scalar(c,"SELECT COUNT(*) FROM pbac_platform_create_initialization WHERE initialization_key=?",KEY))
                            ||!Long.toString(plan.epoch()).equals(scalar(c,"SELECT epoch FROM pbac_policy_head WHERE id=1"))
                            ||!"0".equals(scalar(c,"SELECT COUNT(*) FROM role_permission WHERE role_id=? AND permission_id=?",plan.role(),permission)))
                        throw new IllegalStateException("Rollback postcondition failed");
                    c.rollback(); System.out.println("PASS: source, policy head and receipt rolled back together");
                } else { c.commit(); System.out.println("COMMITTED: one platform:user:create source and policy; epoch="+candidate.epoch()); }
            } catch(Exception failure) { c.rollback(); throw failure; }
        }
    }
    static void validate(Connection c,Plan p) throws Exception {
        if(!UUID.fromString(p.commandId()).toString().equals(p.commandId())||p.subject()<=0||p.role()<=0) throw new IllegalArgumentException("Canonical plan required");
        text(p.operator(),100);text(p.ticket(),200);
        if(!Instant.now().isBefore(p.expiresAt()) || p.expiresAt().isAfter(Instant.now().plusSeconds(1800))) throw new IllegalStateException("Plan expired or invalid lifetime");
        if(!p.serverUuid().equals(scalar(c,"SELECT @@server_uuid"))||!p.database().equals(scalar(c,"SELECT DATABASE()"))||!"tiny_web".equals(p.database())) throw new IllegalStateException("Wrong target");
        if(!p.runtimeDigest().equals(runtimeDigest())) throw new IllegalStateException("Runtime or initialization source changed");
    }
    static void requireOpen(Connection c) throws SQLException {
        if(!"0".equals(scalar(c,"SELECT COUNT(*) FROM pbac_platform_create_initialization WHERE initialization_key=?",KEY)))
            throw new IllegalStateException("Initialization permanently closed; never recreate revoked sources");
    }
    static void requireLegacySourceModel(Connection c) throws SQLException {
        if(!"0".equals(scalar(c,"SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='pbac_source_authorization'")))
            throw new IllegalStateException("Legacy source provisioning is retired: use unified source authorization commands; revocation remains available");
    }
    static void fence(Connection c) throws SQLException {
        if(!"0".equals(scalar(c,"SELECT COUNT(*) FROM information_schema.PROCESSLIST WHERE DB=DATABASE() AND ID<>CONNECTION_ID()")))
            throw new IllegalStateException("Stop all tiny_web writers and drain database connections first");
    }
    static Active active(Connection c) throws Exception {
        long epoch = Long.parseLong(scalar(c,"SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE"));
        try(PreparedStatement s=c.prepareStatement("SELECT document,digest FROM pbac_policy_release WHERE epoch=?")) {
            s.setLong(1,epoch);try(ResultSet r=s.executeQuery()) {
                if(!r.next()) throw new IllegalStateException("Existing policy release required");
                byte[] bytes=r.getBytes(1);String digest=r.getString(2);
                if(!sha(bytes).equals(digest)) throw new IllegalStateException("Policy digest mismatch");
                PolicyRelease release=CODEC.decode(bytes);
                for(var policy:release.policies()) {
                    try { registry(c).requireAction(policy.action()); }
                    catch(IllegalArgumentException missing) { throw new IllegalStateException("Runtime module missing for action: "+policy.action(),missing); }
                }
                release.compile(registry(c),Set.of());
                if(release.epoch()!=epoch) throw new IllegalStateException("Policy epoch mismatch");
                return new Active(epoch,digest,release);
            }
        }
    }
    static String subject(Connection c,long subject,long role) throws Exception {
        String snapshot=scalar(c,"SELECT CONCAT(u.id,':',u.username,':',r.id,':',r.code,':',a.id,':',COALESCE(a.start_time,''),':',COALESCE(a.end_time,'')) FROM `user` u JOIN platform_user_profile p ON p.user_id=u.id JOIN role_assignment a ON a.principal_id=u.id AND a.principal_type='USER' JOIN role r ON r.id=a.role_id WHERE u.id=? AND r.id=? AND u.enabled=TRUE AND u.account_non_expired=TRUE AND u.account_non_locked=TRUE AND u.credentials_non_expired=TRUE AND p.status='ACTIVE' AND r.enabled=TRUE AND r.tenant_id IS NULL AND r.role_level='PLATFORM' AND a.tenant_id IS NULL AND a.scope_type='PLATFORM' AND a.scope_id IS NULL AND a.status='ACTIVE' AND (a.start_time IS NULL OR a.start_time<=NOW()) AND (a.end_time IS NULL OR a.end_time>NOW()) FOR UPDATE",subject,role);
        return sha(snapshot.getBytes(StandardCharsets.UTF_8));
    }
    static Condition condition(long subject) {
        return new All(List.of(new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new Text(Long.toString(subject))),
                new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"scopeType")),new Text("PLATFORM")),new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"credentialRealm")),new Text("GLOBAL")),
                new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownedBySubject")),new Flag(false))));
    }
    static PolicyRelease candidate(Connection c,Active active,long subject) {
        if(active.release().policies().stream().anyMatch(p->p.action().equals(ACTION))) throw new IllegalStateException("Action already governed; use ordinary policy publication");
        var policies=new ArrayList<>(active.release().policies());
        policies.add(new Policy("initial-platform-user-create-"+subject,new Scope(ScopeKind.PLATFORM,"platform"),ACTION,("native-identity"),Effect.ALLOW,
                new All(List.of(condition(subject),new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new Text("RECENT")))),Set.of()));
        var result=new PolicyRelease(Math.addExact(active.epoch(),1),policies,active.release().platformConstraints());
        result.compile(registry(c),Set.of());return result;
    }
    static String runtimeDigest() throws Exception {
        MessageDigest d=MessageDigest.getInstance("SHA-256");
        var files=new TreeSet<Path>();files.add(SOURCE.toAbsolutePath());files.add(Path.of(System.getProperty("java.home"),"bin","java"));
        for(String entry:System.getProperty("java.class.path").split(java.io.File.pathSeparator)) {
            Path p=Path.of(entry).toAbsolutePath();
            if(Files.isDirectory(p)){try(var walk=Files.walk(p)){walk.filter(Files::isRegularFile).forEach(files::add);}}
            else if(Files.isRegularFile(p))files.add(p);else throw new IllegalStateException("Missing runtime dependency");
        }
        for(Path p:files){d.update(p.toString().getBytes(StandardCharsets.UTF_8));d.update((byte)0);try(var in=Files.newInputStream(p)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)d.update(b,0,n);}d.update((byte)0);}
        return HexFormat.of().formatHex(d.digest());
    }
    static void text(String value,int max){if(value==null||value.isBlank()||value.length()>max||value.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Explicit operator and ticket required");}
    static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    static PreparedStatement statement(Connection c,String sql,Object...args)throws SQLException{PreparedStatement s=c.prepareStatement(sql);s.setQueryTimeout(15);for(int i=0;i<args.length;i++)s.setObject(i+1,args[i]);return s;}
    static String scalar(Connection c,String sql,Object...args)throws SQLException{try(var s=statement(c,sql,args);var r=s.executeQuery()){if(!r.next())throw new IllegalStateException("Exactly one result required");String value=r.getString(1);if(r.next()||value==null)throw new IllegalStateException("Ambiguous or absent result");return value;}}
    static void update(Connection c,String sql,Object...args)throws SQLException{try(var s=statement(c,sql,args)){if(s.executeUpdate()!=1)throw new IllegalStateException("Expected one row mutation");}}
    static long insert(Connection c,String sql,Object...args)throws SQLException{try(var s=c.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS)){s.setQueryTimeout(15);for(int i=0;i<args.length;i++)s.setObject(i+1,args[i]);if(s.executeUpdate()!=1)throw new IllegalStateException("Expected one insert");try(var r=s.getGeneratedKeys()){if(!r.next())throw new IllegalStateException("Generated identity required");return r.getLong(1);}}}
}
