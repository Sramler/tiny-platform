package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Reads one complete, deployment-managed API binding snapshot. There is no code or file fallback. */
public final class JdbcHttpResourceBindingSource implements Supplier<List<TinyAuthorizationManager.Route>> {
    private static final String SQL = "SELECT b.id,b.binding_id,b.http_method,b.route_template,b.variable_types,"
            + "b.tenant_execution_point,b.platform_execution_point,b.resource_expression,b.scope,b.credential_admission,"
            + "(SELECT JSON_ARRAYAGG(JSON_OBJECT('commandKey',x.command_key,'tenantExecutionPoint',x.tenant_execution_point,"
            + "'platformExecutionPoint',x.platform_execution_point)) FROM api_resource_execution x WHERE x.binding_row_id=b.id) execution_commands "
            + "FROM api_resource_binding b ORDER BY b.id";
    private static final JsonMapper JSON = JsonMapper.builder(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(3).maxStringLength(1000).build())
            .build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final JdbcTemplate jdbc;
    private final OperationRegistry operations;
    private final List<com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract.HttpCommand> commandContracts;
    private volatile ValidatedSnapshot previous;

    private record BindingRow(long id, String bindingId, String method, String template, String variableTypes,
                              String tenantPoint, String platformPoint, String expression, String scope,
                              String admission, String commands) {}
    private record ValidatedSnapshot(List<BindingRow> rows, OperationRegistry registry,
                                     List<TinyAuthorizationManager.Route> routes) {}

    public JdbcHttpResourceBindingSource(DataSource source, OperationRegistry operations) {
        this(source,operations,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.httpCommands());
    }
    public JdbcHttpResourceBindingSource(DataSource source, OperationRegistry operations,
            List<com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract.HttpCommand> commandContracts) {
        jdbc = new JdbcTemplate(Objects.requireNonNull(source));
        this.operations = Objects.requireNonNull(operations);
        this.commandContracts=List.copyOf(commandContracts);
    }

    @Override public List<TinyAuthorizationManager.Route> get() {
        try {
            var rows = jdbc.query(SQL, (row, index) -> new BindingRow(row.getLong("id"),
                    required(row, "binding_id", 100), required(row, "http_method", 10),
                    required(row, "route_template", 255), required(row, "variable_types", 1000),
                    required(row, "tenant_execution_point", 150), required(row, "platform_execution_point", 150),
                    required(row, "resource_expression", 255), required(row, "scope", 32),
                    required(row, "credential_admission", 32), row.getString("execution_commands")));
            // Both authoritative reads precede reuse. A concurrent refresh can only supply
            // derived routes for the same raw rows and the same immutable operation catalog.
            var configured = operations.snapshot();
            var loaded = previous;
            if (loaded != null && configured == loaded.registry() && rows.equals(loaded.rows())) return loaded.routes();
            var ids = new HashSet<Long>();
            var routes = rows.stream().map(row -> {
                if (row.id() <= 0 || !ids.add(row.id()))
                    throw new IllegalArgumentException("Distinct positive API binding id required");
                return route(row);
            }).toList();
            TinyAuthorizationManager.validate(routes, configured);
            var deployed=routes.stream().flatMap(route->route.executionCommands().stream().map(command->
                new com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract.HttpCommand(route.method(),route.template(),command.commandKey(),command.tenantExecutionPoint(),command.platformExecutionPoint()))).toList();
            if(deployed.size()!=commandContracts.size() || !deployed.stream().map(JdbcHttpResourceBindingSource::commandIdentity).collect(java.util.stream.Collectors.toSet())
                    .equals(commandContracts.stream().map(JdbcHttpResourceBindingSource::commandIdentity).collect(java.util.stream.Collectors.toSet())))
                throw new IllegalArgumentException("Deployed HTTP command branches differ from the actual command dispatch contract");
            previous = new ValidatedSnapshot(List.copyOf(rows), configured, routes);
            return routes;
        } catch (RuntimeException invalid) {
            throw new IllegalStateException("Unable to load a complete valid api_resource_binding snapshot; HTTP authorization is unavailable: " + invalid.getMessage(), invalid);
        }
    }

    private static List<String> commandIdentity(com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract.HttpCommand command) {
        // MVC and a persisted typed route may use different variable names for the same path.
        // Literal segments, method, command and execution points must still match exactly.
        return List.of(command.method(),command.template().replaceAll("\\{[^{}]+}","{}"),command.commandKey(),command.tenantExecutionPoint(),command.platformExecutionPoint());
    }

    private static TinyAuthorizationManager.Route route(BindingRow row) {
        try {
            return new TinyAuthorizationManager.Route(
                    row.bindingId(), row.method(), row.template(), variables(row.variableTypes()),
                    row.tenantPoint(), row.platformPoint(), row.expression(),
                    TinyAuthorizationManager.Scope.valueOf(row.scope()),
                    TinyAuthorizationManager.AuthenticationCheck.valueOf(row.admission()), commands(row.commands()));
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("Invalid API resource binding row id=" + row.id(), invalid);
        }
    }

    private static List<TinyAuthorizationManager.ExecutionCommand> commands(String document) {
        if (document == null) return List.of();
        Object value = JSON.readValue(document, Object.class);
        if (!(value instanceof List<?> rows) || rows.size() > 100)
            throw new IllegalArgumentException("Bounded API execution command array required");
        return rows.stream().map(raw -> {
            if (!(raw instanceof Map<?, ?> row) || !row.keySet().equals(java.util.Set.of("commandKey", "tenantExecutionPoint", "platformExecutionPoint"))
                    || !(row.get("commandKey") instanceof String command)
                    || !(row.get("tenantExecutionPoint") instanceof String tenant)
                    || !(row.get("platformExecutionPoint") instanceof String platform))
                throw new IllegalArgumentException("Explicit API execution command fields required");
            return new TinyAuthorizationManager.ExecutionCommand(command, tenant, platform);
        }).sorted(java.util.Comparator.comparing(TinyAuthorizationManager.ExecutionCommand::commandKey)).toList();
    }

    private static String required(ResultSet row, String column, int maxLength) throws SQLException {
        String value = row.getString(column);
        if (value == null || value.isBlank() || value.length() > maxLength || !value.equals(value.strip()))
            throw new IllegalArgumentException("Valid API resource binding " + column + " required");
        return value;
    }

    private static Map<String, TinyAuthorizationManager.VariableType> variables(String document) {
        Object value = JSON.readValue(document, Object.class);
        if (!(value instanceof Map<?, ?> raw)) throw new IllegalArgumentException("Variable types must be a JSON object");
        Map<String, TinyAuthorizationManager.VariableType> result = new LinkedHashMap<>();
        raw.forEach((key, type) -> {
            if (!(key instanceof String name) || !name.matches("[A-Za-z][A-Za-z0-9]*") || !(type instanceof String code))
                throw new IllegalArgumentException("Named, typed route variables required");
            result.put(name, TinyAuthorizationManager.VariableType.valueOf(code));
        });
        return Map.copyOf(result);
    }
}
