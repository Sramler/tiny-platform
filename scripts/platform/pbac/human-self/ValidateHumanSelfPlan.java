import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import tools.jackson.databind.json.JsonMapper;

/** Read-only historical plan codec bridge; never provisions sources or supplies default authorization. */
public final class ValidateHumanSelfPlan {
    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException(
                "plan.json actual-application-schemas.json reviewed-schema-sha256 required; no default catalog");
        var mapper = JsonMapper.builder().build();
        var registry = reviewedConfiguration(Path.of(args[1]), args[2]);
        var plan = mapper.readTree(bounded(Path.of(args[0])));
        var codec = new PolicyReleaseCodec();
        int checked = 0;
        for (var context : plan.path("entries")) for (var grant : context.path("grants")) {
            var operation = registry.requireAction(grant.path("action").asString());
            if (!operation.resourceType().equals(grant.path("resourceType").asString()))
                throw new IllegalArgumentException("Exact actual resource required");
            operation.attributeSchema().validate(codec.decodeCondition(mapper.writeValueAsBytes(grant.path("conditionDocument"))));
            checked++;
        }
        if (checked == 0) throw new IllegalArgumentException("No explicit grants validated");
        System.out.println("OFFICIAL_SELF_ENTITLEMENT_CODEC_PASS");
    }

    /** Same immutable review artifact reader for the two frozen historical codec bridges. */
    static OperationRegistry reviewedConfiguration(Path file, String reviewedDigest) throws Exception {
        var mapper = JsonMapper.builder().build();
        var schemaBytes = bounded(file);
        if (!reviewedDigest.matches("[a-f0-9]{64}") || !reviewedDigest.equals(
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(schemaBytes))))
            throw new IllegalArgumentException("Reviewed actual schema digest mismatch");
        var schemas = mapper.readTree(schemaBytes);
        if (!"ACTUAL_APPLICATION_REGISTRY_ATTRIBUTE_SCHEMAS".equals(schemas.path("evidenceLevel").asString())
                || !schemas.path("operations").isArray() || schemas.path("operations").isEmpty())
            throw new IllegalArgumentException("Nonempty actual application configuration evidence required");
        var definitions = new ArrayList<OperationRegistry.Operation>();
        for (var operation : schemas.path("operations")) {
            var attributes = new LinkedHashMap<PolicyModel.Attribute, AttributeSchema.Type>();
            if (!operation.path("attributes").isArray() || !operation.path("executionPoints").isArray())
                throw new IllegalArgumentException("Explicit facts and execution points required");
            for (var attribute : operation.path("attributes")) {
                var key = new PolicyModel.Attribute(PolicyModel.Namespace.valueOf(attribute.path("namespace").asString()),
                        attribute.path("name").asString());
                if (attributes.putIfAbsent(key, AttributeSchema.Type.valueOf(attribute.path("type").asString())) != null)
                    throw new IllegalArgumentException("Duplicate actual schema attribute");
            }
            var points = new LinkedHashSet<String>();
            for (var point : operation.path("executionPoints"))
                if (!points.add(point.asString())) throw new IllegalArgumentException("Duplicate execution point");
            definitions.add(new OperationRegistry.Operation(operation.path("action").asString(),
                    operation.path("resource").asString(), points, new AttributeSchema(attributes)));
        }
        var registry = new OperationRegistry(definitions, "reviewed-actual-schema:" + reviewedDigest);
        OperationContracts.validate(registry);
        return registry;
    }

    private static byte[] bounded(Path file) throws Exception {
        if (!file.isAbsolute() || Files.isSymbolicLink(file) || !Files.isRegularFile(file) || Files.size(file) > 4194304)
            throw new IllegalArgumentException("Absolute bounded regular review artifact required");
        return Files.readAllBytes(file);
    }
}
