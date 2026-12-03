package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PolicyReleaseCodecTest {
    private final PolicyReleaseCodec codec = new PolicyReleaseCodec();
    private PolicyRelease release() {
        return new PolicyRelease(1, List.of(new PolicyModel.Policy("p", new PolicyModel.Scope(
            PolicyModel.ScopeKind.TENANT, "1"), "workflow:task:approve", "task", PolicyModel.Effect.ALLOW,
            new PolicyModel.All(List.of(new PolicyModel.Constant(true), new PolicyModel.Not(
                new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "owner"),
                    new PolicyModel.Text("other"))))), Set.of())), List.of());
    }

    @Test
    void roundTripsTypedConditionsWithoutJavaClassNames() {
        PolicyRelease expected = release();
        assertEquals(expected, codec.decode(codec.encode(expected)));
    }

    @Test
    void rejectsUnknownSubtypesMissingBooleanTrailingDataAndDuplicateKeys() {
        String json = new String(codec.encode(release()), StandardCharsets.UTF_8);
        for (String bad : List.of(json.replace("\"constant\"", "\"java.lang.Runtime\""),
            json.replace("\"value\":true", "\"unexpected\":true"), json + " {}",
            json.replace("\"value\":true", "\"value\":\"true\""),
            json.replace("\"value\":true", "\"value\":1"),
            json.replace("\"value\":true", "\"value\":null"),
            json.replace("\"value\":true", "\"value\":\"\""),
            json.replace("\"schemaVersion\":1", "\"schemaVersion\":\"1\""),
            json.replace("\"epoch\":1", "\"epoch\":1.5"),
            json.replace("\"schemaVersion\":1", "\"schemaVersion\":1,\"schemaVersion\":1"),
            json.replace("\"schemaVersion\":1", "\"schemaVersion\":2"))) {
            assertThrows(RuntimeException.class, () -> codec.decode(bad.getBytes(StandardCharsets.UTF_8)));
        }
    }

    @Test
    void roundTripsObjectRelationshipAndRejectsMissingOperand() {
        var condition = new PolicyModel.Same(
            new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT, "id"),
            new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "requestedBy"));
        var release = new PolicyRelease(1, List.of(), List.of(new PolicyModel.PlatformConstraint(
            "no-self-review", "platform:role:approval:approve", "role-assignment-request", condition)));
        byte[] document = codec.encode(release);
        assertEquals(release, codec.decode(document));
        String malformed = new String(document, StandardCharsets.UTF_8).replace("\"right\":", "\"unknown\":");
        assertThrows(RuntimeException.class, () -> codec.decode(malformed.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void rejectsOversizedDocuments() {
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[1_048_577]));
    }
    @Test void numericConditionsRoundTripWithoutJavascriptPrecisionLossOrScalarCoercion() {
        var amount=new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"amount");
        var ceiling=new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"ceiling");
        var release=new PolicyRelease(1,List.of(),List.of(new PolicyModel.PlatformConstraint("limit","example:record:read","record",new PolicyModel.All(List.of(
            new PolicyModel.Compare(amount,PolicyModel.Comparison.GT,new PolicyModel.IntegerValue(Long.MAX_VALUE)),
            new PolicyModel.CompareAttributes(amount,PolicyModel.Comparison.GT,ceiling))))));
        String json=new String(codec.encode(release),StandardCharsets.UTF_8);
        org.junit.jupiter.api.Assertions.assertTrue(json.contains("\"value\":\"9223372036854775807\""));
        assertEquals(release,codec.decode(json.getBytes(StandardCharsets.UTF_8)));
        for(String invalid:List.of("9223372036854775807","true","null","\"9223372036854775808\"","\"1.0\"","\"-0\"","\"+1\"")) {
            String bad=json.replace("\"value\":\"9223372036854775807\"","\"value\":"+invalid);
            assertThrows(RuntimeException.class,()->codec.decode(bad.getBytes(StandardCharsets.UTF_8)));
        }
        assertThrows(RuntimeException.class,()->codec.decode(json.replace("\"GT\"","\"SQL\"").getBytes(StandardCharsets.UTF_8)));
        assertThrows(RuntimeException.class,()->codec.decode(json.replace("\"GT\"","0").getBytes(StandardCharsets.UTF_8)));
    }

}
