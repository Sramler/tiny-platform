import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Designates a formally provisioned platform account. Roles, credentials and permissions use their own commands. */
public final class PlatformBuiltinIdentityInitializationCli {
    private static final String KIND = "PLATFORM_BUILTIN_IDENTITY_INITIALIZATION";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> WRITTEN_TABLES = List.of("user", "platform_builtin_identity_receipt",
            "pbac_authorization_source_revision", "pbac_export_row_revision", "pbac_export_dataset_watermark");

    record Plan(UUID command, String purpose, long definitionRevision, UUID provisionCommand,
                long subject, String username, String userCode) {}

    public static void main(String[] args) throws Exception {
        if (args.length != 9) {
            throw new IllegalArgumentException("repo intent freeze original runtime transport plan rollback output required");
        }
        Path repo = Path.of(args[0]).toRealPath(), intentPath = Path.of(args[1]), freeze = Path.of(args[2]);
        Path original = Path.of(args[3]), runtime = Path.of(args[4]), transport = Path.of(args[5]);
        Path planPath = Path.of(args[6]), rollback = Path.of(args[7]), output = Path.of(args[8]);
        var intent = JSON.readTree(WorkloadRegistrationMaintenanceCli.privateBytes(intentPath));
        String mode = field(intent, "mode");
        boolean verify = "VERIFY_INITIALIZATION".equals(mode);
        if (!KIND.equals(field(intent, "kind")) || !intent.path("approved").isBoolean()
                || !intent.path("approved").booleanValue() || !verify && !"APPLY_INITIALIZATION".equals(mode)) {
            throw new IllegalArgumentException("Approved builtin identity initialization ticket required");
        }
        if (Files.exists(output, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(output.getParent())) {
            throw new IllegalArgumentException("Fresh private output required");
        }
        String planSha = field(intent, "approvedPlanSha256");
        String runtimeSha = field(intent, "runtimeSha256");
        String transportSha = field(intent, "transportSha256");
        var plan = parse(WorkloadRegistrationMaintenanceCli.pinned(planPath, planSha));
        var settings = WorkloadRegistrationMaintenanceCli.pinned(transport, transportSha);
        WorkloadRegistrationMaintenanceCli.exactKeys(settings, Set.of("jdbcUrl", "username", "storedTimeZone"));
        String url = field(settings, "jdbcUrl");
        if (!url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/tiny_web")
                || !field(settings, "storedTimeZone").equals(field(intent, "storedTimeZone"))) {
            throw new IllegalArgumentException("Exact local transport and time zone required");
        }
        var reviewedRuntime = new ReviewedHumanGovernanceRuntime(runtime, runtimeSha);
        Runnable verifyFiles = () -> {
            reviewedRuntime.run();
            try {
                WorkloadRegistrationMaintenanceCli.pinned(planPath, planSha);
                WorkloadRegistrationMaintenanceCli.pinned(transport, transportSha);
            } catch (Exception e) {
                throw new IllegalStateException("Reviewed initialization inputs changed", e);
            }
        };
        String databasePassword = System.getenv("DB_PASSWORD");
        if (databasePassword == null || databasePassword.isBlank()) {
            throw new IllegalStateException("Runtime database credential required");
        }
        try (var connection = DriverManager.getConnection(url, field(settings, "username"), databasePassword)) {
            var source = new SingleConnectionDataSource(connection, true);
            var jdbc = new JdbcTemplate(source);
            var manager = new DataSourceTransactionManager(source);
            var registry = new JdbcOperationConfiguration(source, manager);
            var fence = new LocalHumanGovernanceFence(connection, repo, intentPath, freeze, original,
                    verifyFiles, () -> registry.get().configurationVersion());
            var live = fence.recheck();
            String bindingSha = digest(live.target());
            String provisionAction = registry.get().requireExecutionPoint("identity.platform.provision").action();
            var tx = new TransactionTemplate(manager);
            tx.setTimeout(15);
            String before = cleanupFingerprint(connection,
                    Objects.requireNonNull(tx.execute(status -> snapshot(jdbc, plan, provisionAction))));
            String ticket = field(intent, "ticket");
            if (!verify) {
                var evidence = WorkloadRegistrationMaintenanceCli.pinned(rollback, field(intent, "rollbackEvidenceSha256"));
                if (!KIND.equals(field(evidence, "kind")) || !"VERIFY_INITIALIZATION".equals(field(evidence, "mode"))
                        || !planSha.equals(field(evidence, "planSha256")) || !runtimeSha.equals(field(evidence, "runtimeSha256"))
                        || !bindingSha.equals(field(evidence, "bindingSha256")) || !ticket.equals(field(evidence, "ticket"))
                        || !before.equals(field(evidence, "beforeSha256")) || !before.equals(field(evidence, "afterSha256"))) {
                    throw new IllegalStateException("Matching verified rollback and unchanged state required");
                }
            }
            Files.createFile(output, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            tx.executeWithoutResult(status -> {
                fence.recheck();
                if (!before.equals(cleanupFingerprint(connection, snapshot(jdbc, plan, provisionAction)))) {
                    throw new IllegalStateException("Initialization state changed");
                }
                Long role = jdbc.queryForObject("""
                    SELECT r.id FROM platform_builtin_identity_definition d
                    JOIN role r ON BINARY r.code=BINARY d.role_code AND r.tenant_id IS NULL
                    WHERE d.purpose_key=? AND d.revision=? AND d.enabled
                        AND r.role_level='PLATFORM' AND r.builtin AND r.enabled FOR UPDATE
                    """, Long.class, plan.purpose(), plan.definitionRevision());
                jdbc.update("""
                    INSERT INTO platform_builtin_identity_receipt
                        (purpose_key,command_id,provision_command_id,subject_id,username,user_code,role_id,definition_revision,
                         operator_identity,ticket,plan_sha256,runtime_sha256,server_uuid)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """, plan.purpose(), plan.command().toString(), plan.provisionCommand().toString(),
                    plan.subject(), plan.username(), plan.userCode(), role, plan.definitionRevision(),
                    live.target().operatorIdentity(), ticket, planSha, runtimeSha, live.target().serverUuid());
                if (jdbc.update("UPDATE `user` SET builtin=TRUE WHERE id=? AND builtin=FALSE", plan.subject()) != 1) {
                    throw new IllegalStateException("Builtin designation compare-and-set failed");
                }
                if (verify) status.setRollbackOnly();
                fence.recheck();
            });
            String after = cleanupFingerprint(connection,
                    Objects.requireNonNull(tx.execute(status -> snapshot(jdbc, plan, provisionAction))));
            if (verify && !before.equals(after)) throw new IllegalStateException("Rollback state differs");
            Files.write(output, JSON.writeValueAsBytes(Map.of(
                    "kind", KIND, "mode", mode, "planSha256", planSha, "runtimeSha256", runtimeSha,
                    "bindingSha256", bindingSha, "ticket", ticket, "beforeSha256", before, "afterSha256", after,
                    "commandId", plan.command().toString())));
        }
    }

    private static String cleanupFingerprint(java.sql.Connection connection, String planState) {
        try {
            return digest(List.of(planState, CleanupRecoveryMaintenanceCli.fingerprint(connection, WRITTEN_TABLES)));
        } catch (Exception e) {
            throw new IllegalStateException("Cannot verify builtin identity rollback inventory", e);
        }
    }

    private static String snapshot(JdbcTemplate jdbc, Plan plan, String provisionAction) {
        var account = jdbc.queryForList("""
            SELECT u.id,u.username,u.user_code,u.builtin,u.identity_revision,p.status,
                   c.command_id,c.subject_id,c.payload_sha256,c.result_credential_id,c.result_credential_generation,k.credential_generation
            FROM `user` u JOIN platform_user_profile p ON p.user_id=u.id
            JOIN pbac_identity_command_receipt c ON c.target_user_id=u.id
            JOIN user_auth_credential k ON k.id=c.result_credential_id AND k.user_id=u.id
            WHERE u.id=? AND BINARY u.username=BINARY ? AND BINARY u.user_code=BINARY ?
                AND u.enabled AND u.account_non_expired AND u.account_non_locked AND u.credentials_non_expired
                AND u.deleted_at IS NULL
                AND NOT EXISTS (SELECT 1 FROM tenant_user m WHERE m.user_id=u.id)
                AND p.status='ACTIVE' AND c.command_id=? AND c.scope_type='PLATFORM' AND c.scope_key='PLATFORM'
                AND BINARY c.operation_kind=BINARY ? AND k.realm_key='GLOBAL' AND k.authentication_provider='LOCAL'
                AND k.authentication_type='PASSWORD' AND c.result_revision=u.identity_revision
                AND c.result_credential_generation=k.credential_generation
            FOR UPDATE
            """, plan.subject(), plan.username(), plan.userCode(), plan.provisionCommand().toString(), provisionAction);
        var definitions = jdbc.queryForList("""
            SELECT d.purpose_key,d.revision,d.role_code,d.default_username,d.display_name,d.enabled,r.id,r.definition_revision FROM platform_builtin_identity_definition d
            JOIN role r ON BINARY r.code=BINARY d.role_code AND r.tenant_id IS NULL
            WHERE d.purpose_key=? AND d.revision=? AND d.enabled
                AND r.role_level='PLATFORM' AND r.builtin AND r.enabled FOR UPDATE
            """, plan.purpose(), plan.definitionRevision());
        var receipts = jdbc.queryForList("""
            SELECT purpose_key,command_id,provision_command_id,subject_id,role_id,definition_revision
            FROM platform_builtin_identity_receipt WHERE purpose_key=? OR subject_id=? OR command_id=? FOR UPDATE
            """, plan.purpose(), plan.subject(), plan.command().toString());
        var assignments = jdbc.queryForList(
                "SELECT id FROM role_assignment WHERE principal_type='USER' AND principal_id=? ORDER BY id FOR UPDATE", plan.subject());
        if (account.size() != 1 || definitions.size() != 1 || !assignments.isEmpty()) {
            throw new IllegalStateException("Exact freshly provisioned unassigned account and enabled definition required");
        }
        return digest(List.of(account, definitions, receipts));
    }

    static Plan parse(JsonNode node) {
        WorkloadRegistrationMaintenanceCli.exactKeys(node,
                Set.of("commandId", "purpose", "definitionRevision", "provisionCommandId", "subjectId", "username", "userCode"));
        String purpose = field(node, "purpose");
        if (!purpose.matches("[a-z][a-z0-9]*(?:-[a-z0-9]+)*") || purpose.length() > 64) {
            throw new IllegalArgumentException("Canonical product identity purpose required");
        }
        return new Plan(uuid(node, "commandId"), purpose, positive(node, "definitionRevision"),
                uuid(node, "provisionCommandId"), positive(node, "subjectId"), field(node, "username"), field(node, "userCode"));
    }

    private static UUID uuid(JsonNode node, String name) {
        String value = field(node, name);
        UUID uuid = UUID.fromString(value);
        if (!uuid.toString().equals(value)) throw new IllegalArgumentException("Canonical command ID required");
        return uuid;
    }

    private static long positive(JsonNode node, String name) {
        String value = field(node, name);
        if (!value.matches("[1-9][0-9]{0,18}")) throw new IllegalArgumentException("Positive decimal ID required");
        return Long.parseLong(value);
    }

    private static String field(JsonNode node, String name) {
        var value = node.get(name);
        if (value == null || !value.isString() || value.asText().isBlank() || !value.asText().equals(value.asText().strip())) {
            throw new IllegalArgumentException("Exact required field: " + name);
        }
        return value.asText();
    }

    private static String digest(Object value) {
        try {
            return WorkloadRegistrationMaintenanceCli.sha(JSON.writeValueAsBytes(value));
        } catch (Exception e) {
            throw new IllegalStateException("Cannot verify initialization state", e);
        }
    }
}
