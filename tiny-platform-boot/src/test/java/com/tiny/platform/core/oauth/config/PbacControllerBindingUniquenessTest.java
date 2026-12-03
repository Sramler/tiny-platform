package com.tiny.platform.core.oauth.config;

import com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.stereotype.Controller;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.context.support.StaticWebApplicationContext;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;

/** Actual compiled controller mappings, without instantiating controllers or starting a database.
 * Detects overlapping module resolvers that first-match security registration used to conceal.
 * This is binding uniqueness evidence, not final object authorization or deployed MVC coverage. */
class PbacControllerBindingUniquenessTest {
    @Test
    void actualControllerRequestsHaveAtMostOneBindingAndStableInvocation() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Controller.class));
        var mapping = new MappingReader();
        mapping.setApplicationContext(new StaticWebApplicationContext());
        mapping.afterPropertiesSet();
        var catalog = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD;
        var failures = new ArrayList<String>();
        Set<String> checked = new TreeSet<>();
        Set<String> managed = new TreeSet<>();
        try {
            for (var candidate : scanner.findCandidateComponents("com.tiny.platform")) {
                String name = candidate.getBeanClassName();
                var resource = new ClassPathResource(name.replace('.', '/') + ".class");
                // The scan includes the test classpath; test-only probe controllers are not product declarations.
                if (resource.getURL().toString().contains("/test-classes/")) continue;
                Class<?> controller = Class.forName(name, false, getClass().getClassLoader());
                for (Method method : ReflectionUtils.getAllDeclaredMethods(controller)) {
                    RequestMappingInfo info = mapping.read(method, controller);
                    if (info == null) continue;
                    Set<RequestMethod> verbs = info.getMethodsCondition().getMethods();
                    if (verbs.isEmpty()) verbs = Set.of(RequestMethod.values());
                    for (String template : info.getPatternValues()) {
                        for (String sample : List.of("1", "00000000-0000-0000-0000-000000000001")) {
                            String path = materialize(template, sample);
                            for (RequestMethod verb : verbs) {
                                for (String scope : List.of("PLATFORM", "TENANT")) {
                                    String key = scope + " " + verb + " " + path;
                                    if (!checked.add(key)) continue;
                                    TenantContext.clear();
                                    TenantContext.setActiveScopeType(scope);
                                    TenantContext.setActiveTenantId(scope.equals("TENANT") ? 1L : null);
                                    TenantContext.setActiveScopeId(scope.equals("TENANT") ? 1L : null);
                                    var request = new MockHttpServletRequest(verb.name(), path);
                                    var matches = catalog.bindings().stream()
                                            .filter(binding -> binding.apply(request).isPresent()).toList();
                                    if (matches.size() > 1) {
                                        failures.add(key + " -> " + matches.stream().map(TinyAuthorizationManager.Binding::id).toList());
                                        continue;
                                    }
                                    if (matches.isEmpty()) continue; // Protocol or not-yet-managed controller: not a coverage assertion.
                                    managed.add(key);
                                    var invocation = catalog.resolve(request);
                                    request.setServletPath(path);
                                    assertThat(catalog.resolve(request)).as("Servlet path must preserve invocation for %s", key)
                                            .isEqualTo(invocation);
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            TenantContext.clear();
        }
        assertThat(checked.size()).as("Production controller scan must not silently become empty").isGreaterThan(100);
        assertThat(managed.size()).as("Managed controller sample coverage").isGreaterThan(100);
        assertThat(failures).as("Ambiguous code-owned bindings from real MVC declarations").isEmpty();
    }

    private static String materialize(String template, String sample) {
        return template.replaceAll("\\{[^/{}]+}", sample).replace("**", "probe").replace("*", "probe");
    }

    private static final class MappingReader extends RequestMappingHandlerMapping {
        RequestMappingInfo read(Method method, Class<?> controller) {
            return super.getMappingForMethod(method, controller);
        }
    }
}
