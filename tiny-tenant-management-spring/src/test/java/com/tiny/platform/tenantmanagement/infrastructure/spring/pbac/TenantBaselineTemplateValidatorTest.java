package com.tiny.platform.tenantmanagement.infrastructure.spring.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

class TenantBaselineTemplateValidatorTest {
    private final TenantBaselineTemplateValidator validator=new TenantBaselineTemplateValidator(registry(List.of(
        new OperationRegistry.Operation("sample:item:read","sample-item",Set.of("sample.read"),new AttributeSchema(Map.of())),governance())),new ObjectMapper());
    private OperationRegistry registry(List<OperationRegistry.Operation> operations){
        var all=new ArrayList<>(operations);
        if(all.stream().noneMatch(o->o.executionPoints().contains("role.grant-condition.write")))all.add(governance());
        return new OperationRegistry(all,"test",all.stream().map(OperationRegistry.Operation::action).collect(java.util.stream.Collectors.toSet()));
    }
    private OperationRegistry.Operation governance(){return new OperationRegistry.Operation("access:grant-condition:write","permission-grant-condition",Set.of("role.grant-condition.write"),new AttributeSchema(Map.of()));}
    @Test void templateFieldsRequireExplicitSupportedSelection(){
        var scoped=new TenantBaselineTemplateValidator(registry(List.of(
            new OperationRegistry.Operation("sample:item:read","sample-item",Set.of("sample.read"),new AttributeSchema(Map.of()),new FieldAccess.Capabilities(Set.of("name"),Set.of())),governance())),new ObjectMapper());
        assertThrows(IllegalArgumentException.class,()->scoped.validate("standard",baseline()));
        var payload=new HashMap<>(baseline());
        var grant=new HashMap<String,Object>(Map.of("action","sample:item:read","condition",Map.of("kind","constant","value",true),"fieldRules",Map.of("readable",List.of("name"),"writable",List.of())));
        payload.put("roles",List.of(Map.of("code","ROLE_TENANT_ADMIN","name","Administrator","description","","initialAdministrator",true,"grants",List.of(grant))));
        assertEquals(payload,scoped.validate("standard",payload));
        grant.put("fieldRules",Map.of("readable",List.of("secret"),"writable",List.of()));
        assertThrows(IllegalArgumentException.class,()->scoped.validate("standard",payload));
        grant.put("fieldRules",Map.of("readable",List.of("name"),"writable",List.of("name")));
        assertThrows(IllegalArgumentException.class,()->scoped.validate("standard",payload));
    }
    private Map<String,Object> baseline(){return Map.of("schemaVersion",1,"templateKind","TENANT_BASELINE","roles",List.of(
        Map.of("code","ROLE_TENANT_ADMIN","name","Administrator","description","","initialAdministrator",true,
            "grants",List.of(Map.of("action","sample:item:read","condition",Map.of("kind","constant","value",true))))),"carriers",List.of(),
        "policies",List.of(Map.of("id","item-read","action","sample:item:read","effect","ALLOW","condition",Map.of("kind","constant","value",true),"obligations",List.of())));}
    @Test void nativeGrantConditionIsPreservedWithoutCarrierInference(){
        var result=validator.validate("standard",baseline());assertEquals(baseline(),result);
    }
    @Test void carrierRequirementsDoNotPopulateAnExplicitlyEmptyRoleOrNavigation(){
        var payload=new HashMap<>(baseline());
        payload.put("roles",List.of(Map.of("code","ROLE_TENANT_ADMIN","name","Admin","description","",
            "initialAdministrator",true,"grants",List.of())));
        payload.put("carriers",List.of(Map.of("key","page","type","menu","parentKey","",
            "definition",Map.of("name","Page","path","/sample","enabled",true),
            "requirements",List.of(Map.of("group",0,"action","sample:item:read","negated",false),
                Map.of("group",1,"action","sample:item:read","negated",true)))));
        assertEquals(payload,validator.validate("standard",payload));
        var role=new HashMap<String,Object>((Map<String,Object>)((List<?>)payload.get("roles")).getFirst());
        role.put("navigation",List.of("page"));payload.put("roles",List.of(role));
        assertThrows(IllegalArgumentException.class,()->validator.validate("standard",payload),
            "Native templates have no implicit or unsupported navigation initialization contract");
    }
    @Test void inlineRecencyIsRejectedEvenWhenTheBusinessSchemaDeclaresIt() {
        var totp=new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency");
        var flexible=new TenantBaselineTemplateValidator(registry(List.of(new OperationRegistry.Operation(
            "sample:item:read","sample-item",Set.of("sample.read"),new AttributeSchema(Map.of(totp,AttributeSchema.Type.TEXT))))),new ObjectMapper());
        var payload=new HashMap<>(baseline());
        var condition=Map.of("kind","equal","attribute",Map.of("namespace","ENVIRONMENT","name","totpRecency"),"expected",Map.of("kind","text","value","RECENT"));
        payload.put("policies",List.of(Map.of("id","inline","action","sample:item:read","effect","ALLOW","condition",condition,"obligations",List.of())));
        var failure=assertThrows(IllegalArgumentException.class,()->flexible.validate("standard",payload));
        assertTrue(failure.getMessage().contains("resource security"));
    }
    @Test void legacyRelationAndUnknownActionCannotBecomeTemplateGrants(){
        var legacy=new HashMap<>(baseline());legacy.put("roleResources",List.of(1));
        assertThrows(IllegalArgumentException.class,()->validator.validate("standard",legacy));
        var unknown=new HashMap<>(baseline());unknown.put("roles",List.of(Map.of("code","ROLE_TENANT_ADMIN","name","Admin","description","","initialAdministrator",true,"grants",List.of(Map.of("action","sample:item:delete","condition",Map.of("kind","constant","value",true))))));
        assertThrows(IllegalArgumentException.class,()->validator.validate("standard",unknown));
    }
    @Test void RequirementNegationIsPreservedAndLeafCannotBecomeParent(){
        var payload=new HashMap<>(baseline());
        Map<String,Object> leaf=Map.of("key","view","type","ui_action","parentKey","","definition",Map.of("name","View","code","view","pagePath","/view","enabled",true),
            "requirements",List.of(Map.of("group",2,"action","sample:item:read","negated",true)));
        payload.put("carriers",List.of(leaf));assertEquals(payload,validator.validate("standard",payload));
        Map<String,Object> child=Map.of("key","child","type","menu","parentKey","view","definition",Map.of("name","Child","path","/child","enabled",true),"requirements",List.of());
        payload.put("carriers",List.of(leaf,child));assertThrows(IllegalArgumentException.class,()->validator.validate("standard",payload));
    }
    @Test void tenantPolicyMustBeExplicitAndUnsupportedObligationsAreRejected(){
        var missing=new HashMap<>(baseline());missing.remove("policies");
        assertThrows(IllegalArgumentException.class,()->validator.validate("standard",missing));
        var unsupported=new HashMap<>(baseline());unsupported.put("policies",List.of(Map.of("id","item-read","action","sample:item:read","effect","ALLOW","condition",Map.of("kind","constant","value",true),"obligations",List.of("unregistered"))));
        assertThrows(IllegalArgumentException.class,()->validator.validate("standard",unsupported));
    }
    @Test void grantAdministrationInNewTemplatesRequiresItsOwnExplicitCeiling(){
        String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("role.grant-condition.write")).action());
        var governed=new TenantBaselineTemplateValidator(registry(List.of(new OperationRegistry.Operation(action,"permission-grant-condition",Set.of("role.grant-condition.write"),new AttributeSchema(Map.of())))),new ObjectMapper());
        var payload=new HashMap<>(baseline());
        payload.put("policies",List.of(Map.of("id","governance","action",action,"effect","ALLOW","condition",Map.of("kind","constant","value",true),"obligations",List.of())));
        var grant=new HashMap<String,Object>(Map.of("action",action,"condition",Map.of("kind","constant","value",true)));
        payload.put("roles",List.of(Map.of("code","ROLE_TENANT_ADMIN","name","Admin","description","","initialAdministrator",true,"grants",List.of(grant))));
        assertThrows(IllegalArgumentException.class,()->governed.validate("standard",payload));
        grant.put("grantLimits",Map.of("mode","BOUNDED","limits",List.of()));
        assertDoesNotThrow(()->governed.validate("standard",payload));
    }
}
