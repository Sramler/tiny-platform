package com.tiny.platform.core.oauth.config;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.tiny.platform.core.oauth.security.JdbcOidcSubjectBindings;
import com.tiny.platform.migration.OidcSubjectBindingMigration;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import liquibase.database.core.H2Database;
import liquibase.database.jvm.JdbcConnection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;

class OidcSubjectBindingMigrationTest {
    private static final String ISSUER = "https://issuer.example/platform";
    private OidcSubjectDatabaseFixture database;
    private JdbcTemplate jdbc;
    private JdbcOidcSubjectBindings subjects;
    private final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach void create() throws Exception {
        database = new OidcSubjectDatabaseFixture();
        jdbc = database.jdbc;
        subjects = new JdbcOidcSubjectBindings(database.source);
        jdbc.execute("INSERT INTO `user` (id) VALUES (7),(8)");
        jdbc.execute("INSERT INTO oauth2_registered_client VALUES ('first','client-one'),('second','client-two')");
    }

    @AfterEach void close() throws Exception { database.close(); }

    @Test void migratesIssuedPublicSubjectsAndProtectsAccountsWithoutRetainedEvidence() throws Exception {
        receipt("first-grant", "first", "client-one", 7, "OldName");
        receipt("second-grant", "second", "client-two", 7, "OldName");
        jdbc.update("UPDATE oauth2_authorization SET access_token_value=oidc_id_token_value, access_token_metadata=oidc_id_token_metadata, oidc_id_token_value=NULL, oidc_id_token_metadata=NULL WHERE id='second-grant'");
        jdbc.update("INSERT INTO oauth2_authorization (id,registered_client_id) VALUES ('no-id-token','first')");
        migrate();
        assertThat(subjects.resolve(ISSUER, 7)).isEqualTo("OldName");
        assertThat(subjects.resolve(ISSUER, 7)).isEqualTo("OldName");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM oidc_subject_binding", Integer.class)).isEqualTo(1);
        assertThatThrownBy(() -> subjects.resolve(ISSUER, 8)).isInstanceOf(OAuth2AuthenticationException.class);
        jdbc.update("INSERT INTO `user` (id) VALUES (9)");
        try (var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> subjects.resolve(ISSUER, 9));
            var second = threads.submit(() -> subjects.resolve(ISSUER, 9));
            assertThat(first.get()).isEqualTo(second.get()).isEqualTo(subjects.resolve(ISSUER, 9));
        }
        assertThat(subjects.resolve("https://issuer.example/tenant", 9)).isNotEqualTo(subjects.resolve(ISSUER, 9));
    }

    @Test void reviewedLinkageAndNewIssuerAreIdempotentAndCannotReassignAnExistingSubject() throws Exception {
        migrate();
        review("REVIEWED_BINDING", ISSUER, "7", "ExternalCase");
        review("REVIEWED_BINDING", ISSUER, "7", "ExternalCase");
        assertThatThrownBy(() -> review("REVIEWED_BINDING", ISSUER, "8", "ExternalCase")).hasMessageContaining("review");
        assertThatThrownBy(() -> review("REVIEWED_BINDING", ISSUER, "7", "Changed")).hasMessageContaining("review");
        var fresh = "63c3897c-0200-4b60-bece-ac7616d8d18c";
        review("FIRST_ACCOUNT", ISSUER, "8", fresh);
        assertThat(subjects.resolve(ISSUER, 8)).isEqualTo(fresh);
        String newIssuer = "https://new.example/platform";
        review("FIRST_ISSUER", newIssuer, null, null);
        review("FIRST_ISSUER", newIssuer, null, null);
        assertThat(subjects.resolve(newIssuer, 7)).isNotEqualTo("ExternalCase");
    }

    @Test void conflictingIssuedSubjectsRollBackAllBackfillRows() throws Exception {
        receipt("one", "first", "client-one", 7, "OldName");
        receipt("two", "second", "client-two", 7, "AnotherName");
        assertThatThrownBy(this::migrate).hasStackTraceContaining("conflicting stored grant");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM oidc_subject_binding", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM oidc_subject_cutover", Integer.class)).isZero();
    }

    @Test void missingOriginalLinkCannotBeRecoveredFromUsernameOrClient() throws Exception {
        receipt("missing", "first", "client-one", 7, "OldName");
        jdbc.update("UPDATE oauth2_authorization SET attributes=NULL WHERE id='missing'");
        assertThatThrownBy(this::migrate).hasStackTraceContaining("incomplete or conflicting stored grant");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM oidc_subject_binding", Integer.class)).isZero();
    }

    private record IdTokenClient(List<String> aud, String azp) {}

    @Test void importsSingleAudienceWithoutAuthorizedPartyAndMultipleAudiencesWithMatchingParty() throws Exception {
        var single = new IdTokenClient(List.of("client-one"), null);
        var multiple = new IdTokenClient(List.of("api.example", "client-two"), "client-two");
        receipt("single", "first", "client-one", 7, "old-one", single, single);
        receipt("multiple", "second", "client-two", 8, "old-two", multiple, multiple);
        migrate();
        assertThat(subjects.resolve(ISSUER, 7)).isEqualTo("old-one");
        assertThat(subjects.resolve(ISSUER, 8)).isEqualTo("old-two");
    }

    private static Stream<Arguments> invalidIdTokenClients() {
        var validSingle = new IdTokenClient(List.of("client-one"), null);
        var wrongAudience = new IdTokenClient(List.of("client-two"), "client-one");
        var wrongParty = new IdTokenClient(List.of("client-one"), "client-two");
        var multipleWithoutParty = new IdTokenClient(List.of("client-one", "api.example"), null);
        var multiple = new IdTokenClient(List.of("client-one", "api.example"), "client-one");
        return Stream.of(
                Arguments.of(wrongAudience, wrongAudience),
                Arguments.of(wrongParty, wrongParty),
                Arguments.of(multipleWithoutParty, multipleWithoutParty),
                Arguments.of(validSingle, new IdTokenClient(List.of("client-one"), "client-one")),
                Arguments.of(multiple, new IdTokenClient(List.of("client-one", "other.example"), "client-one")));
    }

    @ParameterizedTest
    @MethodSource("invalidIdTokenClients")
    void rejectsAmbiguousOrInconsistentIdTokenClient(IdTokenClient signed, IdTokenClient stored) throws Exception {
        receipt("bad-party", "first", "client-one", 7, "old-one", signed, stored);
        assertThatThrownBy(this::migrate).hasStackTraceContaining("conflicting stored grant bad-party");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM oidc_subject_binding", Integer.class)).isZero();
    }

    private void receipt(String id, String registration, String client, long user, String sub) throws Exception {
        var party = new IdTokenClient(List.of(client), client);
        receipt(id, registration, client, user, sub, party, party);
    }

    private void receipt(String id, String registration, String client, long user, String sub,
                         IdTokenClient signed, IdTokenClient recorded) throws Exception {
        var claims = new JWTClaimsSet.Builder().issuer(ISSUER).subject(sub)
                .audience(signed.aud()).claim("client_id", client).claim("userId", user);
        if (signed.azp() != null) claims.claim("azp", signed.azp());
        var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims.build());
        jwt.sign(new RSASSASigner(new RSAKeyGenerator(2048).generate()));
        var storedClaims = new HashMap<String, Object>(Map.of("iss", List.of("java.net.URL", ISSUER), "sub", sub,
                "client_id", client, "aud", List.of("java.util.ArrayList", recorded.aud()),
                "userId", List.of("java.lang.Long", Long.toString(user))));
        if (recorded.azp() != null) storedClaims.put("azp", recorded.azp());
        String original = json.writeValueAsString(Map.of("schema", 1, "authorizationId", id, "subjectId", Long.toString(user)));
        jdbc.update("INSERT INTO oauth2_authorization (id,registered_client_id,attributes,oidc_id_token_value,oidc_id_token_metadata) VALUES (?,?,?,?,?)", id, registration,
                json.writeValueAsBytes(Map.of("tiny.originalAuthenticationGrant.v1", original)),
                jwt.serialize().getBytes(StandardCharsets.US_ASCII), json.writeValueAsBytes(Map.of("metadata.token.claims", storedClaims)));
    }

    private void migrate() throws Exception {
        database.migrate();
    }

    private void review(String mode, String issuer, String id, String sub) throws Exception {
        try (var connection = database.source.getConnection()) {
            var h2 = new H2Database();
            h2.setConnection(new JdbcConnection(connection));
            var change = new OidcSubjectBindingMigration();
            change.setMode(mode);
            change.setIssuer(issuer);
            change.setUserId(id);
            change.setSubject(sub);
            change.setEvidenceRef("fixture-review");
            change.execute(h2);
            connection.commit();
        }
    }
}
