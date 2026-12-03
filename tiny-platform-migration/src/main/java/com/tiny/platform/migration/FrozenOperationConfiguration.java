package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Immutable forward-migration input only. Runtime must read the database and never use this resource as fallback. */
public final class FrozenOperationConfiguration {
    public static final String RESOURCE = "db/migration/operation-configuration-v1.json";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private FrozenOperationConfiguration() {}
    public static OperationRegistry registry() {
        try (InputStream input = FrozenOperationConfiguration.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            if (input == null) throw new IllegalStateException("Frozen migration input absent");
            return decode(JSON.readTree(input));
        } catch (Exception failure) { throw new IllegalStateException("Frozen operation migration input invalid", failure); }
    }
    static OperationRegistry decode(JsonNode document) {
        if (document.path("schemaVersion").asInt() != 1 || !document.path("operations").isArray())
            throw new IllegalArgumentException("Operation configuration schema required");
        var operations = new ArrayList<OperationRegistry.Operation>();
        var templateActions = new HashSet<String>();
        for (var row : document.path("operations")) {
            var attrs = new HashMap<PolicyModel.Attribute, AttributeSchema.Type>();
            for (var attr : row.path("attributes")) {
                var key = new PolicyModel.Attribute(PolicyModel.Namespace.valueOf(attr.path("namespace").asText()), attr.path("name").asText());
                if (attrs.putIfAbsent(key, AttributeSchema.Type.valueOf(attr.path("type").asText())) != null)
                    throw new IllegalArgumentException("Duplicate frozen attribute");
            }
            var points = new HashSet<String>();
            for (var point : row.path("executionPoints")) if (!points.add(point.asText()))
                throw new IllegalArgumentException("Duplicate frozen execution point");
            if(!row.path("tenantTemplateAllowed").isBoolean())throw new IllegalArgumentException("Explicit tenant template eligibility required");
            if(row.path("tenantTemplateAllowed").asBoolean())templateActions.add(row.path("action").asText());
            operations.add(new OperationRegistry.Operation(row.path("action").asText(), row.path("resourceType").asText(), points, new AttributeSchema(attrs)));
        }
        return new OperationRegistry(operations,"frozen-migration-v1",templateActions);
    }
    public static String attributes(OperationRegistry.Operation operation) {
        var rows = operation.attributeSchema().attributes().entrySet().stream()
                .sorted(Comparator.comparing((Map.Entry<PolicyModel.Attribute,AttributeSchema.Type> e) -> e.getKey().namespace().name()).thenComparing(e -> e.getKey().name()))
                .map(entry -> {
                    var row = new LinkedHashMap<String,String>();
                    row.put("namespace", entry.getKey().namespace().name()); row.put("name", entry.getKey().name()); row.put("type", entry.getValue().name()); return row;
                }).toList();
        return JSON.writeValueAsString(rows);
    }
    public static String digest(OperationRegistry registry) {
        var text = new StringBuilder();
        for (var operation : registry.operations()) text.append(operation.action()).append('\t').append(operation.resourceType()).append("\t1\t").append(registry.allowsTenantTemplate(operation.action())).append('\t').append(attributes(operation)).append('\n');
        var bindings = new TreeMap<String,String>();
        for (var operation : registry.operations()) for (var point : operation.executionPoints()) bindings.put(point, operation.action());
        bindings.forEach((point, action) -> text.append(point).append('\t').append(action).append("\t1\n"));
        return sha(text.toString());
    }
    public static String sha(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception failure) { throw new IllegalStateException(failure); }
    }
}
