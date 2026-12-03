package com.tiny.platform.accesscontrol.domain.pbac;

import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AttributeSchemaFieldProjectionTest {
    private PolicyModel.Attribute field(PolicyModel.Namespace namespace,String name) {
        return new PolicyModel.Attribute(namespace,name);
    }
    @Test void selectsOnlyOriginalNamespaceAndPrefixWithUnchangedTypes() {
        var schema=new AttributeSchema(Map.of(
            field(PolicyModel.Namespace.RESOURCE,"beforeName"),AttributeSchema.Type.TEXT,
            field(PolicyModel.Namespace.RESOURCE,"beforeEnabled"),AttributeSchema.Type.FLAG,
            field(PolicyModel.Namespace.RESOURCE,"beforeMaxUsers"),AttributeSchema.Type.INTEGER,
            field(PolicyModel.Namespace.RESOURCE,"afterName"),AttributeSchema.Type.INTEGER,
            field(PolicyModel.Namespace.RESOURCE,"before"),AttributeSchema.Type.TEXT,
            field(PolicyModel.Namespace.SUBJECT,"beforeName"),AttributeSchema.Type.FLAG,
            field(PolicyModel.Namespace.ENVIRONMENT,"beforeName"),AttributeSchema.Type.INTEGER));
        var original=schema.attributes();
        assertEquals(Map.of("name",AttributeSchema.Type.TEXT,"enabled",AttributeSchema.Type.FLAG,"maxUsers",AttributeSchema.Type.INTEGER),
            schema.fields(PolicyModel.Namespace.RESOURCE,"before"));
        assertEquals(Map.of("name",AttributeSchema.Type.FLAG),schema.fields(PolicyModel.Namespace.SUBJECT,"before"));
        assertEquals(original,schema.attributes());
        assertThrows(UnsupportedOperationException.class,()->schema.fields(PolicyModel.Namespace.RESOURCE,"before").put("injected",AttributeSchema.Type.TEXT));
    }
    @Test void emptySelectionCannotCreateAttributesOrMakeProjectedNamesTrustedFacts() {
        var original=field(PolicyModel.Namespace.RESOURCE,"beforeName");
        var schema=new AttributeSchema(Map.of(original,AttributeSchema.Type.TEXT));
        assertTrue(schema.fields(PolicyModel.Namespace.RESOURCE,"missing").isEmpty());
        assertThrows(IllegalArgumentException.class,()->schema.fields(PolicyModel.Namespace.RESOURCE,""));
        assertThrows(IllegalArgumentException.class,()->schema.fields(PolicyModel.Namespace.RESOURCE,null));
        schema.validateFacts(Map.of(original,new PolicyModel.Text("original")));
        assertThrows(IllegalArgumentException.class,()->schema.validateFacts(Map.of(field(PolicyModel.Namespace.RESOURCE,"name"),new PolicyModel.Text("injected"))));
        assertThrows(IllegalArgumentException.class,()->schema.validateFacts(Map.of(original,new PolicyModel.Flag(true))));
    }
    @Test void pairedPresenceMarkersAreNotNewBusinessFields() {
        var schema=new AttributeSchema(Map.of(
            field(PolicyModel.Namespace.RESOURCE,"beforeName"),AttributeSchema.Type.TEXT,
            field(PolicyModel.Namespace.RESOURCE,"beforeNamePresent"),AttributeSchema.Type.FLAG,
            field(PolicyModel.Namespace.RESOURCE,"beforeStandalonePresent"),AttributeSchema.Type.FLAG));
        assertEquals(Map.of("name",AttributeSchema.Type.TEXT,"standalonePresent",AttributeSchema.Type.FLAG),
            schema.fields(PolicyModel.Namespace.RESOURCE,"before"));
        schema.validateFacts(Map.of(field(PolicyModel.Namespace.RESOURCE,"beforeNamePresent"),new PolicyModel.Flag(false)));
    }
}
