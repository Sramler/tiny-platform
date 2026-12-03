package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.StreamWriteConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Versioned storage JSON, with an explicit subtype allow-list; never enables Java default typing. */
public final class PolicyReleaseCodec {
    private static final int MAX_BYTES = 1_048_576;
    private final JsonMapper mapper = JsonMapper.builder(JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamWriteConstraints(StreamWriteConstraints.builder().maxNestingDepth(64).build())
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(64).maxStringLength(8192).build())
        .build())
        .addModule(new tools.jackson.databind.module.SimpleModule().addDeserializer(
            com.tiny.platform.accesscontrol.domain.pbac.ConfigurationChanges.Definition.class,new DefinitionDeserializer()))
        .addMixIn(PolicyModel.Condition.class, ConditionTypes.class)
        .addMixIn(PolicyModel.Value.class, ValueTypes.class)
        .withCoercionConfig(tools.jackson.databind.type.LogicalType.Textual,config -> {
            for(var shape:java.util.List.of(tools.jackson.databind.cfg.CoercionInputShape.Integer,tools.jackson.databind.cfg.CoercionInputShape.Float,tools.jackson.databind.cfg.CoercionInputShape.Boolean))
                config.setCoercion(shape,tools.jackson.databind.cfg.CoercionAction.Fail);
        })
        .withCoercionConfig(tools.jackson.databind.type.LogicalType.Boolean,config -> {
            config.setCoercion(tools.jackson.databind.cfg.CoercionInputShape.EmptyString,tools.jackson.databind.cfg.CoercionAction.Fail);
            for(var shape:java.util.List.of(tools.jackson.databind.cfg.CoercionInputShape.String,tools.jackson.databind.cfg.CoercionInputShape.Integer,tools.jackson.databind.cfg.CoercionInputShape.Float))
                config.setCoercion(shape,tools.jackson.databind.cfg.CoercionAction.Fail);
        })
        .withCoercionConfig(tools.jackson.databind.type.LogicalType.Integer,config -> {
            config.setCoercion(tools.jackson.databind.cfg.CoercionInputShape.EmptyString,tools.jackson.databind.cfg.CoercionAction.Fail);
            for(var shape:java.util.List.of(tools.jackson.databind.cfg.CoercionInputShape.String,tools.jackson.databind.cfg.CoercionInputShape.Boolean,tools.jackson.databind.cfg.CoercionInputShape.Float))
                config.setCoercion(shape,tools.jackson.databind.cfg.CoercionAction.Fail);
        })
        .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .withCoercionConfig(tools.jackson.databind.type.LogicalType.Enum,config -> {
            config.setCoercion(tools.jackson.databind.cfg.CoercionInputShape.Integer,tools.jackson.databind.cfg.CoercionAction.Fail);
            config.setCoercion(tools.jackson.databind.cfg.CoercionInputShape.Float,tools.jackson.databind.cfg.CoercionAction.Fail);
        })
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
        .build();

    private record LegacyRelease(long epoch, java.util.List<PolicyModel.Policy> policies, java.util.List<PolicyModel.PlatformConstraint> platformConstraints) {}
    private record DocumentV1(int schemaVersion, LegacyRelease release) {}
    private record DocumentV2(int schemaVersion, PolicyRelease release) {}

    private record RequiredDefinition(String action,String resourceType,
            java.util.List<com.tiny.platform.accesscontrol.domain.pbac.ConfigurationChanges.AttributeDefinition> attributes,
            boolean tenantTemplateAllowed) {}
    /** The optional capability block does not relax the existing required definition contract. */
    private static final class DefinitionDeserializer extends tools.jackson.databind.ValueDeserializer<com.tiny.platform.accesscontrol.domain.pbac.ConfigurationChanges.Definition> {
        @Override public com.tiny.platform.accesscontrol.domain.pbac.ConfigurationChanges.Definition deserialize(
                tools.jackson.core.JsonParser parser,tools.jackson.databind.DeserializationContext context) {
            var parsed=context.readTree(parser);
            if(!(parsed instanceof tools.jackson.databind.node.ObjectNode document))
                return context.reportInputMismatch(com.tiny.platform.accesscontrol.domain.pbac.ConfigurationChanges.Definition.class,"Operation definition object required");
            var optional=document.remove("fieldCapabilities");
            var required=context.readTreeAsValue(document,RequiredDefinition.class);
            var fields=optional==null||optional.isNull()?null:context.readTreeAsValue(optional,com.tiny.platform.accesscontrol.domain.pbac.FieldAccess.Capabilities.class);
            return new com.tiny.platform.accesscontrol.domain.pbac.ConfigurationChanges.Definition(required.action(),required.resourceType(),required.attributes(),required.tenantTemplateAllowed(),fields);
        }
    }

    public byte[] encode(PolicyRelease release) {
        byte[] bytes = release.configurationChanges() == null
                ? mapper.writeValueAsBytes(new DocumentV1(1, new LegacyRelease(release.epoch(), release.policies(), release.platformConstraints())))
                : mapper.writeValueAsBytes(new DocumentV2(2, release));
        checkLength(bytes);
        // Enforce the same bounds on publication as on consumption.
        decode(bytes);
        return bytes;
    }

    public PolicyRelease decode(byte[] bytes) {
        checkLength(bytes);
        try {
        int version = mapper.readTree(bytes).path("schemaVersion").asInt();
        if (version == 1) {
            DocumentV1 document = mapper.readValue(bytes, DocumentV1.class);
            if(document == null || document.release() == null) throw new IllegalArgumentException("Incomplete PBAC document");
            var release=document.release(); return new PolicyRelease(release.epoch(),release.policies(),release.platformConstraints());
        }
        if (version == 2) {
            DocumentV2 document = mapper.readValue(bytes, DocumentV2.class);
            if(document == null || document.release() == null || document.release().configurationChanges() == null)
                throw new IllegalArgumentException("Explicit configuration changes required in schema version 2");
            return document.release();
        }
        throw new IllegalArgumentException("Unsupported PBAC document schema");
        } catch (tools.jackson.core.JacksonException invalid) {
            throw new IllegalArgumentException("Invalid policy release document", invalid);
        }
    }

    /** Explicit source predicates use exactly the policy DSL, with no default or legacy fallback. */
    public PolicyModel.Condition decodeCondition(byte[] bytes) {
        checkLength(bytes);
        if (bytes.length > 65536) throw new IllegalArgumentException("Source predicate exceeds budget");
        return java.util.Objects.requireNonNull(mapper.readValue(bytes, PolicyModel.Condition.class));
    }

    public byte[] encodeCondition(PolicyModel.Condition condition) {
        byte[] bytes = mapper.writeValueAsBytes(java.util.Objects.requireNonNull(condition));
        decodeCondition(bytes);
        return bytes;
    }

    /** Separate from editable source predicates: trusted persistence must fence this evidence first. */
    private record RequiredSourceAuthorization(String id,PolicyModel.Scope scope,String action,String resourceType,
            java.util.List<PolicyModel.Policy> allowPolicies) {}

    public PolicyModel.SourceAuthorization decodeSourceAuthorization(byte[] bytes) {
        checkLength(bytes);
        var parsed=mapper.readTree(bytes);
        if(!(parsed instanceof tools.jackson.databind.node.ObjectNode document))throw new IllegalArgumentException("Source authorization object required");
        var fieldNode=document.remove("fieldRules");
        // Only the explicitly optional field block is removed; all original required fields stay strict.
        var required=mapper.treeToValue(document,RequiredSourceAuthorization.class);
        var fields=fieldNode==null||fieldNode.isNull()?null:mapper.treeToValue(fieldNode,com.tiny.platform.accesscontrol.domain.pbac.FieldAccess.Rules.class);
        return new PolicyModel.SourceAuthorization(required.id(),required.scope(),required.action(),required.resourceType(),required.allowPolicies(),fields);
    }

    public byte[] encodeSourceAuthorization(PolicyModel.SourceAuthorization authorization) {
        java.util.Objects.requireNonNull(authorization);
        var required=new RequiredSourceAuthorization(authorization.id(),authorization.scope(),authorization.action(),authorization.resourceType(),authorization.allowPolicies());
        tools.jackson.databind.node.ObjectNode document=mapper.valueToTree(required);
        if(authorization.fieldRules()!=null)document.set("fieldRules",mapper.valueToTree(authorization.fieldRules()));
        byte[] bytes = mapper.writeValueAsBytes(document);
        decodeSourceAuthorization(bytes);
        return bytes;
    }

    private static void checkLength(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("PBAC document size outside budget");
        }
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = PolicyModel.Constant.class, name = "constant"),
        @JsonSubTypes.Type(value = PolicyModel.Equal.class, name = "equal"),
        @JsonSubTypes.Type(value = PolicyModel.Same.class, name = "same"),
        @JsonSubTypes.Type(value = PolicyModel.Compare.class, name = "compare"),
        @JsonSubTypes.Type(value = PolicyModel.CompareAttributes.class, name = "compareAttributes"),
        @JsonSubTypes.Type(value = PolicyModel.All.class, name = "all"),
        @JsonSubTypes.Type(value = PolicyModel.Any.class, name = "any"),
        @JsonSubTypes.Type(value = PolicyModel.Not.class, name = "not")
    })
    private abstract static class ConditionTypes {}

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = PolicyModel.Text.class, name = "text"),
        @JsonSubTypes.Type(value = PolicyModel.Flag.class, name = "flag"),
        @JsonSubTypes.Type(value = PolicyModel.IntegerValue.class, name = "integer")
    })
    private abstract static class ValueTypes {}
}
