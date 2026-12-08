package com.tiny.platform.boot;


import com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager;
import com.tiny.platform.accesscontrol.adapter.web.dto.HttpResourceView;
import com.tiny.platform.accesscontrol.domain.pbac.OperationContracts;
import com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import static com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.Scope.PLATFORM;
import static org.junit.jupiter.api.Assertions.*;

class CodeOwnedCarrierHttpBindingOwnershipTest {
    private GenericApplicationContext context;
    private DefaultListableBeanFactory factory;
    static class Controller {
        @GetMapping("/carrier-probe/1") public void probe() { }
        @GetMapping("/carrier-probe/{accountId}") public void account(@org.springframework.web.bind.annotation.PathVariable("accountId") long accountId) { }
    }

    static class BranchController {
        public void branch(@org.springframework.web.bind.annotation.PathVariable("operation") String operation) {}
        public void literal() {}
    }

    @BeforeEach void setup() throws Exception {
        TenantContext.setActiveScopeType("PLATFORM");
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated("actor", null, List.of()));
        context = new GenericApplicationContext();
        context.refresh();
        var mapping = new RequestMappingHandlerMapping();
        mapping.setApplicationContext(context);
        mapping.afterPropertiesSet();
        mapping.registerMapping(RequestMappingInfo.paths("/carrier-probe/1").methods(RequestMethod.GET).build(),
                new Controller(), Controller.class.getMethod("probe"));
        factory = new DefaultListableBeanFactory();
        factory.registerSingleton("mapping", mapping);
    }

    @AfterEach void cleanup() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
        context.close();
    }

    @Test void internalDeclarationAmbiguityIsAccessDeniedNotServerError() {
        var catalog = TinyAuthorizationManager.fromRoutes(overlap("probe", "probe"), java.time.Clock.systemUTC());
        assertThrows(AccessDeniedException.class, () -> require(catalog, "PLATFORM"));
    }

    @Test void crossModuleAmbiguityCannotSelectAnAllowingDelegate() {
        var catalog = TinyAuthorizationManager.fromRoutes(overlap("first", "second"), java.time.Clock.systemUTC());
        assertThrows(AccessDeniedException.class, () -> require(catalog, "PLATFORM"));
    }

    @Test void actualControllerWithoutBusinessBindingRemainsDenied() {
        var unrelated = new TinyAuthorizationManager.Route("other", "GET", "/other", java.util.Map.of(), "other.read", "other.read", "one", PLATFORM, TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY);
        assertThrows(AccessDeniedException.class, () -> require(TinyAuthorizationManager.fromRoutes(List.of(unrelated), java.time.Clock.systemUTC()), "PLATFORM"));
    }

    @Test void uniqueBindingRequiresMatchingCurrentScope() {
        var catalog = operationCatalog(operationRoute("probe.read", "probe.read", PLATFORM));
        assertDoesNotThrow(() -> require(catalog, "PLATFORM"));
        assertThrows(AccessDeniedException.class, () -> require(catalog, "TENANT"));
    }

    @Test void attributeProjectionDoesNotRequireOrClaimAuthorization() {
        var route = new TinyAuthorizationManager.Route("probe", "GET", "/carrier-probe/1", java.util.Map.of(), "probe.read", "probe.read", "one", PLATFORM, TinyAuthorizationManager.AuthenticationCheck.FINAL_PEP);
        var catalog = operationCatalog(route);
        var ownership = new CodeOwnedCarrierHttpBindingOwnership(factory.getBeanProvider(RequestMappingHandlerMapping.class), catalog, com.tiny.platform.testsupport.OperationConfigurationFixture::load);
        SecurityContextHolder.clearContext();
        var result = ownership.describe("GET", "/carrier-probe/1", "PLATFORM");
        assertEquals("REGISTERED", result.status());
        assertEquals("probe", result.bindingId());
        assertTrue(result.attributesAvailable());
        assertFalse(catalog.authorize(() -> null, new org.springframework.security.web.access.intercept.RequestAuthorizationContext(new org.springframework.mock.web.MockHttpServletRequest("GET", "/carrier-probe/1"))).isGranted());
        assertEquals("UNREGISTERED", ownership.describe("POST", "/carrier-probe/1", "PLATFORM").status());
    }

    @Test void attributeProjectionPreservesCrossModuleAmbiguity() {
        var catalog = TinyAuthorizationManager.fromRoutes(overlap("first", "second"), java.time.Clock.systemUTC());
        var ownership = new CodeOwnedCarrierHttpBindingOwnership(factory.getBeanProvider(RequestMappingHandlerMapping.class), catalog, com.tiny.platform.testsupport.OperationConfigurationFixture::load);
        assertEquals("AMBIGUOUS", ownership.describe("GET", "/carrier-probe/1", "PLATFORM").status());
    }

    private List<TinyAuthorizationManager.Route> overlap(String first, String second) {
        return List.of(
            new TinyAuthorizationManager.Route(first, "GET", "/carrier-probe/{id}", java.util.Map.of("id", TinyAuthorizationManager.VariableType.POSITIVE_LONG), "probe.read", "probe.read", "{id}", PLATFORM, TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY),
            new TinyAuthorizationManager.Route(second, "GET", "/carrier-probe/1", java.util.Map.of(), "probe.other", "probe.other", "one", PLATFORM, TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY));
    }

    @Test void structuredAttributesMatchRenamedVariablesAndRequireActualController() throws Exception {
        var mapping = factory.getBean(RequestMappingHandlerMapping.class);
        mapping.registerMapping(RequestMappingInfo.paths("/carrier-probe/{accountId}").methods(RequestMethod.GET).build(),
                new Controller(), Controller.class.getMethod("account", long.class));
        var route = new com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.Route("probe", "GET", "/carrier-probe/{id}",
                java.util.Map.of("id", com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.VariableType.POSITIVE_LONG),
                "probe.read", "probe.read", "{id}", PLATFORM,
                com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.AuthenticationCheck.FINAL_PEP);
        var declarations = new com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.Binding(List.of(route));
        var catalog = operationCatalog(route);
        var ownership = new CodeOwnedCarrierHttpBindingOwnership(factory.getBeanProvider(RequestMappingHandlerMapping.class), catalog, com.tiny.platform.testsupport.OperationConfigurationFixture::load);
        var result = ownership.describe("GET", "/carrier-probe/{accountId}", "PLATFORM");
        assertEquals("REGISTERED", result.status());assertTrue(result.attributesAvailable());
        assertEquals("{id}", result.resourceExpression());assertEquals("FINAL_PEP", result.credentialAdmission());
        assertEquals("UNREGISTERED", ownership.describe("GET", "/carrier-probe/{missing}", "PLATFORM").status());
    }

    @Test void controllerBranchesAreVariantsAndLiteralShadowIsExcluded() throws Exception {
        var mapping=factory.getBean(RequestMappingHandlerMapping.class);var controller=new BranchController();
        mapping.registerMapping(RequestMappingInfo.paths("/branch/{operation}").methods(RequestMethod.POST).build(),controller,BranchController.class.getMethod("branch",String.class));
        mapping.registerMapping(RequestMappingInfo.paths("/branch/shadow").methods(RequestMethod.POST).build(),controller,BranchController.class.getMethod("literal"));
        var routes=java.util.stream.Stream.of("preview","execute","shadow").map(operation->new com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.Route("branch", "POST", "/branch/"+operation, java.util.Map.of(), "branch."+operation, "branch."+operation, "query", PLATFORM, com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.AuthenticationCheck.FINAL_PEP)).toList();
        var declarations=new com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.Binding(routes);
        var catalog=TinyAuthorizationManager.fromRoutes(routes, java.time.Clock.systemUTC());
        var ownership=new CodeOwnedCarrierHttpBindingOwnership(factory.getBeanProvider(RequestMappingHandlerMapping.class),catalog,com.tiny.platform.testsupport.OperationConfigurationFixture::load);
        var result=ownership.describe("POST","/branch/{operation}","PLATFORM");
        assertEquals("REGISTERED",result.status());assertTrue(result.attributesAvailable());assertEquals(2,result.variants().size());
        assertEquals(List.of("/branch/preview","/branch/execute"),result.variants().stream().map(v->v.template()).toList());
        assertNull(result.platformExecutionPoint());
    }

    @Test void operationProjectionUsesCanonicalSchemaAndDoesNotInvokeAuthorization() {
        var route = operationRoute("permission.detail", "permission.detail", TinyAuthorizationManager.Scope.PLATFORM_OR_TENANT);
        var catalog = operationCatalog(route);
        SecurityContextHolder.clearContext();
        var registry = com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        var ownership = new CodeOwnedCarrierHttpBindingOwnership(factory.getBeanProvider(RequestMappingHandlerMapping.class), catalog, () -> registry);
        var variant = ownership.describe("GET", "/carrier-probe/1", "PLATFORM").variants().getFirst();
        assertEquals("REGISTERED", variant.platformOperation().status());
        assertEquals("access:permission:view", variant.platformOperation().action());
        assertEquals("permission", variant.platformOperation().resourceType());
        assertEquals(variant.tenantOperation(), variant.platformOperation());
        assertTrue(variant.platformOperation().attributes().contains(new HttpResourceView.Attribute("RESOURCE", "permissionEnabled", "FLAG")));
        assertTrue(variant.platformOperation().attributes().contains(new HttpResourceView.Attribute("RESOURCE", "permissionId", "TEXT")));
        assertEquals(registry.requireExecutionPoint("permission.detail").attributeSchema().attributes().size(), variant.platformOperation().attributes().size());
        assertEquals("DIRECT_ENTRY_ONLY", variant.platformOperation().coverage());
        assertThrows(UnsupportedOperationException.class, () -> variant.platformOperation().attributes().clear());
    }

    @Test void unknownDirectEntryDoesNotInventBusinessOperationOrReuseOtherScope() {
        var route = operationRoute("permission.detail", "composite.dynamic.preview", TinyAuthorizationManager.Scope.PLATFORM_OR_TENANT);
        var ownership = new CodeOwnedCarrierHttpBindingOwnership(factory.getBeanProvider(RequestMappingHandlerMapping.class), operationCatalog(route), com.tiny.platform.testsupport.OperationConfigurationFixture::load);
        var variant = ownership.describe("GET", "/carrier-probe/1", "PLATFORM").variants().getFirst();
        assertEquals("REGISTERED", variant.tenantOperation().status());
        assertEquals("UNREGISTERED", variant.platformOperation().status());
        assertNull(variant.platformOperation().action());
        assertNull(variant.platformOperation().resourceType());
        assertTrue(variant.platformOperation().attributes().isEmpty());
        assertTrue(variant.platformOperation().workloadDependencies().isEmpty());
    }

    @Test void generationWorkloadIsProjectedOnlyForTheCommitEntryOfTheReadableCarrierScope() {
        var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        for(String stage:List.of("commit","prepare","status")){
            String tenantPoint="demo.usage.native.tenant.generate."+stage;
            String platformPoint="demo.usage.native.platform.generate."+stage;
            var route=operationRoute(tenantPoint,platformPoint,TinyAuthorizationManager.Scope.PLATFORM_OR_TENANT);
            var ownership=new CodeOwnedCarrierHttpBindingOwnership(factory.getBeanProvider(RequestMappingHandlerMapping.class),operationCatalog(route),()->registry);
            for(String scope:List.of("PLATFORM","TENANT")){
                var variant=ownership.describe("GET","/carrier-probe/1",scope).variants().getFirst();
                var operation=variant.operations(scope).getFirst();
                var dependencies=operation.workloadDependencies();
                assertEquals("REGISTERED",operation.status());
                assertTrue(variant.operations(scope.equals("PLATFORM")?"TENANT":"PLATFORM").getFirst().workloadDependencies().isEmpty());
                if(stage.equals("commit")){
                    assertEquals(1,dependencies.size());
                    var dependency=dependencies.getFirst();
                    assertEquals(operation.executionPoint(),dependency.executionPoint());
                    assertEquals("demo-generator",dependency.workloadCode());
                    assertEquals("测试数据生成服务",dependency.displayName());
                    assertEquals("SUBMIT",dependency.phase().name());
                }else assertTrue(dependencies.isEmpty());
            }
        }
    }
    @Test void sharedCommandProjectionNeverAdvertisesTheLegacyParentPointAsItsSingleAction() {
        var route=new TinyAuthorizationManager.Route("commands","GET","/carrier-probe/1",java.util.Map.of(),
            "unused.parent","unused.parent","query",PLATFORM,TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY,List.of(
                new TinyAuthorizationManager.ExecutionCommand("PAUSE","not.applicable","control.pause"),
                new TinyAuthorizationManager.ExecutionCommand("RESUME","not.applicable","control.resume")));
        var registry=new OperationRegistry(List.of(
            new OperationRegistry.Operation("test:control:pause","control",java.util.Set.of("control.pause"),new AttributeSchema(java.util.Map.of())),
            new OperationRegistry.Operation("test:control:resume","control",java.util.Set.of("control.resume"),new AttributeSchema(java.util.Map.of()))));
        var ownership=new CodeOwnedCarrierHttpBindingOwnership(factory.getBeanProvider(RequestMappingHandlerMapping.class),operationCatalog(route),()->registry);
        var view=ownership.describe("GET","/carrier-probe/1","PLATFORM");
        assertEquals("REGISTERED",view.status());assertNull(view.platformExecutionPoint());
        var variant=view.variants().getFirst();assertNull(variant.platformOperation());assertNull(variant.tenantOperation());
        assertEquals(List.of("test:control:pause","test:control:resume"),variant.operations("PLATFORM").stream().map(HttpResourceView.OperationAttributes::action).toList());
        assertTrue(variant.operations("TENANT").isEmpty());
    }

    @Test void platformOnlyRouteDoesNotAdvertiseTenantCapability() {
        var route = operationRoute("permission.detail", "permission.detail", PLATFORM);
        var ownership = new CodeOwnedCarrierHttpBindingOwnership(factory.getBeanProvider(RequestMappingHandlerMapping.class), operationCatalog(route), com.tiny.platform.testsupport.OperationConfigurationFixture::load);
        var variant = ownership.describe("GET", "/carrier-probe/1", "PLATFORM").variants().getFirst();
        assertEquals("NOT_APPLICABLE", variant.tenantOperation().status());
        assertNull(variant.tenantOperation().action());
        assertTrue(variant.tenantOperation().attributes().isEmpty());
        assertEquals("REGISTERED", variant.platformOperation().status());
    }

    @Test void finalRuntimeRegistryExtensionsAreProjectedWithoutSeparateDefinitions() {
        var field = new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "revision");
        var operation = new OperationRegistry.Operation("platform:projection:read", "projection-test", java.util.Set.of("projection.runtime.read"),
                new AttributeSchema(java.util.Map.of(field, AttributeSchema.Type.INTEGER)));
        var registry = com.tiny.platform.testsupport.OperationConfigurationFixture.compose(List.of(new OperationRegistry.Module("projection-extension", List.of(operation))));
        var route = operationRoute("projection.runtime.read", "projection.runtime.read", PLATFORM);
        var ownership = new CodeOwnedCarrierHttpBindingOwnership(factory.getBeanProvider(RequestMappingHandlerMapping.class), operationCatalog(route), () -> registry);
        var projected = ownership.describe("GET", "/carrier-probe/1", "PLATFORM").variants().getFirst().platformOperation();
        assertEquals(operation.action(), projected.action());
        assertEquals(operation.resourceType(), projected.resourceType());
        assertTrue(projected.attributes().contains(new HttpResourceView.Attribute("RESOURCE", "revision", "INTEGER")));
        assertEquals(registry.operations().size(), com.tiny.platform.testsupport.OperationConfigurationFixture.load().operations().size() + 1);
    }

    @Test void unavailableRuntimeRegistryCannotFallBackToStaticDeclarations() {
        var route = operationRoute("permission.detail", "permission.detail", PLATFORM);
        var unavailable = new IllegalStateException("runtime registry unavailable");
        var ownership = new CodeOwnedCarrierHttpBindingOwnership(
                factory.getBeanProvider(RequestMappingHandlerMapping.class), operationCatalog(route),
                () -> { throw unavailable; });
        assertSame(unavailable, assertThrows(IllegalStateException.class,
                () -> ownership.describe("GET", "/carrier-probe/1", "PLATFORM")));
    }

    @Test void samePathConditionalHandlersAreAmbiguousForProjectionAndMutation() throws Exception {
        var mapping = factory.getBean(RequestMappingHandlerMapping.class);
        mapping.registerMapping(RequestMappingInfo.paths("/carrier-probe/1").methods(RequestMethod.GET)
                        .params("mode=other").build(), new BranchController(), BranchController.class.getMethod("literal"));
        var ownership = new CodeOwnedCarrierHttpBindingOwnership(factory.getBeanProvider(RequestMappingHandlerMapping.class),
                operationCatalog(operationRoute("probe.read", "probe.read", PLATFORM)), com.tiny.platform.testsupport.OperationConfigurationFixture::load);
        assertEquals("AMBIGUOUS", ownership.describe("GET", "/carrier-probe/1", "PLATFORM").status());
        assertThrows(AccessDeniedException.class,
                () -> ownership.requireBusinessBinding("GET", "/carrier-probe/1", "PLATFORM"));
    }

    @Test void anUnknownRouteLoadsOneFreshCatalogPerInspection() {
        var reads = new AtomicInteger();
        var catalog = TinyAuthorizationManager.persistent(() -> {
            reads.incrementAndGet();
            return List.of(operationRoute("probe.read", "probe.read", PLATFORM));
        }, java.time.Clock.systemUTC());
        var owner = new CodeOwnedCarrierHttpBindingOwnership(factory.getBeanProvider(RequestMappingHandlerMapping.class),
                catalog, com.tiny.platform.testsupport.OperationConfigurationFixture::load);
        reads.set(0);
        assertEquals("UNREGISTERED", owner.describe("GET", "/missing", "PLATFORM").status());
        assertEquals(1, reads.get());
        assertThrows(AccessDeniedException.class, () -> owner.requireBusinessBinding("GET", "/missing", "PLATFORM"));
        assertEquals(2, reads.get());
    }

    @Test void ownershipResolutionDoesNotCacheRemovedMvcMappings() {
        var mapping = factory.getBean(RequestMappingHandlerMapping.class);
        var ownership = new CodeOwnedCarrierHttpBindingOwnership(factory.getBeanProvider(RequestMappingHandlerMapping.class),
                operationCatalog(operationRoute("probe.read", "probe.read", PLATFORM)), com.tiny.platform.testsupport.OperationConfigurationFixture::load);
        assertEquals("REGISTERED", ownership.describe("GET", "/carrier-probe/1", "PLATFORM").status());
        assertDoesNotThrow(() -> ownership.requireBusinessBinding("GET", "/carrier-probe/1", "PLATFORM"));
        mapping.getHandlerMethods().keySet().stream().toList().forEach(mapping::unregisterMapping);
        assertEquals("UNREGISTERED", ownership.describe("GET", "/carrier-probe/1", "PLATFORM").status());
        assertThrows(AccessDeniedException.class,
                () -> ownership.requireBusinessBinding("GET", "/carrier-probe/1", "PLATFORM"));
    }

    @Test void concreteCarrierResolvesItsConstrainedMvcOwnerWithoutPrefixFallback()throws Exception {
        var mapping=factory.getBean(RequestMappingHandlerMapping.class);var controller=new BranchController();
        mapping.registerMapping(RequestMappingInfo.paths("/branch/{operation:preview|execute}").methods(RequestMethod.POST).build(),controller,BranchController.class.getMethod("branch",String.class));
        var route=new TinyAuthorizationManager.Route("branch","POST","/branch/preview",java.util.Map.of(),"permission.detail","permission.detail","one",PLATFORM,TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY);
        var ownership=new CodeOwnedCarrierHttpBindingOwnership(factory.getBeanProvider(RequestMappingHandlerMapping.class),operationCatalog(route),com.tiny.platform.testsupport.OperationConfigurationFixture::load);
        assertEquals("REGISTERED",ownership.describe("POST","/branch/preview","PLATFORM").status());
        assertDoesNotThrow(()->ownership.requireBusinessBinding("POST","/branch/preview","PLATFORM"));
        assertEquals("UNREGISTERED",ownership.describe("POST","/branch/unknown","PLATFORM").status());
        assertThrows(AccessDeniedException.class,()->ownership.requireBusinessBinding("POST","/branch/unknown","PLATFORM"));
    }

    private TinyAuthorizationManager.Route operationRoute(String tenantPoint, String platformPoint, TinyAuthorizationManager.Scope scope) {
        return new TinyAuthorizationManager.Route("probe", "GET", "/carrier-probe/1", java.util.Map.of(), tenantPoint, platformPoint, "one", scope, TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY);
    }

    private TinyAuthorizationManager operationCatalog(TinyAuthorizationManager.Route route) {
        return TinyAuthorizationManager.fromRoutes(List.of(route), java.time.Clock.systemUTC());
    }

    private void require(TinyAuthorizationManager catalog, String scope) {
        new CodeOwnedCarrierHttpBindingOwnership(factory.getBeanProvider(RequestMappingHandlerMapping.class), catalog, com.tiny.platform.testsupport.OperationConfigurationFixture::load)
                .requireBusinessBinding("GET", "/carrier-probe/1", scope);
    }
}
