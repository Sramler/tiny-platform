package com.tiny.platform.infrastructure.auth.resource.pbac;

import java.util.*;
import com.tiny.platform.accesscontrol.adapter.web.dto.ApiDependencies;
import com.tiny.platform.accesscontrol.adapter.web.dto.HttpResourceView;
import com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.AuthorizationRelation;
import com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.Purpose;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ApiDependencyValidationTest {
    @Test void referencedExecutionIsAdvertisedOnReadAndCannotBeAddedToTheSource() {
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(contains("FROM ui_action_function_reference"), eq(Integer.class), eq(7L), eq(3L)))
            .thenReturn(List.of(1));
        var validation = new ApiDependencyValidation(jdbc, mock(CarrierHttpBindingOwnership.class), mock(OperationRegistry.class));
        var empty = new ApiDependencyStore.State("0", false, List.of(), List.of());
        var owner = ApiDependencyStore.Owner.UI_ACTION;
        assertTrue(validation.view(owner, 7L, 3L, empty, List.of()).executionProvidedByReference());
        assertFalse(validation.view(owner, 8L, 3L, empty, List.of()).executionProvidedByReference());
        assertFalse(validation.view(ApiDependencyStore.Owner.MENU, 7L, 3L, empty, List.of()).executionProvidedByReference());
        var execute = new ApiDependencies.Link(11L, Purpose.EXECUTE, AuthorizationRelation.CURRENT_ACTION, "sample:role:submit");
        var command = new ApiDependencies.Change("0", true, List.of(execute));
        var refusal = assertThrows(ResponseStatusException.class,
            () -> validation.validateChange(owner, 7L, 3L, command, empty, List.of()));
        assertEquals(409, refusal.getStatusCode().value());
        assertDoesNotThrow(() -> validation.validateChange(owner, 7L, 3L,
            new ApiDependencies.Change("0", true, List.of()), empty, List.of()));
    }
    @Test void resolvesOnlyTheActualCurrentScopeVariant() {
        var view=view(List.of(variant("one","PLATFORM_OR_TENANT","tenant:update","platform:update")));
        assertEquals("platform:update",ApiDependencyValidation.actual(view,"PLATFORM").action());
        assertEquals("tenant:update",ApiDependencyValidation.actual(view,"TENANT").action());
        assertNull(ApiDependencyValidation.actual(view(List.of(variant("one","TENANT","tenant:update",null))),"PLATFORM"));
    }
    @Test void sameActionAcrossMultipleBindingsStillCannotProveUniqueExecution() {
        var view=view(List.of(variant("one","PLATFORM",null,"order:update"),variant("two","PLATFORM",null,"order:update")));
        assertNull(ApiDependencyValidation.actual(view,"PLATFORM"));
        assertNull(ApiDependencyValidation.actual(HttpResourceView.unavailable("AMBIGUOUS"),"PLATFORM"));
        assertNull(ApiDependencyValidation.actual(view(List.of(variant("one","PLATFORM",null,null))),"PLATFORM"));
    }
    @Test void sharedEndpointRequiresExactCurrentScopeCommandAndNeverFallsBackToPause() {
        var commands=List.of(
            new HttpResourceView.ExecutionCommand("PAUSE",operation("tenant.pause","tenant:pause"),operation("platform.pause","platform:pause")),
            new HttpResourceView.ExecutionCommand("RESUME",operation("tenant.resume","tenant:resume"),operation("platform.resume","platform:resume")));
        var variant=new HttpResourceView.Variant("control","POST","/controls/{id}","PLATFORM_OR_TENANT","tenant.pause","platform.pause","{id}","FINAL_PEP",
            operation("tenant.pause","tenant:pause"),operation("platform.pause","platform:pause"),commands);
        var view=view(List.of(variant));
        assertNull(ApiDependencyValidation.actual(view,"PLATFORM"),"No command selection may imply pause");
        assertEquals("platform:resume",ApiDependencyValidation.actual(view,"PLATFORM","platform.resume").action());
        assertNull(ApiDependencyValidation.actual(view,"PLATFORM","tenant.resume"),"The other scope must not become an alias");
        assertNull(ApiDependencyValidation.actual(view,"PLATFORM","retired.command"));
    }
    @Test void explicitExecutionPointMustMatchEvenForSingleActionEndpoints() {
        var view=view(List.of(variant("one","PLATFORM_OR_TENANT","tenant:update","platform:update")));
        assertEquals("platform:update",ApiDependencyValidation.actual(view,"PLATFORM","platform.point").action());
        assertNull(ApiDependencyValidation.actual(view,"PLATFORM","tenant.point"));
    }
    private static HttpResourceView view(List<HttpResourceView.Variant> variants) {
        return new HttpResourceView("REGISTERED",null,null,null,null,null,null,true,variants);
    }
    private static HttpResourceView.Variant variant(String id,String scope,String tenant,String platform) {
        return new HttpResourceView.Variant(id,"GET","/orders/{id}",scope,"tenant.point","platform.point","id","SCOPE_ONLY",operation("tenant.point",tenant),operation("platform.point",platform));
    }
    private static HttpResourceView.OperationAttributes operation(String point,String action) {
        return action==null?HttpResourceView.OperationAttributes.unavailable("NOT_APPLICABLE",point):new HttpResourceView.OperationAttributes("REGISTERED",point,action,"order",List.of(),"DIRECT_ENTRY_ONLY");
    }
}
