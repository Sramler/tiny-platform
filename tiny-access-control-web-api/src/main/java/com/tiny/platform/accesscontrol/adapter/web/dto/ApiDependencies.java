package com.tiny.platform.accesscontrol.adapter.web.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.List;
import java.util.Objects;
import com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.Purpose;
import com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.AuthorizationRelation;

/** Explicit dependency inventory, never an authorization grant. */
public final class ApiDependencies {
    private ApiDependencies() {}
    public record Link(long apiEndpointId, Purpose purpose, AuthorizationRelation authorizationRelation, String businessAction, String executionPoint) {
        public Link(long apiEndpointId, Purpose purpose, AuthorizationRelation authorizationRelation, String businessAction) {
            this(apiEndpointId,purpose,authorizationRelation,businessAction,null);
        }
        public Link {
            if (apiEndpointId <= 0 || purpose == null || authorizationRelation == null)
                throw new IllegalArgumentException("Explicit API relation semantics required");
            if (businessAction != null && (businessAction.isBlank() || businessAction.length() > 200 || !businessAction.equals(businessAction.trim())))
                throw new IllegalArgumentException("Canonical business action required");
            if (purpose != Purpose.LEGACY && businessAction == null)
                throw new IllegalArgumentException("Explicit business action required");
            if (executionPoint != null && (executionPoint.isBlank() || executionPoint.length()>150 || !executionPoint.equals(executionPoint.strip())))
                throw new IllegalArgumentException("Canonical API execution point required");
        }
        @JsonCreator public static Link json(@JsonProperty("apiEndpointId") Object id, @JsonProperty("purpose") Object purpose,
                @JsonProperty("authorizationRelation") Object relation, @JsonProperty("businessAction") Object action,
                @JsonProperty("executionPoint") Object point) {
            if (!(purpose instanceof String p) || !(relation instanceof String r) || action != null && !(action instanceof String) || point != null && !(point instanceof String))
                throw new IllegalArgumentException("Explicit relation enum strings and business action required");
            return new Link(integer(id), Purpose.valueOf(p), AuthorizationRelation.valueOf(r), (String) action,(String)point);
        }
        @JsonAnySetter public void unknown(String key, Object value) { throw new IllegalArgumentException("Unsupported dependency link attribute"); }
    }
    public record Change(String expectedRevision, boolean declared, List<Link> links) {
        public Change {
            if (expectedRevision == null || !expectedRevision.matches("0|[1-9][0-9]{0,17}"))
                throw new IllegalArgumentException("Canonical dependency revision required");
            if (links == null || links.size() > 100 || links.stream().anyMatch(Objects::isNull)
                    || links.stream().map(Link::apiEndpointId).distinct().count() != links.size() || !declared && !links.isEmpty())
                throw new IllegalArgumentException("Explicit distinct bounded API dependencies required");
            links = links.stream().sorted(java.util.Comparator.comparingLong(Link::apiEndpointId)).toList();
        }
        @JsonCreator public static Change json(@JsonProperty("expectedRevision") Object revision, @JsonProperty("declared") Object declared,
                @JsonProperty("links") List<Link> links) {
            if (!(revision instanceof String text) || !(declared instanceof Boolean flag))
                throw new IllegalArgumentException("Explicit string revision and boolean declared required");
            return new Change(text, flag, links);
        }
        @JsonIgnore public List<Long> apiEndpointIds() { return links.stream().map(Link::apiEndpointId).toList(); }
        @JsonAnySetter public void unknown(String key, Object value) { throw new IllegalArgumentException("Unsupported dependency attribute"); }
    }
    public record LinkView(long apiEndpointId, Purpose purpose, AuthorizationRelation authorizationRelation, String businessAction,
            String dependencyUsage, boolean managed, String validationStatus, String issue, String actualAction, String executionPoint) {}
    public record View(String revision, boolean declared, List<CarrierView> endpoints, List<Long> optionalGestureEndpointIds,
            String scope, List<LinkView> links, boolean executionProvidedByReference) {
        public View {
            endpoints = List.copyOf(Objects.requireNonNull(endpoints));
            optionalGestureEndpointIds = List.copyOf(optionalGestureEndpointIds);
            if (!List.of("PLATFORM", "TENANT").contains(scope)) throw new IllegalArgumentException("Current dependency scope required");
            links = List.copyOf(links);
        }
    }
    private static long integer(Object value) {
        if (!(value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long || value instanceof java.math.BigInteger))
            throw new IllegalArgumentException("Explicit integral API identity required");
        try { return new java.math.BigDecimal(value.toString()).longValueExact(); }
        catch (ArithmeticException invalid) { throw new IllegalArgumentException("API identity outside range", invalid); }
    }
}
