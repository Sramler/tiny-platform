package com.tiny.platform.migration;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Imports public subjects from the issuer's own JDBC grant receipts. Reviewed changes are insert-only. */
public final class OidcSubjectBindingMigration implements CustomTaskChange {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private String mode = "BACKFILL";
    private String issuer;
    private String userId;
    private String subject;
    private String evidenceRef;

    public void setMode(String mode) { this.mode = mode; }
    public void setIssuer(String issuer) { this.issuer = issuer; }
    public void setUserId(String userId) { this.userId = userId; }
    public void setSubject(String subject) { this.subject = subject; }
    public void setEvidenceRef(String evidenceRef) { this.evidenceRef = evidenceRef; }

    @Override public void execute(Database database) throws CustomChangeException {
        var connection = ((JdbcConnection) database.getConnection()).getUnderlyingConnection();
        var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        try {
            if ("BACKFILL".equals(mode)) {
                jdbc.update("INSERT INTO oidc_subject_cutover (id, existing_user_through) SELECT 1, COALESCE(MAX(id), 0) FROM `user`");
                jdbc.query("""
                        SELECT a.id, c.client_id, a.attributes, a.oidc_id_token_value, a.oidc_id_token_metadata,
                               a.access_token_value, a.access_token_metadata
                        FROM oauth2_authorization a LEFT JOIN oauth2_registered_client c ON c.id = a.registered_client_id
                        WHERE (a.oidc_id_token_value IS NOT NULL OR a.access_token_value IS NOT NULL)
                            AND a.authorization_grant_type <> 'client_credentials' ORDER BY a.id
                        """, (org.springframework.jdbc.core.RowCallbackHandler) row -> importReceipt(jdbc, row));
                return;
            }
            applyReview(jdbc);
        } catch (RuntimeException ex) {
            throw new CustomChangeException("OIDC subject evidence requires review: " + ex.getMessage(), ex);
        }
    }

    private static void importReceipt(JdbcTemplate jdbc, ResultSet row) throws java.sql.SQLException {
        String reference = row.getString("id");
        try {
            var attributes = JSON.readTree(row.getBytes("attributes"));
            String original = attributes.path("tiny.originalAuthenticationGrant.v1").asString("");
            var origin = JSON.readTree(original);
            require(origin.path("schema").asInt(-1) == 1 && reference.equals(origin.path("authorizationId").asString("")));
            long user = positiveId(origin.path("subjectId").asString(""));
            String client = row.getString("client_id");
            require(client != null && !client.isEmpty());
            if (row.getBytes("oidc_id_token_value") != null) {
                importToken(jdbc, row, "oidc_id_token", reference, client, user, true);
            }
            if (row.getBytes("access_token_value") != null) {
                importToken(jdbc, row, "access_token", reference, client, user, false);
            }
        } catch (RuntimeException invalid) {
            // Stored documents may contain token material: do not include parser input in migration diagnostics.
            throw new IllegalStateException("incomplete or conflicting stored grant " + reference);
        }
    }

    private static void importToken(JdbcTemplate jdbc, ResultSet row, String column, String reference,
                                    String client, long user, boolean idToken) throws java.sql.SQLException {
        var stored = JSON.readTree(row.getBytes(column + "_metadata")).path("metadata.token.claims");
        var compact = new String(row.getBytes(column + "_value"), StandardCharsets.US_ASCII).split("\\.", -1);
        require(compact.length == 3 && !compact[2].isEmpty());
        var header = JSON.readTree(Base64.getUrlDecoder().decode(compact[0]));
        require(header.path("alg").isString() && !header.path("alg").asString("").equalsIgnoreCase("none"));
        var claims = JSON.readTree(Base64.getUrlDecoder().decode(compact[1]));
        String issuer = claims.path("iss").asString("");
        String sub = claims.path("sub").asString("");
        require(issuer.equals(unwrapped(stored.path("iss")).asString("")));
        require(sub.equals(stored.path("sub").asString("")));
        if (idToken) {
            verifyIdTokenClient(claims, stored, client);
        } else {
            require(client.equals(claims.path("client_id").asString("")) && client.equals(stored.path("client_id").asString("")));
            require(containsAudience(claims.path("aud"), client) && containsAudience(unwrapped(stored.path("aud")), client));
        }
        if (!idToken || claims.has("userId") || stored.has("userId")) {
            require(Long.toString(user).equals(claims.path("userId").asText(""))
                    && Long.toString(user).equals(unwrapped(stored.path("userId")).asText("")));
        }
        bind(jdbc, issuerKey(issuer), user, subjectKey(sub), idToken ? "ISSUED_ID_TOKEN" : "ISSUED_ACCESS_TOKEN", reference);
    }

    private static void verifyIdTokenClient(JsonNode claims, JsonNode stored, String client) {
        var audiences = audienceValues(claims.path("aud"));
        var recorded = stored.path("aud");
        // Spring's JDBC mapper may wrap a persisted collection as [type, array].
        if (recorded.isArray() && recorded.size() == 2 && recorded.get(1).isArray()) recorded = unwrapped(recorded);
        require(audiences.contains(client) && audiences.equals(audienceValues(recorded)));
        if (audiences.size() > 1 || claims.has("azp") || stored.has("azp")) {
            require(claims.path("azp").isString() && client.equals(claims.path("azp").asString()));
            require(stored.path("azp").isString() && client.equals(stored.path("azp").asString()));
        }
    }

    private static List<String> audienceValues(JsonNode value) {
        if (value.isString()) return List.of(value.asString());
        require(value.isArray() && !value.isEmpty());
        var audiences = new ArrayList<String>();
        for (var item : value) {
            require(item.isString() && !item.asString().isEmpty());
            audiences.add(item.asString());
        }
        return audiences;
    }

    private static boolean containsAudience(JsonNode audience, String client) {
        return audience.isString() ? client.equals(audience.asString())
                : audience.isArray() && audience.size() == 1 && client.equals(audience.get(0).asString(""));
    }

    private static JsonNode unwrapped(JsonNode value) {
        if (value.isArray() && value.size() == 2 && value.get(0).isString()
                && value.get(0).asString().startsWith("java.")) return value.get(1);
        return value;
    }

    private void applyReview(JdbcTemplate jdbc) {
        require(evidenceRef != null && !evidenceRef.isBlank() && evidenceRef.length() <= 255);
        byte[] key = issuerKey(issuer);
        jdbc.queryForObject("SELECT existing_user_through FROM oidc_subject_cutover WHERE id=1 FOR UPDATE", Long.class);
        if ("FIRST_ISSUER".equals(mode)) {
            require(userId == null && subject == null);
            var previous = jdbc.queryForList("SELECT evidence_ref FROM oidc_subject_new_issuer WHERE issuer_key=?", String.class, key);
            if (!previous.isEmpty()) { require(previous.equals(List.of(evidenceRef))); return; }
            require(jdbc.queryForObject("SELECT COUNT(*) FROM oidc_subject_binding WHERE issuer_key=?", Long.class, key) == 0);
            jdbc.update("INSERT INTO oidc_subject_new_issuer (issuer_key,evidence_ref) VALUES (?,?)", key, evidenceRef);
            return;
        }
        require("REVIEWED_BINDING".equals(mode) || "FIRST_ACCOUNT".equals(mode));
        long user = positiveId(userId);
        require(jdbc.queryForObject("SELECT COUNT(*) FROM `user` WHERE id=?", Long.class, user) == 1);
        if ("FIRST_ACCOUNT".equals(mode)) require(UUID.fromString(subject).toString().equals(subject));
        bind(jdbc, key, user, subjectKey(subject), mode, evidenceRef);
    }

    private static void bind(JdbcTemplate jdbc, byte[] issuer, long user, byte[] sub, String kind, String reference) {
        var matches = jdbc.query("SELECT user_id, subject_key FROM oidc_subject_binding WHERE issuer_key=? AND (user_id=? OR subject_key=?)",
                (rs, index) -> rs.getLong(1) == user && Arrays.equals(rs.getBytes(2), sub), issuer, user, sub);
        if (!matches.isEmpty()) { require(matches.equals(List.of(true))); return; }
        jdbc.update("INSERT INTO oidc_subject_binding (issuer_key,user_id,subject_key,source_kind,evidence_ref) VALUES (?,?,?,?,?)",
                issuer, user, sub, kind, reference);
    }

    private static byte[] issuerKey(String issuer) {
        URI uri = URI.create(issuer);
        byte[] key = issuer.getBytes(StandardCharsets.UTF_8);
        require(("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                && uri.getHost() != null && uri.getQuery() == null && uri.getFragment() == null && uri.getUserInfo() == null
                && key.length <= 2048);
        return key;
    }

    private static byte[] subjectKey(String sub) {
        require(sub != null && !sub.isEmpty() && sub.length() <= 255 && sub.chars().allMatch(c -> c >= 32 && c <= 126));
        return sub.getBytes(StandardCharsets.US_ASCII);
    }

    private static long positiveId(String value) {
        require(value != null && value.matches("[1-9][0-9]{0,18}"));
        return Long.parseLong(value);
    }

    private static void require(boolean value) {
        if (!value) throw new IllegalArgumentException("inconsistent permanent subject binding");
    }

    @Override public String getConfirmationMessage() { return "OIDC public subject bindings reconciled"; }
    @Override public void setUp() {}
    @Override public void setFileOpener(ResourceAccessor resources) {}
    @Override public ValidationErrors validate(Database database) { return new ValidationErrors(); }
}
