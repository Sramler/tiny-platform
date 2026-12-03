package com.tiny.platform.core.oauth.security;

import jakarta.servlet.Filter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real-DB drift gate between Spring MVC controller mappings and enabled api_endpoint carriers.
 *
 * <p>The class intentionally ends in {@code IT}; the ordinary Surefire unit suite does not pick it
 * up. {@code scripts/verify-api-endpoint-controller-drift.sh} runs it explicitly against a migrated
 * MySQL database so the gate validates the real Liquibase result rather than an H2 approximation.</p>
 */
@SpringBootTest(
    classes = com.tiny.platform.boot.TinyPlatformBootApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.MOCK,
    properties = {
        "spring.quartz.auto-startup=false",
        "scheduling.worker.enabled=false",
        "scheduling.execution-control.enabled=false",
        "authentication.jwt.public-key-path=classpath:keys/public.pem",
        "authentication.jwt.private-key-path=classpath:keys/private.pem",
        "authentication.clients[0].client-id=api-endpoint-drift-gate",
        "authentication.clients[0].client-secret=drift-gate-secret",
        "authentication.clients[0].authentication-methods[0]=client_secret_basic",
        "authentication.clients[0].grant-types[0]=authorization_code",
        "authentication.clients[0].redirect-uris[0]=http://localhost:9000/",
        "authentication.clients[0].scopes[0]=openid",
        "authentication.clients[0].client-setting.require-authorization-consent=false"
    }
)
@ActiveProfiles("e2e")
class ApiEndpointControllerMappingDriftIT {

    @Autowired private org.springframework.core.env.Environment environment;
    @Autowired private org.springframework.context.ApplicationContext applicationContext;

    private static final Pattern PLACEHOLDER_SEGMENT = Pattern.compile("^\\{[^/{}]+}$");

    @Autowired
    private RequestMappingHandlerMapping requestMappingHandlerMapping;

    @Autowired
    private List<SecurityFilterChain> securityFilterChains;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry pbacRegistry;

    private final java.util.List<String> admissionMismatches=new java.util.ArrayList<>();

    @Autowired
    private com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager currentHttpBindings;
    private com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager expectedBindings;
    private List<PersistedRoute> persistedRoutes;
    private record PersistedRoute(String method,String template,String scope,Map<String,String> variables) {}

    @org.junit.jupiter.api.BeforeEach
    void captureCurrentDeployment() {
        expectedBindings=currentHttpBindings.snapshot();
        persistedRoutes=jdbcTemplate.query("SELECT http_method,route_template,scope,variable_types FROM api_resource_binding",
            (row,index)-> {
                Map<String,String> variables=new LinkedHashMap<>();
                new tools.jackson.databind.ObjectMapper().readTree(row.getString(4)).properties()
                    .forEach(entry->variables.put(entry.getKey(),entry.getValue().asText()));
                return new PersistedRoute(row.getString(1),row.getString(2),row.getString(3),variables);
            });
        admissionMismatches.clear();
    }

    // Independent MVC path parser and raw persisted facts: do not ask the manager
    // under test to calculate its own expected authentication/scope result.
    private List<PersistedRoute> persistedMatches(MockHttpServletRequest request) {
        var parser=new org.springframework.web.util.pattern.PathPatternParser();
        var path=org.springframework.http.server.PathContainer.parsePath(request.getRequestURI());
        return persistedRoutes.stream().filter(route->route.method().equals(request.getMethod())
            &&independentlyMatches(parser,route,path)).toList();
    }
    private boolean independentlyMatches(org.springframework.web.util.pattern.PathPatternParser parser,
            PersistedRoute route,org.springframework.http.server.PathContainer path) {
        var match=parser.parse(route.template()).matchAndExtract(path);
        if(match==null)return false;
        return route.variables().entrySet().stream().allMatch(entry->{
            String value=match.getUriVariables().get(entry.getKey());
            if(value==null)return false;
            String pattern=switch(entry.getValue()) {
                case "POSITIVE_LONG" -> "[1-9][0-9]{0,18}";
                case "POSITIVE_INT" -> "[1-9][0-9]{0,9}";
                case "UUID" -> "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
                case "EXPORT_ID" -> "[A-Za-z0-9][A-Za-z0-9._-]{0,63}";
                case "SEGMENT" -> "[^/]+";
                case "WORKFLOW_ID" -> "[^/]{1,64}";
                case "BUSINESS_TYPE" -> "[^/;]{1,64}";
                case "BUSINESS_ID" -> "[^/;]{1,128}";
                default -> throw new AssertionError("Unknown persisted variable type: "+entry.getValue());
            };
            return value.matches(pattern);
        });
    }
    private boolean expectedAdmission(MockHttpServletRequest request,String scope,boolean authenticated) {
        var matches=persistedMatches(request);
        assertThat(matches).as("Unambiguous persisted binding for %s %s",request.getMethod(),request.getRequestURI()).hasSize(1);
        if(!authenticated||scope.equals("NONE")||scope.equals("MISMATCH"))return false;
        return matches.getFirst().scope().equals("PLATFORM_OR_TENANT")||matches.getFirst().scope().equals(scope);
    }


    /** Runtime registration inventory, not proof that a business method executed its final PEP. */
    @Test
    void exportRuntimePbacEntryInventory() throws Exception {
        if (environment.getProperty("pbac.inventory.verify-readiness-probe", Boolean.class, false)) {
            assertThat(environment.matchesProfiles("standard-extend")).isTrue();
            assertThat(jdbcTemplate.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1", Long.class)).isZero();
            var probe = applicationContext.getBean("standardExtendProbeFilter", org.springframework.boot.web.servlet.FilterRegistrationBean.class);
            var ready = new org.springframework.mock.web.MockHttpServletResponse();
            probe.getFilter().doFilter(new MockHttpServletRequest("GET", "/readyz"), ready,
                (request, response) -> { throw new AssertionError("Actual readiness probe did not intercept"); });
            assertThat(ready.getStatus()).isEqualTo(503);
            var live = new org.springframework.mock.web.MockHttpServletResponse();
            probe.getFilter().doFilter(new MockHttpServletRequest("GET", "/livez"), live,
                (request, response) -> { throw new AssertionError("Actual liveness probe did not intercept"); });
            assertThat(live.getStatus()).isEqualTo(200);
            var head = new org.springframework.mock.web.MockHttpServletResponse();
            probe.getFilter().doFilter(new MockHttpServletRequest("HEAD", "/readyz"), head,
                (request, response) -> { throw new AssertionError("Actual HEAD readiness probe did not intercept"); });
            assertThat(head.getStatus()).isEqualTo(503);
            assertThat(head.getContentAsByteArray()).isEmpty();
            java.nio.file.Files.writeString(java.nio.file.Path.of("target", "pbac-current-policy-readiness-composition.json"),
                new tools.jackson.databind.ObjectMapper().writeValueAsString(Map.of("actualStandardExtendProfile", true,
                    "actualProbeBean", true, "headZeroReady503", true, "liveness200", true, "headBodyEmpty", true)));
        }
        assertThat(securityFilterChains.stream().flatMap(chain->chain.getFilters().stream()).noneMatch(filter->filter.getClass().getName().equals("com.tiny.platform.core.oauth.security.ApiEndpointRequirementFilter"))).as("Retired ResourceService fallback must not be registered").isTrue();
        var riskEvidence=com.tiny.platform.boot.pbac.ActualTrustedRiskCompositionAssertions.verify(applicationContext,securityFilterChains,pbacRegistry,environment.getProperty("pbac.inventory.verify-numbering-grpc",Boolean.class,false));
        java.nio.file.Files.writeString(java.nio.file.Path.of("target","pbac-trusted-risk-composition.json"),new tools.jackson.databind.ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(riskEvidence));
        var memberCarriers=jdbcTemplate.queryForList("SELECT id,uri,required_permission_id,permission FROM api_endpoint WHERE tenant_id IS NULL AND BINARY resource_level=BINARY 'PLATFORM' AND method='GET' AND uri IN ('/platform/tenants/{tenantId}/users','/platform/tenants/{tenantId}/users/{userId}')");
        assertThat(memberCarriers).hasSize(2);
        for(var carrier:memberCarriers) {
            assertThat(carrier.get("required_permission_id")).isNull();assertThat(carrier.get("permission")).isNull();
            String memberAction=carrier.get("uri").toString().endsWith("/{userId}")?"platform:tenant:user:view":"platform:tenant:user:list";
            var requirements=jdbcTemplate.queryForList("SELECT r.requirement_group,p.permission_code,r.negated FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r.api_endpoint_id=? ORDER BY r.requirement_group,p.permission_code",carrier.get("id"));
            assertThat(requirements).hasSize(4);
            for(int group=0;group<2;group++) {
                final int g=group;
                var entries=requirements.stream().filter(row->((Number)row.get("requirement_group")).intValue()==g).toList();
                assertThat(entries.stream().map(row->row.get("permission_code").toString()).toList()).containsExactlyInAnyOrder(memberAction,g==0?"platform:tenant:list":"platform:tenant:view");
                assertThat(entries).allMatch(row->row.get("negated") instanceof Boolean b?!b:((Number)row.get("negated")).intValue()==0);
            }
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM pbac_member_read_carrier_migration WHERE api_endpoint_id=?",Integer.class,carrier.get("id"))).isEqualTo(1);
        }
        boolean workflowEnabled=environment.getProperty("camunda.bpm.enabled",Boolean.class,false);
        if(workflowEnabled) {
            assertThat(applicationContext.getBeansOfType(org.camunda.bpm.engine.ProcessEngine.class)).isNotEmpty();
            assertThat(pbacRegistry.operations()).anyMatch(operation->operation.action().equals("workflow:model:deploy"));
        }
        var disabledFallbacks=applicationContext.getBeansOfType(com.tiny.platform.application.oauth.workflow.ProcessDisabledFallbackController.class);
        if(workflowEnabled) assertThat(disabledFallbacks).as("Enabled engine must not register disabled fallback routes").isEmpty();
        else assertThat(disabledFallbacks).as("Explicitly disabled engine has one availability response controller").hasSize(1);
        String suffix=workflowEnabled?"-workflow":"";
        if(environment.getProperty("pbac.inventory.verify-numbering-grpc",Boolean.class,false)) {
            var grpcEvidence=com.tiny.platform.boot.pbac.NumberingGrpcActualCompositionAssertions.verify(applicationContext);
            java.nio.file.Files.writeString(java.nio.file.Path.of("target","pbac-numbering-grpc-composition"+suffix+".json"),new tools.jackson.databind.ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(grpcEvidence));
        }
        java.nio.file.Files.writeString(java.nio.file.Path.of("target","pbac-carrier-http-ownership"+suffix+".json"),new tools.jackson.databind.ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(verifyCarrierOwnership()));
        List<Map<String, Object>> entries = new ArrayList<>();
        for (var mapping : requestMappingHandlerMapping.getHandlerMethods().entrySet()) {
            var handler = mapping.getValue();
            if (!handler.getBeanType().getName().startsWith("com.tiny.platform.")) { continue; }
            var methods = mapping.getKey().getMethodsCondition().getMethods();
            List<String> verbs = methods.isEmpty() ? List.of("ANY") : methods.stream().map(Enum::name).sorted().toList();
            for (String path : new TreeSet<>(mapping.getKey().getPatternValues())) {
                for (String verb : verbs) {
                    var request = new MockHttpServletRequest(verb, materializeControllerPath(path));
                    request.setServletPath(request.getRequestURI());
                    // Inventory uses the current persistent catalogue; admission expectations below are independently calculated.
                    // resolve rejects overlapping matches instead of hiding them with Optional.or.
                    var invocation = expectedBindings.resolve(request);
                    boolean matched=expectedBindings.registeredBindingIds(request).size()==1;
                    boolean legacyFilter = false; // Retired ResourceService fallback is forbidden.
                    var annotation = org.springframework.core.annotation.AnnotatedElementUtils.findMergedAnnotation(
                        handler.getMethod(), org.springframework.security.access.prepost.PreAuthorize.class);
                    if (annotation == null) {
                        annotation = org.springframework.core.annotation.AnnotatedElementUtils.findMergedAnnotation(
                            handler.getBeanType(), org.springframework.security.access.prepost.PreAuthorize.class);
                    }
                    if(annotation!=null) {
                        var references=Pattern.compile("@([A-Za-z_][A-Za-z0-9_]*)\\.([A-Za-z_][A-Za-z0-9_]*)\\s*\\(").matcher(annotation.value());
                        while(references.find()) {
                            String bean=references.group(1),method=references.group(2);
                            assertThat(applicationContext.containsBean(bean)).as("Live authorization bean %s for %s %s",bean,verb,path).isTrue();
                            Class<?> type=org.springframework.aop.support.AopUtils.getTargetClass(applicationContext.getBean(bean));
                            assertThat(java.util.Arrays.stream(type.getMethods()).anyMatch(candidate->candidate.getName().equals(method)))
                                .as("Live authorization method %s.%s for %s %s",bean,method,verb,path).isTrue();
                        }
                    }
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("method", verb);
                    row.put("template", path);
                    row.put("controller", handler.getBeanType().getName());
                    row.put("handler", handler.getMethod().toGenericString());
                    row.put("mappingConditions", mapping.getKey().toString());
                    row.put("legacyRequirementFilter", legacyFilter);
                    row.put("preAuthorizePresent", annotation != null);
                    row.put("httpBindingProbe", matched ? "MATCHED" : "UNMATCHED");
                    if (matched) {
                        verifyActualHttpAdmission(request);
                        row.put("actualSecurityChainAdmission", "VERIFIED_SCOPE_AND_AUTHENTICATION_MATRIX");
                        if(invocation.isPresent()) {
                            var operation = pbacRegistry.requireExecutionPoint(invocation.get().executionPoint());
                            row.put("executionPoint", invocation.get().executionPoint());
                            row.put("action", operation.action());
                            row.put("resourceType", operation.resourceType());
                        } else row.put("executionSelection","BUSINESS_COMMAND_REQUIRED");
                    }
                    row.put("byScope", exactRuntimeBindingsByScope(request));
                    row.put("bindingInterpretation", "BY_SCOPE_ONLY_TOP_LEVEL_PROBE_IS_NOT_SCOPE_AUTHORITY");
                    row.put("protocolClassification", matched?"PBAC_BUSINESS_ENTRY":com.tiny.platform.core.oauth.config.DefaultSecurityConfig.classifyAuthenticationProtocol(request).orElse("UNBOUND_BUSINESS_DEFAULT_DENY"));
                    row.put("finalExecutionEvidence", "REQUIRED_SEPARATELY");
                    entries.add(row);
                }
            }
        }
        assertThat(admissionMismatches).as("Actual security chain admission mismatches").isEmpty();
        entries.sort(Comparator.comparing(row -> row.get("method") + " " + row.get("template") + " " + row.get("handler")));
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("schemaVersion", 1);
        report.put("evidenceLevel", "SPRING_MVC_REGISTRATION_AND_HTTP_BINDING_PROBE");
        report.put("limitations", List.of("Materialized path probe is not exhaustive route equivalence",
            workflowEnabled?"Camunda enabled, job execution disabled; final HTTP/business behavior requires separate evidence":"e2e profile disables Camunda; workflow-enabled inventory required separately",
            "Method, message, scheduled, plugin and internal entrypoints require separate coverage",
            "Authentication-only/public endpoints require explicit review; unmatched does not mean unprotected"));
        report.put("workflowEnabled",workflowEnabled);
        report.put("entryCount", entries.size());
        report.put("matchedHttpBindingCount", entries.stream().filter(row -> row.get("httpBindingProbe").equals("MATCHED")).count());
        report.put("legacyRequirementFilterCount", entries.stream().filter(row -> Boolean.TRUE.equals(row.get("legacyRequirementFilter"))).count());
        report.put("preAuthorizeCount", entries.stream().filter(row -> Boolean.TRUE.equals(row.get("preAuthorizePresent"))).count());
        report.put("cutoverReady", false);
        report.put("entries", entries);
        var output = java.nio.file.Path.of("target", "pbac-http-entrypoints"+suffix+".json");
        java.nio.file.Files.createDirectories(output.getParent());
        java.nio.file.Files.writeString(output, new tools.jackson.databind.ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(report));
        // Only the active test context's code-owned registry; not evidence of full production coverage.
        var catalog = Map.of("schemaVersion", 1, "operations", pbacRegistry.operations().stream()
            .map(operation -> Map.of("action", operation.action(), "resource", operation.resourceType())).toList());
        java.nio.file.Files.writeString(java.nio.file.Path.of("target", "pbac-operation-catalog"+suffix+".json"),
            new tools.jackson.databind.ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(catalog));
        // Preserve the simple action catalogue above; export the actual typed fact contract separately.
        var schemas = pbacRegistry.operations().stream().map(operation -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("action", operation.action());
            row.put("resource", operation.resourceType());
            row.put("executionPoints", operation.executionPoints().stream().sorted().toList());
            row.put("attributes", operation.attributeSchema().attributes().entrySet().stream()
                .sorted(Comparator.comparing(entry -> entry.getKey().namespace().name() + ":" + entry.getKey().name()))
                .map(entry -> Map.of("namespace", entry.getKey().namespace().name(), "name", entry.getKey().name(), "type", entry.getValue().name())).toList());
            return row;
        }).toList();
        java.nio.file.Files.writeString(java.nio.file.Path.of("target", "pbac-operation-schemas"+suffix+".json"),
            new tools.jackson.databind.ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(
                Map.of("schemaVersion", 1, "evidenceLevel", "ACTUAL_APPLICATION_REGISTRY_ATTRIBUTE_SCHEMAS", "operations", schemas)));
        assertThat(entries).isNotEmpty();
    }

    @Test
    void liveControllerMappingsRequireNativeBindingsOrExactAuthenticationProtocols() {
        assertNativeControllerBindings();
        var seen=new java.util.HashSet<RuntimeKey>();
        for(var endpoint:loadEnabledEndpoints())assertThat(seen.add(new RuntimeKey(endpoint.scopeKey(),normalizeMethod(endpoint.method()),normalizeTemplate(endpoint.uri()))))
            .as("Independently governed API carriers cannot have ambiguous enabled runtime identities").isTrue();
    }

    private void assertNativeControllerBindings() {
        // api_endpoint is a separately governed carrier; it is no longer a fallback runtime PEP.
        // Independent live MVC declarations must match persisted deployment bindings or an exact authentication protocol.
        for(var mapping:requestMappingHandlerMapping.getHandlerMethods().entrySet()) {
            var handler=mapping.getValue();
            if(!handler.getBeanType().getName().startsWith("com.tiny.platform.")||handler.getBeanType().getName().endsWith("ProcessDisabledFallbackController"))continue;
            assertThat(mapping.getKey().getMethodsCondition().getMethods()).as("Explicit HTTP methods required").isNotEmpty();
            for(var method:mapping.getKey().getMethodsCondition().getMethods())for(var path:mapping.getKey().getPatternValues()) {
                var request=new MockHttpServletRequest(method.name(),materializeControllerPath(path));request.setServletPath(request.getRequestURI());
                var persisted=persistedMatches(request);
                assertThat(persisted.size()).as("Independent MVC binding uniqueness: %s %s",method,path).isLessThanOrEqualTo(1);
                boolean nativeBound=!persisted.isEmpty();
                if(nativeBound) {
                    assertThat(expectedBindings.registeredBindingIds(request)).as("Persisted route must resolve through current deployment manager: %s %s",method,path).hasSize(1);
                    assertThat(exactRuntimeBindingsByScope(request).values().stream().anyMatch(java.util.Objects::nonNull)).isTrue();
                    verifyActualHttpAdmission(request);
                }
                assertThat(nativeBound||com.tiny.platform.core.oauth.config.DefaultSecurityConfig.classifyAuthenticationProtocol(request).isPresent())
                    .as("Live MVC business route requires native exact scope binding: %s %s",method,path).isTrue();
            }
        }
        assertThat(admissionMismatches).as("Independent persisted scope vs actual SecurityFilterChain").isEmpty();
    }


    /** Exact runtime scope admission, never infer PLATFORM from a default TENANT resolver. */
    private Map<String,Object> verifyCarrierOwnership() {
        var result=new LinkedHashMap<String,Object>();
        var previous=org.springframework.security.core.context.SecurityContextHolder.getContext();
        try {
            org.springframework.security.core.context.SecurityContextHolder.setContext(org.springframework.security.core.context.SecurityContextHolder.createEmptyContext());
            for(String scope:List.of("TENANT","PLATFORM")) {
                Long tenant=scope.equals("TENANT")?21L:null;
                com.tiny.platform.core.oauth.tenant.TenantContext.clear();
                com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeType(scope);
                com.tiny.platform.core.oauth.tenant.TenantContext.setActiveTenantId(tenant);
                com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeId(tenant);
                    var now=java.time.Instant.now();
                    var realm=new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Realm(
                        com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Kind.valueOf(scope),tenant);
                    var proof=new com.tiny.platform.identityaccess.application.model.CredentialRealmProof(7L,1L,1L,realm,"FACTOR_PASSWORD",now,
                        new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.VerificationOrigin("1",java.time.Instant.EPOCH,scope,tenant,tenant,"1",java.time.Instant.EPOCH));
                    var version=com.tiny.platform.identityaccess.domain.security.TokenSecurityStates.effective(7L,tenant,scope,tenant,1L,1L,
                        java.time.LocalDateTime.ofInstant(java.time.Instant.EPOCH,java.time.ZoneOffset.UTC),
                        java.time.LocalDateTime.ofInstant(java.time.Instant.EPOCH,java.time.ZoneOffset.UTC)).tokenSecurityVersion();
                    try(var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(
                        new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(7L,tenant,scope,tenant,version,java.time.Instant.EPOCH,
                            now.plusSeconds(60),now.plusSeconds(60),List.of(proof),com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST))) {
                        var actor=inventoryActor(tenant);
                        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(actor);
                        result.put(scope,com.tiny.platform.boot.pbac.ActualCarrierOwnershipAssertions.verify(applicationContext));
                    }
            }
            return result;
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.setContext(previous);
            com.tiny.platform.core.oauth.tenant.TenantContext.clear();
        }
    }

    private Map<String,Object> exactRuntimeBindingsByScope(MockHttpServletRequest request) {
        var result=new LinkedHashMap<String,Object>();
        var expected=expectedBindings;
        boolean registered=expected.registeredBindingIds(request).size()==1;
        try {
            for(String scope:List.of("TENANT","PLATFORM")) {
                Long tenant=scope.equals("TENANT")?21L:null;
                com.tiny.platform.core.oauth.tenant.TenantContext.clear();
                com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeType(scope);
                com.tiny.platform.core.oauth.tenant.TenantContext.setActiveTenantId(tenant);
                com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeId(tenant);
                var resolutions=expected.bindings().stream().flatMap(candidate->candidate.resolveBinding(request).stream()).toList();
                Object binding=null;
                if(resolutions.size()==1) {
                    var now=java.time.Instant.now();
                    var realm=new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Realm(
                        com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Kind.valueOf(scope),tenant);
                    var proof=new com.tiny.platform.identityaccess.application.model.CredentialRealmProof(7L,1L,1L,realm,"FACTOR_PASSWORD",now,
                        new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.VerificationOrigin("1",java.time.Instant.EPOCH,scope,tenant,tenant,"1",java.time.Instant.EPOCH));
                    var version=com.tiny.platform.identityaccess.domain.security.TokenSecurityStates.effective(7L,tenant,scope,tenant,1L,1L,
                        java.time.LocalDateTime.ofInstant(java.time.Instant.EPOCH,java.time.ZoneOffset.UTC),
                        java.time.LocalDateTime.ofInstant(java.time.Instant.EPOCH,java.time.ZoneOffset.UTC)).tokenSecurityVersion();
                    try(var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(
                        new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(7L,tenant,scope,tenant,version,java.time.Instant.EPOCH,
                            now.plusSeconds(60),now.plusSeconds(60),List.of(proof),com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST))) {
                        var actor=inventoryActor(tenant);
                        var admitted=expected.authorize(()->actor,new org.springframework.security.web.access.intercept.RequestAuthorizationContext(request));
                        if(admitted!=null&&admitted.isGranted()) {
                            var resolution=resolutions.getFirst();
                            var points=resolution.invocation()==null?resolution.commandInvocations():List.of(resolution.invocation());
                            binding=Map.of("scopeType",scope,"executions",points.stream().map(point->{
                                var operation=pbacRegistry.requireExecutionPoint(point.executionPoint());
                                return Map.of("action",operation.action(),"executionPoint",point.executionPoint(),"resourceType",operation.resourceType());
                            }).toList(),"evidenceLevel","RUNTIME_RESOLVER_AND_AUTHENTICATED_SCOPE_ADMISSION_NOT_FINAL_BUSINESS_PEP");
                        }
                    }
                }
                result.put(scope,binding);
            }
            if(registered)
                assertThat(result.values().stream().anyMatch(java.util.Objects::nonNull))
                    .as("At least one positive exact scope admission required for %s %s",request.getMethod(),request.getRequestURI()).isTrue();
            return result;
        } finally {com.tiny.platform.core.oauth.tenant.TenantContext.clear();}
    }
    private static org.springframework.security.core.Authentication inventoryActor(Long tenant) {
        var user=new com.tiny.platform.core.oauth.model.SecurityUser(7L,tenant,"inventory_7","",List.of(),true,true,true,true);
        return org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(user,null,List.of());
    }

    /** Exercise the actual configured AuthorizationFilter, not just a metadata resolver or a standalone manager. */
    private void verifyActualHttpAdmission(MockHttpServletRequest request) {
        var chain=securityFilterChains.stream().filter(candidate->candidate.matches(request)).findFirst().orElseThrow();
        var authorization=chain.getFilters().stream().filter(org.springframework.security.web.access.intercept.AuthorizationFilter.class::isInstance)
            .map(org.springframework.security.web.access.intercept.AuthorizationFilter.class::cast).findFirst().orElseThrow();
        var expected=expectedBindings;
        assertThat(expected.registeredBindingIds(request)).as("Admission expectation required").hasSize(1);
        try {
            for(String scope:java.util.List.of("PLATFORM","TENANT","MISMATCH","NONE"))for(boolean authenticated:java.util.List.of(true,false)) {
                com.tiny.platform.core.oauth.tenant.TenantContext.clear();
                if(!scope.equals("NONE")) {
                    com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeType(scope.equals("PLATFORM")?"PLATFORM":"TENANT");
                    com.tiny.platform.core.oauth.tenant.TenantContext.setActiveTenantId(scope.equals("PLATFORM")?null:21L);
                    com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeId(scope.equals("PLATFORM")?null:scope.equals("MISMATCH")?22L:21L);
                }
                org.springframework.security.core.Authentication actor=authenticated?inventoryActor(scope.equals("PLATFORM")?null:21L):null;
                var now=java.time.Instant.now();
                String stampScope=scope.equals("PLATFORM")?"PLATFORM":"TENANT";
                Long stampTenant=stampScope.equals("PLATFORM")?null:21L;
                var realm=new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Realm(
                    com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Kind.valueOf(stampScope),stampTenant);
                var proof=new com.tiny.platform.identityaccess.application.model.CredentialRealmProof(7L,1L,1L,realm,"FACTOR_PASSWORD",now,
                    new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.VerificationOrigin("1",java.time.Instant.EPOCH,stampScope,stampTenant,stampTenant,"1",java.time.Instant.EPOCH));
                try(var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(
                    new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(7L,stampTenant,stampScope,stampTenant,com.tiny.platform.identityaccess.domain.security.TokenSecurityStates.effective(7L,stampTenant,stampScope,stampTenant,1L,1L,java.time.LocalDateTime.ofInstant(java.time.Instant.EPOCH,java.time.ZoneOffset.UTC),java.time.LocalDateTime.ofInstant(java.time.Instant.EPOCH,java.time.ZoneOffset.UTC)).tokenSecurityVersion(),java.time.Instant.EPOCH,
                        now.plusSeconds(60),now.plusSeconds(60),java.util.List.of(proof),com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST))) {
                boolean wanted=expectedAdmission(request,scope,authenticated);
                var actual=authorization.getAuthorizationManager().authorize(()->actor,request);
                if((actual!=null&&actual.isGranted())!=wanted)admissionMismatches.add(request.getMethod()+" "+request.getRequestURI()+" scope="+scope+" authenticated="+authenticated+" expected="+wanted);
                }
            }
        } finally {com.tiny.platform.core.oauth.tenant.TenantContext.clear();}
    }

    private List<EndpointRow> loadEnabledEndpoints() {
        return jdbcTemplate.query(
            """
            SELECT endpoint_entry.id,
                   endpoint_entry.tenant_id,
                   endpoint_entry.resource_level,
                   endpoint_entry.method,
                   endpoint_entry.uri,
                   endpoint_entry.required_permission_id,
                   (SELECT COUNT(*)
                      FROM api_endpoint_permission_requirement requirement_entry
                     WHERE requirement_entry.api_endpoint_id = endpoint_entry.id) AS requirement_count
              FROM api_endpoint endpoint_entry
             WHERE endpoint_entry.enabled = 1
            """,
            (resultSet, rowNum) -> new EndpointRow(
                resultSet.getLong("id"),
                nullableLong(resultSet, "tenant_id"),
                resultSet.getString("resource_level"),
                resultSet.getString("method"),
                resultSet.getString("uri"),
                nullableLong(resultSet, "required_permission_id"),
                resultSet.getInt("requirement_count")
            )
        );
    }

    private static Long nullableLong(java.sql.ResultSet resultSet, String column) throws java.sql.SQLException {
        long value = resultSet.getLong(column);
        return resultSet.wasNull() ? null : value;
    }

    private static String materializeControllerPath(String path) {
        String normalized = normalizePath(path);
        List<String> concreteSegments = new ArrayList<>();
        for (String segment : splitSegments(normalized)) {
            if (PLACEHOLDER_SEGMENT.matcher(segment).matches()) {
                boolean uuid = normalized.startsWith("/platform/policies/proposals/")
                    || normalized.startsWith("/platform/workload-sources/proposals/")
                    || segment.equals("{enrollmentId}") || segment.equals("{jobId}") || segment.equals("{commandId}")
                    || normalized.startsWith("/export/task/");
                concreteSegments.add(uuid ? "00000000-0000-0000-0000-000000000001"
                    : segment.startsWith("{verb") ? "create" : "1");
            } else if ("**".equals(segment) || "*".equals(segment)) {
                concreteSegments.add("probe");
            } else {
                concreteSegments.add(segment);
            }
        }
        return "/" + String.join("/", concreteSegments);
    }

    private static String normalizeTemplate(String path) {
        String normalized = normalizePath(path);
        List<String> normalizedSegments = new ArrayList<>();
        for (String segment : splitSegments(normalized)) {
            normalizedSegments.add(PLACEHOLDER_SEGMENT.matcher(segment).matches() ? "{}" : segment);
        }
        return "/" + String.join("/", normalizedSegments);
    }

    private static String normalizePath(String path) {
        if (path == null) {
            return "/";
        }
        String normalized = path.trim();
        int queryIndex = normalized.indexOf('?');
        if (queryIndex >= 0) {
            normalized = normalized.substring(0, queryIndex);
        }
        int fragmentIndex = normalized.indexOf('#');
        if (fragmentIndex >= 0) {
            normalized = normalized.substring(0, fragmentIndex);
        }
        if (!normalized.startsWith("/")) {
            normalized = "/" + normalized;
        }
        if (normalized.length() > 1 && normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private static List<String> splitSegments(String path) {
        if ("/".equals(path)) {
            return List.of();
        }
        return List.of(path.substring(1).split("/", -1));
    }

    private static String normalizeMethod(String method) {
        return method == null ? "" : method.trim().toUpperCase(Locale.ROOT);
    }

    private record MappingKey(String method, String template) {
        @Override
        public String toString() {
            return method + " " + template;
        }
    }

    private record RuntimeKey(String scope, String method, String template) {
        @Override
        public String toString() {
            return scope + " " + method + " " + template;
        }
    }

    private record EndpointRow(Long id,
                               Long tenantId,
                               String resourceLevel,
                               String method,
                               String uri,
                               Long requiredPermissionId,
                               int requirementCount) {
        private String scopeKey() {
            return (resourceLevel == null ? "UNKNOWN" : resourceLevel.trim().toUpperCase(Locale.ROOT))
                + ":" + (tenantId == null ? "PLATFORM" : tenantId);
        }
    }
}
