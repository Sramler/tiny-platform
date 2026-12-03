package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.*;
import liquibase.resource.ResourceAccessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Forward-only, equal-contract conversion. It neither grants rights nor activates historical sources. */
public final class OperationConfigurationMigration implements CustomTaskChange {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final PolicyReleaseCodec CODEC = new PolicyReleaseCodec();
    private static final String BASELINE = "db/migration/account-baseline-v1.json";
    @Override public void execute(Database database) throws CustomChangeException {
        try {
            Connection c = ((JdbcConnection) database.getConnection()).getUnderlyingConnection();
            if (c.getAutoCommit()) throw new IllegalStateException("Transactional conversion required");
            for (String table : List.of("operation_configuration_head", "operation_definition", "operation_execution_binding", "account_baseline_head", "account_baseline_rule", "operation_configuration_migration_receipt"))
                if (scalar(c, "SELECT COUNT(*) FROM " + table) != 0) throw new IllegalStateException("Conversion destination must be empty: " + table);
            var registry = FrozenOperationConfiguration.registry();
            if (registry.operations().size() != 411 || registry.operations().stream().mapToLong(o -> o.executionPoints().size()).sum() != 520)
                throw new IllegalStateException("Frozen contract count drift");
            Long epoch = null;
            try (var s = c.prepareStatement("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE"); var r = s.executeQuery()) {
                if (r.next()) epoch = r.getLong(1);
            }
            if (epoch != null) validatePolicy(c, epoch, registry);
            try (var definitions = c.prepareStatement("INSERT INTO operation_definition(action,resource_type,attribute_document,tenant_template_allowed,revision) VALUES(?,?,?,?,1)");
                 var bindings = c.prepareStatement("INSERT INTO operation_execution_binding(execution_point,action,revision) VALUES(?,?,1)")) {
                for (var operation : registry.operations()) {
                    definitions.setString(1, operation.action()); definitions.setString(2, operation.resourceType()); definitions.setString(3, FrozenOperationConfiguration.attributes(operation)); definitions.setBoolean(4,registry.allowsTenantTemplate(operation.action())); definitions.addBatch();
                    for (var point : new TreeSet<>(operation.executionPoints())) { bindings.setString(1, point); bindings.setString(2, operation.action()); bindings.addBatch(); }
                }
                definitions.executeBatch(); bindings.executeBatch();
            }
            var baselines = read(BASELINE);
            for (var group : baselines) seedBaseline(c, group, registry);
            String digest = FrozenOperationConfiguration.digest(registry);
            try (var s = c.prepareStatement("INSERT INTO operation_configuration_head(id,revision,digest,enabled) VALUES(1,1,?,TRUE)")) { s.setString(1,digest); s.executeUpdate(); }
            var receipt = new LinkedHashMap<String,Object>();
            receipt.put("schemaVersion",1); receipt.put("conversion","485-metadata-data-configuration"); receipt.put("operationDigest",digest);
            receipt.put("operationCount",411); receipt.put("executionPointCount",520); receipt.put("baselineGroupCount",baselines.size()); receipt.put("policyEpoch",epoch);
            receipt.put("database", text(c,"SELECT DATABASE()")); receipt.put("serverUuid",text(c,"SELECT @@server_uuid"));
            receipt.put("operationSeedSha256", resourceSha(FrozenOperationConfiguration.RESOURCE)); receipt.put("baselineSeedSha256",resourceSha(BASELINE));
            String document = JSON.writeValueAsString(receipt);
            try (var s = c.prepareStatement("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES('485-metadata-data-configuration',?,?)")) { s.setString(1,document); s.setString(2,FrozenOperationConfiguration.sha(document)); s.executeUpdate(); }
            if (scalar(c,"SELECT COUNT(*) FROM operation_definition") != 411 || scalar(c,"SELECT COUNT(*) FROM operation_execution_binding") != 520 || scalar(c,"SELECT COUNT(*) FROM account_baseline_head") != 4)
                throw new IllegalStateException("Conversion count mismatch");
        } catch (Exception failure) { throw new CustomChangeException("Operation configuration conversion refused; no authorization expansion permitted", failure); }
    }
    private static void seedBaseline(Connection c, JsonNode group, OperationRegistry registry) throws Exception {
        String family=group.path("family").asText(), scope=group.path("scopeType").asText();
        if (!Set.of("SELF_SERVICE","NAVIGATION").contains(family) || !Set.of("PLATFORM","TENANT").contains(scope)) throw new IllegalArgumentException("Invalid baseline source");
        var rows = new ArrayList<JsonNode>(); group.path("rules").forEach(rows::add); rows.sort(Comparator.comparing(row->row.path("action").asText()));
        var canonical = new StringBuilder();
        try (var s=c.prepareStatement("INSERT INTO account_baseline_rule(family,scope_type,action,resource_type,condition_document,revision) VALUES(?,?,?,?,?,1)")) {
            for (var row:rows) {
                String action=row.path("action").asText(),resource=row.path("resourceType").asText(),document=row.path("conditionDocument").asText();
                var operation=registry.requireAction(action); if(!operation.resourceType().equals(resource))throw new IllegalArgumentException("Baseline resource drift");
                operation.attributeSchema().validate(CODEC.decodeCondition(document.getBytes(StandardCharsets.UTF_8)));
                canonical.append(action).append('\t').append(resource).append("\t1\t").append(document).append('\n');
                s.setString(1,family);s.setString(2,scope);s.setString(3,action);s.setString(4,resource);s.setString(5,document);s.addBatch();
            }
            s.executeBatch();
        }
        try(var s=c.prepareStatement("INSERT INTO account_baseline_head(family,scope_type,revision,digest,enabled) VALUES(?,?,1,?,TRUE)")) {s.setString(1,family);s.setString(2,scope);s.setString(3,FrozenOperationConfiguration.sha(canonical.toString()));s.executeUpdate();}
    }
    private static void validatePolicy(Connection c,long epoch,OperationRegistry registry)throws Exception {
        try(var s=c.prepareStatement("SELECT document,digest FROM pbac_policy_release WHERE epoch=?")) {
            s.setLong(1,epoch);try(var r=s.executeQuery()) {if(!r.next())throw new IllegalStateException("Current policy missing");String document=r.getString(1);if(!FrozenOperationConfiguration.sha(document).equals(r.getString(2)))throw new IllegalStateException("Policy digest drift");CODEC.decode(document.getBytes(StandardCharsets.UTF_8)).compile(registry,Set.of());}
        }
    }
    private static JsonNode read(String resource)throws Exception {try(var input=OperationConfigurationMigration.class.getClassLoader().getResourceAsStream(resource)){if(input==null)throw new IllegalStateException("Frozen input missing");return JSON.readTree(input);}}
    private static String resourceSha(String resource)throws Exception {try(var input=OperationConfigurationMigration.class.getClassLoader().getResourceAsStream(resource)){if(input==null)throw new IllegalStateException("Frozen input missing");return FrozenOperationConfiguration.sha(new String(input.readAllBytes(),StandardCharsets.UTF_8));}}
    private static long scalar(Connection c,String sql)throws SQLException {try(var s=c.createStatement();var r=s.executeQuery(sql)){if(!r.next())throw new IllegalStateException("Scalar absent");return r.getLong(1);}}
    private static String text(Connection c,String sql)throws SQLException {try(var s=c.createStatement();var r=s.executeQuery(sql)){if(!r.next())throw new IllegalStateException("Text absent");return r.getString(1);}}
    @Override public String getConfirmationMessage(){return "411 operation definitions, 520 execution bindings and equal account baselines persisted; authorization sources and policy epoch unchanged";}
    @Override public void setUp(){}
    @Override public void setFileOpener(ResourceAccessor accessor){}
    @Override public ValidationErrors validate(Database database){return new ValidationErrors();}
}
