package com.tiny.platform.core.oauth.config.jackson;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JacksonException;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.cfg.DateTimeFeature;

import java.io.StringWriter;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JacksonConfigCoverageTest {

    @Test
    void shouldCustomizeWebObjectMapperAndApplyCommonJacksonSettings() throws Exception {
        JacksonConfig config = new JacksonConfig();
        ObjectMapper mapper = config.webObjectMapper();

        assertThat(mapper.serializationConfig().getTimeZone().getID()).isEqualTo("UTC");
        assertThat(mapper.isEnabled(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS))
                .isFalse();

        String longJson = mapper.writeValueAsString(Map.of("id", 9007199254740993L));
        assertThat(longJson).contains("\"id\":\"9007199254740993\"");

        String timeJson = mapper.writeValueAsString(Map.of("time", LocalDateTime.of(2024, 1, 2, 3, 4, 5)));
        assertThat(timeJson).contains("\"time\":\"2024-01-02T03:04:05\"");

        EnumHolder enumHolder = mapper.readValue("{\"value\":\"alpha\"}", EnumHolder.class);
        assertThat(enumHolder.value).isEqualTo(TestEnum.ALPHA);

        ListHolder listHolder = mapper.readValue("{\"values\":\"x\",\"unknown\":1}", ListHolder.class);
        assertThat(listHolder.values).containsExactly("x");
    }

    @Test
    void shouldBuildAuthorizationMapperWithCustomModulesAndCompatibilitySettings() throws Exception {
        JacksonConfig config = new JacksonConfig();
        JsonMapper mapper = config.authorizationMapper();

        assertThat(mapper).isNotNull();
        assertThat(mapper.isEnabled(tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES))
                .isFalse();
        assertThat(mapper.isEnabled(tools.jackson.databind.DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY))
                .isTrue();
        assertThat(mapper.isEnabled(tools.jackson.databind.MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS))
                .isTrue();
        assertThat(mapper.registeredModules()).isNotEmpty();

        String json = mapper.writeValueAsString(Map.of("id", 123L));
        assertThat(json).contains("\"123\"");
    }

    @Test
    void shouldRoundTripMultiFactorAuthenticationTokenWithSecurityUserDetails() throws Exception {
        JacksonConfig config = new JacksonConfig();
        JsonMapper mapper = config.authorizationMapper();

        SecurityUser securityUser = new SecurityUser(
                123L,
                null,
                "platform_admin",
                "",
                List.of(new SimpleGrantedAuthority("system:tenant:list")),
                Set.of("ROLE_PLATFORM_ADMIN"),
                true,
                true,
                true,
                true,
                "perm-plat-v1");

        Instant verifiedAt = Instant.now().minusSeconds(20);
        var proof = new CredentialRealmProof(123L, 71L, 3L,
                new CredentialRealmProof.Realm(CredentialRealmProof.Kind.PLATFORM, null),
                "FACTOR_PASSWORD", verifiedAt,
                new CredentialRealmProof.VerificationOrigin("2", Instant.EPOCH, "PLATFORM", null, null, "5", Instant.EPOCH));
        Instant until = verifiedAt.plusSeconds(300);
        var original = new VerifiedCredentialContext.Snapshot(123L, null, "PLATFORM", null,
                "a".repeat(64), Instant.EPOCH, until, until, List.of(proof), VerifiedCredentialContext.Kind.REQUEST);
        MultiFactorAuthenticationToken token = new MultiFactorAuthenticationToken(
                "platform_admin", null, MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,
                Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD),
                AuthenticationFactorAuthorities.recordVerifiedFactors(securityUser.getAuthorities(), List.of(proof)));
        token.setOriginalAuthentication(original);
        token.setDetails(securityUser);

        String json = mapper.writeValueAsString(Map.of("principal", token));
        assertThat(json).contains("\"details\"");
        assertThat(json).contains("\"@type\":\"securityUser\"");

        tools.jackson.databind.JsonNode root = mapper.readTree(json);
        JsonNode storedPrincipal = unwrapTypedAuthorizationNode(root.get("principal"));
        JsonNode storedDetails = storedPrincipal.get("details");
        assertThat(readAuthorizationStringArray(storedDetails.get("roleCodes"))).containsExactly("ROLE_PLATFORM_ADMIN");
        assertThat(storedDetails.has("roles")).isFalse();
        MultiFactorAuthenticationToken restored = mapper.treeToValue(storedPrincipal, MultiFactorAuthenticationToken.class);
        assertThat(restored.isAuthenticated()).isTrue();
        assertThat(restored.getOriginalAuthentication()).isEqualTo(original);
        assertThat(restored.getCompletedFactors()).containsExactly(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD);
        assertThat(restored.getDetails()).isInstanceOf(SecurityUser.class);

        SecurityUser restoredDetails = (SecurityUser) restored.getDetails();
        assertThat(restoredDetails.getUserId()).isEqualTo(123L);
        assertThat(restoredDetails.getActiveTenantId()).isNull();
        assertThat(restoredDetails.getRoleCodes()).containsExactly("ROLE_PLATFORM_ADMIN");
        assertThat(restoredDetails.getPermissionsVersion()).isEqualTo("perm-plat-v1");
        assertThat(restored.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("system:tenant:list", "FACTOR_PASSWORD", "VERIFIED_CREDENTIAL:FACTOR_PASSWORD");
    }

    @Test
    void shouldRejectLegacyPendingMfaTokenOnWriteAndRead() {
        JsonMapper mapper = new JacksonConfig().authorizationMapper();
        var pending = new MultiFactorAuthenticationToken("platform_admin", null,
                MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,
                MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD);
        assertThat(pending.isAuthenticated()).isFalse();
        assertThatThrownBy(() -> mapper.writeValueAsString(Map.of("principal", pending)))
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Only native originally verified authentication can be stored");

        String legacyJson = """
                {
                  "@class":"com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken",
                  "username":"platform_admin","provider":"LOCAL","credentials":null,"authenticated":false,
                  "completedFactors":["PASSWORD"],
                  "authorities":[{"authority":"system:tenant:list"},{"authority":"FACTOR_PASSWORD"}],
                  "details":{"@type":"securityUser","userId":"123","username":"platform_admin",
                             "activeTenantId":null,"roleCodes":["ROLE_PLATFORM_ADMIN"]}
                }
                """;
        assertThatThrownBy(() -> mapper.readValue(legacyJson, MultiFactorAuthenticationToken.class))
                .hasMessageContaining("Original native stored principal required");
    }

    @Test
    void shouldRoundTripCurrentAndLegacyAccessTokenRoleClaims() throws Exception {
        JacksonConfig config = new JacksonConfig();
        JsonMapper mapper = config.authorizationMapper();

        var actions = new ArrayList<>(List.of("system:tenant:list", "dashboard:entry:view"));
        for (String roleClaim : List.of("roles", "roleCodes")) {
            for (var roles : List.of(List.of("ROLE_PLATFORM_ADMIN"), List.of("ROLE_PLATFORM_ADMIN", "ROLE_AUDITOR"))) {
                var payload = new LinkedHashMap<String, Object>();
                payload.put(roleClaim, new ArrayList<>(roles));
                payload.put("authorities", actions);
                if (roleClaim.equals("roleCodes")) {
                    payload.put("permissions", actions);
                }
                var restored = mapper.readTree(mapper.writeValueAsBytes(payload));
                assertThat(readAuthorizationStringArray(restored.get(roleClaim))).containsExactlyElementsOf(roles);
                assertThat(readAuthorizationStringArray(restored.get("authorities"))).containsExactlyElementsOf(actions);
                if (payload.containsKey("permissions")) {
                    assertThat(readAuthorizationStringArray(restored.get("permissions"))).containsExactlyElementsOf(actions);
                }
            }
        }
    }

    @Test
    void shouldSerializeLongAsStringAndNull() throws Exception {
        SecurityUserLongSerializer serializer = new SecurityUserLongSerializer();
        ObjectMapper mapper = new ObjectMapper();

        StringWriter nonNullOut = new StringWriter();
        JsonGenerator gen1 = new JsonFactory().createGenerator(nonNullOut);
        serializer.serialize(123L, gen1, mapper._serializationContext());
        gen1.close();
        assertThat(nonNullOut.toString()).isEqualTo("\"123\"");

        StringWriter nullOut = new StringWriter();
        JsonGenerator gen2 = new JsonFactory().createGenerator(nullOut);
        serializer.serialize(null, gen2, mapper._serializationContext());
        gen2.close();
        assertThat(nullOut.toString()).isEqualTo("null");
    }

    @Test
    void shouldDeserializeLongFromNumberStringNullAndRejectInvalidTokens() throws Exception {
        SecurityUserLongDeserializer deserializer = new SecurityUserLongDeserializer();
        ObjectMapper mapper = new ObjectMapper();

        JsonParser numberParser = mapper.createParser("123");
        assertThat(deserializer.deserialize(numberParser, mapper._deserializationContext())).isEqualTo(123L);

        JsonParser stringParser = mapper.createParser("\"456\"");
        assertThat(deserializer.deserialize(stringParser, mapper._deserializationContext())).isEqualTo(456L);

        JsonParser emptyStringParser = mapper.createParser("\"\"");
        assertThat(deserializer.deserialize(emptyStringParser, mapper._deserializationContext())).isNull();

        JsonParser nullParser = mapper.createParser("null");
        assertThat(deserializer.deserialize(nullParser, mapper._deserializationContext())).isNull();

        JsonParser invalidStringParser = mapper.createParser("\"abc\"");
        assertThatThrownBy(() -> deserializer.deserialize(invalidStringParser, mapper._deserializationContext()))
                .isInstanceOf(JacksonException.class)
                .hasMessageContaining("解析为 Long");

        JsonParser objectParser = mapper.createParser("{}");
        assertThatThrownBy(() -> deserializer.deserialize(objectParser, mapper._deserializationContext()))
                .isInstanceOf(JacksonException.class)
                .hasMessageContaining("期望 String 或 Number");
    }

    @Test
    void shouldExposeMixinAnnotation() {
        JsonTypeInfo typeInfo = ResourceResponseDtoMixin.class.getAnnotation(JsonTypeInfo.class);
        assertThat(typeInfo).isNotNull();
        assertThat(typeInfo.use()).isEqualTo(JsonTypeInfo.Id.NONE);
    }

    static class ListHolder {
        public List<String> values;
    }

    static class EnumHolder {
        public TestEnum value;
    }

    enum TestEnum {
        ALPHA, BETA
    }

    private static tools.jackson.databind.JsonNode unwrapTypedAuthorizationNode(tools.jackson.databind.JsonNode node) {
        if (node != null
                && node.isArray()
                && node.size() == 2
                && node.get(0).isTextual()
                && node.get(1).isObject()) {
            return node.get(1);
        }
        return node;
    }

    private static List<String> readAuthorizationStringArray(tools.jackson.databind.JsonNode node) {
        if (node != null
                && node.isArray()
                && node.size() == 2
                && node.get(0).isTextual()
                && node.get(1).isArray()) {
            node = node.get(1);
        }
        if (node == null || !node.isArray()) {
            return List.of();
        }
        return StreamSupport.stream(node.spliterator(), false)
                .map(tools.jackson.databind.JsonNode::asText)
                .toList();
    }
}
