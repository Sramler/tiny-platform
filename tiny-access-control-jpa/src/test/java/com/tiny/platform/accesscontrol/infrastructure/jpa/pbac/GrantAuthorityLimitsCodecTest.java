package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class GrantAuthorityLimitsCodecTest {
    final GrantAuthorityLimitsCodec codec=new GrantAuthorityLimitsCodec();
    @Test void canonicalRoundtripAndEmptyBoundedAreExplicit(){
        assertEquals("{\"mode\":\"UNRESTRICTED\",\"limits\":[]}",codec.encode(GrantAuthorityLimits.unrestricted()));
        var empty=new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of());assertEquals(empty,codec.decode(codec.encode(empty)));
    }
    @Test void unknownDuplicateCoercedAndImplicitModesAreRejected(){
        for(String json:List.of("{}","{\"mode\":true,\"limits\":[]}","{\"mode\":\"BOUNDED\",\"mode\":\"UNRESTRICTED\",\"limits\":[]}","{\"mode\":\"UNRESTRICTED\",\"limits\":[],\"scope\":\"ALL\"}","{\"mode\":\"UNRESTRICTED\",\"limits\":[]} {}"))
            assertThrows(RuntimeException.class,()->codec.decode(json),json);
    }
    @Test void targetActionSchemaAndResourceMustAgree(){
        var attr=new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownerId");
        var registry=registry(attr);
        var limits=new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry("business:item:read","item",new PolicyModel.Equal(attr,new PolicyModel.Text("7")))));
        assertDoesNotThrow(()->codec.validate(codec.decode(codec.encode(limits)),registry));
        assertThrows(IllegalArgumentException.class,()->codec.validate(new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry("business:item:read","other",new PolicyModel.Constant(true)))),registry));
        var unknown=new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"missing"),new PolicyModel.Text("x"));
        assertThrows(IllegalArgumentException.class,()->codec.validate(new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry("business:item:read","item",unknown))),registry));
    }
    @Test void unavailableIssuerFactsRejectBeforeSavingAnUnusableCeiling(){
        var department=new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"departmentId");
        var registry=registry(department);
        var limits=new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry("business:item:read","item",new PolicyModel.Equal(department,new PolicyModel.Text("sales")))));
        assertTrue(assertThrows(IllegalArgumentException.class,()->codec.validate(limits,registry)).getMessage().contains("SUBJECT.id"));
    }
    static OperationRegistry registry(PolicyModel.Attribute attribute) {
        return new OperationRegistry(List.of(
            new OperationRegistry.Operation("business:item:read","item",Set.of("read"),new AttributeSchema(Map.of(attribute,AttributeSchema.Type.TEXT)),new FieldAccess.Capabilities(Set.of("name"),Set.of())),
            new OperationRegistry.Operation("access:grant-condition:write","permission-grant-condition",Set.of("role.grant-condition.write"),new AttributeSchema(Map.of()))));
    }
    @Test void fieldRulesRoundTripAndUnsupportedFieldsReject(){
        var fields=new FieldAccess.Rules(Set.of("name"),Set.of());
        var ceiling=new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry("business:item:read","item",new PolicyModel.Constant(true),fields)));
        assertEquals(ceiling,codec.decode(codec.encode(ceiling)));
        var registry=registry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownerId"));
        assertDoesNotThrow(()->codec.validate(ceiling,registry));
        var invalid=new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry("business:item:read","item",new PolicyModel.Constant(true),new FieldAccess.Rules(Set.of("secret"),Set.of()))));
        assertThrows(IllegalArgumentException.class,()->codec.validate(invalid,registry));
    }
}
