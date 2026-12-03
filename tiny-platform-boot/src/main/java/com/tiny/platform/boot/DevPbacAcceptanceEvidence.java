package com.tiny.platform.boot;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Comparator;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Opt-in evidence from the actual dev application; never changes policy or grants. */
@Component
@Profile("dev")
@ConditionalOnProperty(name = "tiny.pbac.dev-evidence-directory")
public final class DevPbacAcceptanceEvidence implements ApplicationRunner {
    private final OperationRegistry registry;
    private final Path parent;
    private final org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping mappings;
    private final java.util.List<org.springframework.security.web.SecurityFilterChain> securityChains;
    private final java.util.List<OperationRegistry.Module> modules;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public DevPbacAcceptanceEvidence(OperationRegistry registry,
            @Value("${tiny.pbac.dev-evidence-directory}") String directory,
            @org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping")
            org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping mappings,
            java.util.List<org.springframework.security.web.SecurityFilterChain> securityChains,
            java.util.List<OperationRegistry.Module> modules,
            org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.registry = registry;
        this.parent = Path.of(directory).toAbsolutePath().normalize();
        this.mappings = mappings;
        this.securityChains = java.util.List.copyOf(securityChains);
        var contributions = new java.util.ArrayList<OperationRegistry.Module>();
        com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.modules().forEach(module -> contributions.add(
                com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract.materialize(module, registry)));
        contributions.addAll(modules);
        this.modules = java.util.List.copyOf(contributions);
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments arguments) throws Exception {
        if (!parent.equals(parent.toRealPath()) || !Files.isDirectory(parent)
                || !Files.getPosixFilePermissions(parent).equals(PosixFilePermissions.fromString("rwx------"))) {
            throw new IllegalStateException("Dev PBAC evidence requires a canonical private directory");
        }
        Path output = Files.createTempDirectory(parent, "idea-", PosixFilePermissions.asFileAttribute(
                PosixFilePermissions.fromString("rwx------")));
        var operations = registry.operations().stream().sorted(Comparator.comparing(
                OperationRegistry.Operation::action)).toList();
        write(output.resolve("catalog.json"), Map.of("schemaVersion", 1, "operations", operations.stream()
                .map(op -> Map.of("action", op.action(), "resource", op.resourceType())).toList()));
        write(output.resolve("modules.json"), Map.of("schemaVersion", 1, "modules", modules.stream()
                .sorted(Comparator.comparing(OperationRegistry.Module::id))
                .map(module -> Map.of("id", module.id(), "actions", module.operations().stream()
                        .map(OperationRegistry.Operation::action).sorted().toList())).toList()));
        write(output.resolve("schemas.json"), Map.of("schemaVersion", 1,
                "evidenceLevel", "ACTUAL_APPLICATION_REGISTRY_ATTRIBUTE_SCHEMAS",
                "operations", operations.stream().map(op -> Map.of("action", op.action(),
                        "resource", op.resourceType(), "executionPoints", op.executionPoints().stream().sorted().toList(),
                        "attributes", op.attributeSchema().attributes().entrySet().stream()
                                .sorted(Comparator.comparing(e -> e.getKey().namespace().name() + ":" + e.getKey().name()))
                                .map(e -> Map.of("namespace", e.getKey().namespace().name(), "name", e.getKey().name(),
                                        "type", e.getValue().name())).toList())).toList()));
        write(output.resolve("runtime.json"), Map.of("pid", ProcessHandle.current().pid(),
                "profiles", "dev", "evidence", "ACTUAL_APPLICATION_REGISTRY_ONLY_NOT_BUSINESS_ACCEPTANCE",
                "observedAt", java.time.Instant.now().toString(),
                "debugEnabled", java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments()
                        .stream().anyMatch(argument -> argument.startsWith("-agentlib:jdwp=")),
                "database", jdbc.queryForMap("SELECT DATABASE() AS name, @@server_uuid AS serverUuid"),
                "policyEpoch", jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1", Long.class)));
        var endpoints = new java.util.ArrayList<Map<String, Object>>();
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            if (!handler.getBeanType().getName().startsWith("com.tiny.platform.")) return;
            var methods = mapping.getMethodsCondition().getMethods();
            var verbs = methods.isEmpty() ? java.util.List.of("ANY")
                    : methods.stream().map(Enum::name).sorted().toList();
            for (String path : mapping.getPatternValues()) {
                for (String verb : verbs) endpoints.add(Map.of("method", verb, "template", path,
                        "controller", handler.getBeanType().getName(),
                        "handler", handler.getMethod().toGenericString(),
                        "mappingConditions", mapping.toString()));
            }
        });
        endpoints.sort(Comparator.comparing(row -> row.get("method") + " " + row.get("template")
                + " " + row.get("handler")));
        write(output.resolve("http-registration.json"), Map.of("pid", ProcessHandle.current().pid(),
                "evidence", "ACTUAL_IDEA_MVC_REGISTRATION_NOT_FINAL_PEP_EXECUTION", "entries", endpoints));
        write(output.resolve("security-chains.json"), Map.of("pid", ProcessHandle.current().pid(),
                "evidence", "REGISTERED_FILTER_TYPES_NOT_ADMISSION_TEST", "chains", securityChains.stream()
                        .map(chain -> chain.getFilters().stream().map(filter -> filter.getClass().getName()).toList())
                        .toList()));
    }

    private static void write(Path path, Object value) throws Exception {
        Files.createFile(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(path, new ObjectMapper().writeValueAsString(value));
    }
}
