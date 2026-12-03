import java.nio.file.Files;
import java.nio.file.Path;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import tools.jackson.databind.json.JsonMapper;

/** Read-only historical plan validation. Current authorization never comes from Java defaults. */
public final class ValidateHumanPolicyGovernancePlan {
    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException(
                "plan.json actual-application-schemas.json reviewed-schema-sha256 required; no default catalog");
        var registry = ValidateHumanSelfPlan.reviewedConfiguration(Path.of(args[1]), args[2]);
        var input = Path.of(args[0]);
        if (!input.isAbsolute() || Files.isSymbolicLink(input) || !Files.isRegularFile(input) || Files.size(input) > 4194304)
            throw new IllegalArgumentException("Absolute bounded review plan required");
        var mapper = JsonMapper.builder().build();
        var plan = mapper.readTree(Files.readAllBytes(input));
        var codec = new PolicyReleaseCodec();
        int checked = 0;
        for (var entry : plan.path("entries")) for (var grant : entry.path("grants")) {
            var operation = registry.requireAction(grant.path("action").asString());
            if (!operation.resourceType().equals(grant.path("resourceType").asString()))
                throw new IllegalArgumentException("Exact actual governance resource required");
            operation.attributeSchema().validate(codec.decodeCondition(mapper.writeValueAsBytes(grant.path("conditionDocument"))));
            checked++;
        }
        if (checked == 0) throw new IllegalArgumentException("No explicit governance grants validated");
        System.out.println("OFFICIAL_GOVERNANCE_ENTITLEMENT_CODEC_PASS");
    }
}
