package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Current database configuration. No static permissions, implicit defaults, or seed-file fallback. */
public final class JdbcOperationConfiguration implements Supplier<OperationRegistry> {
    private final JdbcTemplate jdbc;
    private final DataSource source;
    private final TransactionTemplate transaction;
    private final List<ExecutionContract.Module> contracts;
    private final JsonMapper mapper=JsonMapper.builder().enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private volatile Cached cached;
    private record Cached(long revision,String digest,OperationRegistry registry) {}
    private record Definition(String action,String resource,String attributes,long revision,boolean tenantTemplateAllowed,String fields) {}
    private record Binding(String point,String action,long revision) {}
    public JdbcOperationConfiguration(DataSource source,PlatformTransactionManager manager) {
        this(new JdbcTemplate(Objects.requireNonNull(source)), new TransactionTemplate(Objects.requireNonNull(manager)), OperationContracts.modules());
    }
    JdbcOperationConfiguration(JdbcTemplate jdbc,TransactionTemplate transaction,List<ExecutionContract.Module> contracts) {
        this.jdbc=Objects.requireNonNull(jdbc);
        this.source=jdbc.getDataSource();
        this.transaction=Objects.requireNonNull(transaction);
        this.contracts=List.copyOf(contracts);
    }
    public JdbcOperationConfiguration(DataSource source) {this(source,new DataSourceTransactionManager(source));}
    /** Offline tools already own and fence their JDBC transaction; never commit it here. */
    public OperationRegistry readInExistingJdbcTransaction() {
        return inExistingTransaction(this::read);
    }

    private OperationRegistry inExistingTransaction(Supplier<OperationRegistry> reader) {
        var connection=org.springframework.jdbc.datasource.DataSourceUtils.getConnection(source);
        try {
            if(connection.getAutoCommit())throw new IllegalStateException("Existing JDBC transaction required");
            return reader.get();
        } catch(java.sql.SQLException failure){throw new IllegalStateException(failure);}
        finally {org.springframework.jdbc.datasource.DataSourceUtils.releaseConnection(connection,source);}
    }
    @Override public OperationRegistry get() {
        if(TransactionSynchronizationManager.isActualTransactionActive()) {
            if(TransactionSynchronizationManager.isSynchronizationActive()) {
                for(var synchronization:TransactionSynchronizationManager.getSynchronizations())
                    if(synchronization instanceof TransactionOperationConfigurationSnapshot snapshot && snapshot.owner()==this)
                        return snapshot.registry();
                var snapshot=read();
                TransactionSynchronizationManager.registerSynchronization(new TransactionOperationConfigurationSnapshot(this,snapshot));
                return snapshot;
            }
            return read();
        }
        return transaction.execute(status->read());
    }
    private record ConfigurationHead(long revision, String digest) {}

    private ConfigurationHead lockConfigurationHead() {
        // Publication owns policy-head -> configuration-head. Metadata can be resolved before
        // the business release read, so every configuration reader must keep that same order.
        var policyHeads=jdbc.queryForList("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR SHARE");
        if(policyHeads.size()!=1 || !(policyHeads.getFirst().get("epoch") instanceof Number epoch) || epoch.longValue()<0)
            throw new IllegalStateException("Policy publication ordering anchor required");
        var heads=jdbc.queryForList("SELECT revision,digest,enabled FROM operation_configuration_head WHERE id=1 FOR SHARE");
        if(heads.size()!=1 || !Boolean.TRUE.equals(heads.getFirst().get("enabled")))throw new IllegalStateException("Enabled operation configuration required");
        long revision=((Number)heads.getFirst().get("revision")).longValue();String digest=heads.getFirst().get("digest").toString();
        if(revision<1||!digest.matches("[0-9a-f]{64}"))throw new IllegalStateException("Invalid operation configuration head");
        return new ConfigurationHead(revision, digest);
    }

    private OperationRegistry read() {
        var head = lockConfigurationHead();
        long revision = head.revision();
        String digest = head.digest();
        Cached previous=cached;if(previous!=null&&previous.revision==revision&&previous.digest.equals(digest))return previous.registry;
        var registry = decode(revision, digest);
        validateExecutableContracts(registry);
        cached = new Cached(revision, digest, registry);
        return registry;
    }

    private OperationRegistry decode(long revision, String digest) {
        var definitions=jdbc.query("SELECT action,resource_type,attribute_document,revision,tenant_template_allowed,field_capabilities_document FROM operation_definition ORDER BY action FOR SHARE",(r,n)->new Definition(r.getString(1),r.getString(2),r.getString(3),r.getLong(4),r.getBoolean(5),r.getString(6)));
        var bindings=jdbc.query("SELECT execution_point,action,revision FROM operation_execution_binding ORDER BY execution_point FOR SHARE",(r,n)->new Binding(r.getString(1),r.getString(2),r.getLong(3)));
        var templateAllowed=new HashSet<String>();var points=new HashMap<String,Set<String>>();var canonical=new StringBuilder();var operations=new ArrayList<OperationRegistry.Operation>();
        for(var binding:bindings){if(binding.revision!=revision)throw new IllegalStateException("Partial operation configuration");points.computeIfAbsent(binding.action,k->new TreeSet<>()).add(binding.point);}
        for(var definition:definitions){
            if(definition.revision!=revision)throw new IllegalStateException("Partial operation definition");
            var attributes=new HashMap<PolicyModel.Attribute,AttributeSchema.Type>();
            var tree=mapper.readTree(definition.attributes);if(!tree.isArray())throw new IllegalArgumentException("Attribute array required");
            for(var a:tree){if(a.size()!=3||!a.has("namespace")||!a.has("name")||!a.has("type"))throw new IllegalArgumentException("Canonical attribute required");var key=new PolicyModel.Attribute(PolicyModel.Namespace.valueOf(a.get("namespace").asText()),a.get("name").asText());if(attributes.put(key,AttributeSchema.Type.valueOf(a.get("type").asText()))!=null)throw new IllegalArgumentException("Duplicate configured attribute");}
            var schema=new AttributeSchema(attributes);
            if(definition.tenantTemplateAllowed)templateAllowed.add(definition.action);
            String document=attributes(schema);
            var fieldCapabilities=definition.fields==null?null:OperationConfigurationJson.MAPPER.readValue(definition.fields,FieldAccess.Capabilities.class);
            canonical.append(definition.action).append('\t').append(definition.resource).append('\t').append(revision).append('\t').append(definition.tenantTemplateAllowed).append('\t').append(document);
            if(fieldCapabilities!=null)canonical.append('\t').append(fields(fieldCapabilities));
            canonical.append('\n');
            var execution=points.remove(definition.action);if(execution==null||execution.isEmpty())throw new IllegalArgumentException("Configured permission has no execution binding");
            operations.add(new OperationRegistry.Operation(definition.action,definition.resource,execution,schema,fieldCapabilities));
        }
        if(!points.isEmpty())throw new IllegalArgumentException("Binding references unknown permission");
        for(var binding:bindings)canonical.append(binding.point).append('\t').append(binding.action).append('\t').append(revision).append('\n');
        if(!sha(canonical.toString()).equals(digest))throw new IllegalStateException("Operation configuration digest mismatch");
        return new OperationRegistry(operations,revision+":"+digest,templateAllowed);
    }

    private void validateExecutableContracts(OperationRegistry registry) {
        OperationContracts.validateEntryChecks(contracts);
        var expected=new HashSet<String>();for(var module:contracts)for(var contract:module.operations()){
            expected.addAll(contract.executionPoints());var operation=registry.requireExecutionPoints(contract.executionPoints());
            if(!operation.resourceType().equals(contract.resourceType())||!operation.attributeSchema().equals(contract.attributeSchema())||!Objects.equals(operation.fieldCapabilities(),contract.fieldCapabilities()))throw new IllegalArgumentException("Configuration disagrees with executable object types");
        }
        var actual=new HashSet<String>();registry.operations().forEach(o->actual.addAll(o.executionPoints()));if(!actual.equals(expected))throw new IllegalArgumentException("Unknown or missing executable binding");
    }

    // Only for Liquibase 590-606, before 628 adds workflow taskId. Never cache historical schemas.
    public OperationRegistry readForCrudMigration() {
        return inExistingTransaction(() -> {
            var head = lockConfigurationHead();
            var registry = decode(head.revision(), head.digest());
            verifyHistoricalCrudSchemas(registry);
            return registry;
        });
    }

    // 591 split role/menu/platform-user reads, then 598 split permission reads.
    // Use the first point of each group as its stable identity across action renames.
    private static final Set<String> HISTORICAL_CRUD_SCHEMAS = Set.of(
            "22f248622f3346ea073c9508be87bd9c38768565a7068b3b9232643abc1cf042", // 590
            "16583bf079e0940f6011c47aeb503fa1c2390126c3df8972c197905a73c3921e", // 591
            "04e8a6d2ad78e718d45132a6056d1092028e835bed1d5369a097448db8799fca"  // 598
    );
    static void verifyHistoricalCrudSchemas(OperationRegistry registry) {
        var points = new TreeMap<String,List<String>>();
        for (var operation : registry.operations()) {
            var schema = List.of(operation.resourceType(), attributes(operation.attributeSchema()),
                    operation.fieldCapabilities() == null ? "" : fields(operation.fieldCapabilities()),
                    Collections.min(operation.executionPoints()));
            operation.executionPoints().forEach(point -> points.put(point, schema));
        }
        var actual = sha(OperationConfigurationJson.MAPPER.writeValueAsString(points));
        if (!HISTORICAL_CRUD_SCHEMAS.contains(actual)) {
            throw new IllegalStateException("Unexpected historical CRUD execution schemas: " + actual);
        }
    }
    public static String attributes(AttributeSchema schema) {
        var rows=new ArrayList<Map<String,String>>();schema.attributes().entrySet().stream().sorted(Comparator.comparing((Map.Entry<PolicyModel.Attribute,AttributeSchema.Type> e)->e.getKey().namespace().name()).thenComparing(e->e.getKey().name())).forEach(e->{var row=new LinkedHashMap<String,String>();row.put("namespace",e.getKey().namespace().name());row.put("name",e.getKey().name());row.put("type",e.getValue().name());rows.add(row);});
        return OperationConfigurationJson.MAPPER.writeValueAsString(rows);
    }
    public static String fields(FieldAccess.Capabilities capabilities){
        if(capabilities==null)return null;
        var map=new LinkedHashMap<String,Object>();map.put("readable",new TreeSet<>(capabilities.readable()));map.put("writable",new TreeSet<>(capabilities.writable()));
        return OperationConfigurationJson.MAPPER.writeValueAsString(map);
    }
    public static String sha(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException failure){throw new IllegalStateException(failure);}}
}
