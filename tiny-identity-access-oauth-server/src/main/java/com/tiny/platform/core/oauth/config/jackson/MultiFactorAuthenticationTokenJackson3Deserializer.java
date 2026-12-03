package com.tiny.platform.core.oauth.config.jackson;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities;
import java.time.Instant;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.deser.std.StdDeserializer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Jackson 3 deserializer for {@link MultiFactorAuthenticationToken}.
 */
public class MultiFactorAuthenticationTokenJackson3Deserializer
        extends StdDeserializer<MultiFactorAuthenticationToken> {

    private static final Logger log = LoggerFactory.getLogger(MultiFactorAuthenticationTokenJackson3Deserializer.class);

    public MultiFactorAuthenticationTokenJackson3Deserializer() {
        super(MultiFactorAuthenticationToken.class);
    }

    @Override
    public MultiFactorAuthenticationToken deserialize(
            JsonParser jsonParser,
            DeserializationContext deserializationContext) throws JacksonException {
        JsonNode node=deserializationContext.readTree(jsonParser);
        if(!node.has("originalAuthentication")||!node.get("originalAuthentication").isTextual()||!node.has("authenticated")||!node.get("authenticated").isBoolean()||!node.get("authenticated").asBoolean()||node.has("credentials")&&!node.get("credentials").isNull())throw new IllegalStateException("Original native stored principal required");
        var grant=com.tiny.platform.core.oauth.security.OriginalAuthenticationGrantCodec.decode(node.get("originalAuthentication").asText(),Instant.now());
        if(!grant.authorizationId().equals("stored-principal")||grant.originalRefreshGrantUntil()!=null)throw new IllegalStateException("Stored principal authentication schema mismatch");
        var original=grant.originalAuthentication();String username=readString(node.get("username")),provider=readString(node.get("provider"));
        if(username==null||!username.matches("[A-Za-z0-9_.@-]{1,50}")||provider==null)throw new IllegalStateException("Native stored principal identity required");
        var providerType=MultiFactorAuthenticationToken.AuthenticationProviderType.from(provider);
        if(providerType==MultiFactorAuthenticationToken.AuthenticationProviderType.UNKNOWN)throw new IllegalStateException("Unknown stored native provider");
        var details=node.get("details");if(details==null||!details.has("@type")||!"securityUser".equals(details.get("@type").asText()))throw new IllegalStateException("Native scoped principal details required");
        var user=deserializeSecurityUser(details);if(user.getUserId()==null||user.getUserId()!=original.subjectId()||!java.util.Objects.equals(user.getActiveTenantId(),original.tenantId())||!username.equals(user.getUsername()))throw new IllegalStateException("Stored principal scope mismatch");
        var factors=java.util.EnumSet.noneOf(MultiFactorAuthenticationToken.AuthenticationFactorType.class);
        for(var proof:original.originalFactors())factors.add(MultiFactorAuthenticationToken.AuthenticationFactorType.from(proof.factorAuthority().substring("FACTOR_".length())));
        var authorities=AuthenticationFactorAuthorities.recordVerifiedFactors(readAuthorities(node.get("authorities")),original.originalFactors());
        var token=new MultiFactorAuthenticationToken(username,null,providerType,factors,authorities);token.setDetails(user);token.setOriginalAuthentication(original);return token;
    }

    private SecurityUser deserializeSecurityUser(JsonNode detailsNode) {
        return new SecurityUser(
                readLong(detailsNode.get("userId")),
                readLong(detailsNode.get("activeTenantId")),
                readString(detailsNode.get("username")),
                null,
                readAuthorities(detailsNode.get("authorities")),
                readStringSet(detailsNode.get("roleCodes")),
                readBoolean(detailsNode.get("accountNonExpired"), false),
                readBoolean(detailsNode.get("accountNonLocked"), false),
                readBoolean(detailsNode.get("credentialsNonExpired"), false),
                readBoolean(detailsNode.get("enabled"), false),
                readString(detailsNode.get("permissionsVersion"))
        );
    }

    private Collection<? extends GrantedAuthority> readAuthorities(JsonNode authoritiesNode) {
        JsonNode normalizedNode = unwrapJavaUtilTypeWrapper(authoritiesNode);
        if (normalizedNode == null || !normalizedNode.isArray()) {
            return List.of();
        }
        List<GrantedAuthority> values = new ArrayList<>();
        for (JsonNode authorityNode : normalizedNode) {
            if (authorityNode.has("authority")) {
                String name=authorityNode.get("authority").asText();if(!name.startsWith("FACTOR_")&&!name.startsWith("VERIFIED_CREDENTIAL:"))values.add(new SimpleGrantedAuthority(name));
            } else if (authorityNode.isTextual()) {
                String name=authorityNode.asText();if(!name.startsWith("FACTOR_")&&!name.startsWith("VERIFIED_CREDENTIAL:"))values.add(new SimpleGrantedAuthority(name));
            }
        }
        return values;
    }

    private Set<String> readStringSet(JsonNode valuesNode) {
        JsonNode normalizedNode = unwrapJavaUtilTypeWrapper(valuesNode);
        if (normalizedNode == null || !normalizedNode.isArray()) {
            return Set.of();
        }
        Set<String> values = new LinkedHashSet<>();
        for (JsonNode valueNode : normalizedNode) {
            String value = readString(valueNode);
            if (value != null && !value.isBlank()) {
                values.add(value);
            }
        }
        return values;
    }

    private JsonNode unwrapJavaUtilTypeWrapper(JsonNode node) {
        if (node == null || !node.isArray()) {
            return node;
        }
        if (node.size() == 2
                && node.get(0).isTextual()
                && node.get(0).asText().startsWith("java.util.")
                && node.get(1).isArray()) {
            return node.get(1);
        }
        return node;
    }

    private Long readLong(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isIntegralNumber()) {
            return node.longValue();
        }
        if (node.isTextual()) {
            try {
                return Long.parseLong(node.asText().trim());
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("Invalid long value: " + node.asText(), ex);
            }
        }
        return null;
    }

    private String readString(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        String value = node.asText();
        return value != null ? value : null;
    }

    private boolean readBoolean(JsonNode node, boolean defaultValue) {
        if (node == null || node.isNull()) {
            return defaultValue;
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isTextual()) {
            return Boolean.parseBoolean(node.asText());
        }
        return defaultValue;
    }
}
