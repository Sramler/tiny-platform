package com.tiny.platform.deployment;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.integration.spring.SpringLiquibase;
import liquibase.resource.ResourceAccessor;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** One reviewed dev deployment. The public application master never includes this change. */
public final class RetiredOAuthConsents implements CustomTaskChange {
    private static final String ARCHIVE_PROPERTY = "tiny.dev.oauth.retiredConsentArchive";
    private static final String ARCHIVE_SHA256 = "9bfdcbb665d0942bc78ffba657cde77bba0726b5676cc14fac6dfe6c8296adc9";
    private static final String DEV_SERVER_UUID = "dc67ad14-9914-11f0-8286-9863279b9310";
    private static final String CHANGELOG = "classpath:deploy/local-dev/oauth-retired-consents-20261203/cleanup.xml";
    private static final Map<String, String> REVIEWED = Map.of(
            "170140f5-cc76-46c1-b737-efd5f75e812f", "e047b27444925639aa49aaab7fdd3ba4a505caf84801f9e87fc95366deef3369",
            "35b3847b-267f-4571-b089-223db4c8a2f9", "519e43084097cabdf26a93f0d9bf7877225895810a8f5f6f76218529bc2fcd3e",
            "3780b3df-e881-4ddf-834b-3def9431357d", "cd69eaab699045dd71dc30c0b5a7916caf8869ee697761193e24595169303d57",
            "873cab0b-ccfd-48da-81c1-aff8a0e95a18", "70e101c2d5f3b0a911bf4ba57aebdd40be216fc81e7645d9e9fa630bb4f35ee5",
            "8b4bdcd1-b862-440b-91b1-a5f2bc632b4a", "07f66c7593bf50c0854b7607f8d3182aa7e1e672c4926e44dade45e68b202212",
            "cb5a7113-8cab-4a67-a577-c96a147bd3d5", "a33d55ccbef112a9799e47c0b2be87f532ed536c2a4d8dd47b3b77c0362d9c58");
    // All three columns are VARCHAR. MySQL HEX(string) encodes the stored string bytes.
    private static final String ROW_DIGEST = "LOWER(SHA2(CONCAT('v1|',HEX(registered_client_id),'|',"
            + "HEX(principal_name),'|',HEX(authorities)),256))";

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Expected the reviewed September SQL archive path.");
        System.setProperty(ARCHIVE_PROPERTY, args[0]);
        verifyArchive();
        String host = System.getenv("DB_HOST");
        if (!Set.of("localhost", "127.0.0.1").contains(host == null ? "" : host)
                || !"tiny_web".equals(System.getenv("DB_NAME"))) {
            throw new IllegalStateException("The target must be the local dev tiny_web database.");
        }
        int port = Integer.parseInt(System.getenv("DB_PORT"));
        var source = new DriverManagerDataSource("jdbc:mysql://" + host + ":" + port + "/tiny_web",
                System.getenv("DB_USER"), System.getenv("DB_PASSWORD"));
        try (var connection = source.getConnection()) {
            verifyTarget(connection);
        }
        var upgrade = new SpringLiquibase();
        upgrade.setDataSource(source);
        upgrade.setChangeLog(CHANGELOG);
        upgrade.afterPropertiesSet();
    }

    private static void verifyArchive() throws Exception {
        String location = System.getProperty(ARCHIVE_PROPERTY);
        if (location == null) throw new IllegalStateException("Reviewed recovery archive required.");
        Path archive = Path.of(location);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = Files.newInputStream(archive, LinkOption.NOFOLLOW_LINKS);
             var checked = new DigestInputStream(input, digest)) {
            checked.transferTo(OutputStream.nullOutputStream());
        }
        if (!HexFormat.of().formatHex(digest.digest()).equals(ARCHIVE_SHA256)) {
            throw new IllegalStateException("Recovery archive fingerprint mismatch.");
        }
    }

    private static void verifyTarget(Connection connection) throws SQLException {
        if (!"MySQL".equals(connection.getMetaData().getDatabaseProductName())) {
            throw new SQLException("MySQL dev instance required.");
        }
        try (var stmt = connection.createStatement();
             var rows = stmt.executeQuery("SELECT DATABASE(), @@server_uuid, @@session.transaction_isolation")) {
            if (!rows.next() || !"tiny_web".equals(rows.getString(1)) || !DEV_SERVER_UUID.equals(rows.getString(2))
                    || !Set.of("REPEATABLE-READ", "SERIALIZABLE").contains(rows.getString(3))) {
                throw new SQLException("Dev database identity or gap-locking isolation mismatch.");
            }
        }
    }

    @Override
    public void execute(Database database) throws CustomChangeException {
        try {
            Connection connection = ((JdbcConnection) database.getConnection()).getUnderlyingConnection();
            verifyTarget(connection);
            if (connection.getAutoCommit()) throw new SQLException("Liquibase transaction required.");
            verifyArchive();
            removeReviewed(connection, REVIEWED);
        } catch (Exception failure) {
            throw new CustomChangeException("Retired OAuth consent reconciliation failed.", failure);
        }
    }

    static void removeReviewed(Connection connection, Map<String, String> reviewed) throws SQLException {
        String placeholders = String.join(",", Collections.nCopies(reviewed.size(), "?"));
        // At InnoDB RR/SERIALIZABLE, locking reads also protect the absent registration/grant/receipt ranges.
        for (String target : new String[]{"oauth2_registered_client WHERE id", "oauth2_authorization WHERE registered_client_id",
                "pbac_oauth_client_format_migration_receipt WHERE registered_client_id"}) {
            try (var query = connection.prepareStatement("SELECT 1 FROM " + target + " IN (" + placeholders + ") FOR UPDATE")) {
                bindIds(query, reviewed);
                try (var found = query.executeQuery()) {
                    if (found.next()) throw new SQLException("A reviewed registration now has a client, grant or format receipt.");
                }
            }
        }
        Set<String> seen = new HashSet<>();
        try (var query = connection.prepareStatement("SELECT registered_client_id," + ROW_DIGEST
                + " FROM oauth2_authorization_consent WHERE registered_client_id IN (" + placeholders + ") FOR UPDATE")) {
            bindIds(query, reviewed);
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    String id = rows.getString(1);
                    if (!seen.add(id) || !rows.getString(2).equals(reviewed.get(id))) {
                        throw new SQLException("Consent count or content differs from review.");
                    }
                }
            }
        }
        if (!seen.equals(reviewed.keySet())) throw new SQLException("A reviewed consent is missing.");
        // Check engines after taking metadata locks on all four tables and before mutating any row.
        try (var query = connection.createStatement(); var rows = query.executeQuery("""
                SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND engine='InnoDB'
                  AND table_name IN ('oauth2_registered_client','oauth2_authorization',
                                     'pbac_oauth_client_format_migration_receipt','oauth2_authorization_consent')
                """)) {
            if (!rows.next() || rows.getInt(1) != 4) throw new SQLException("Four transactional InnoDB tables required.");
        }
        try (var delete = connection.prepareStatement("DELETE FROM oauth2_authorization_consent WHERE registered_client_id=? AND "
                + ROW_DIGEST + "=?")) {
            for (var row : reviewed.entrySet()) {
                delete.setString(1, row.getKey());
                delete.setString(2, row.getValue());
                if (delete.executeUpdate() != 1) throw new SQLException("Consent no longer matches the reviewed row.");
            }
        }
    }

    private static void bindIds(PreparedStatement query, Map<String, String> reviewed) throws SQLException {
        int parameter = 1;
        for (String id : reviewed.keySet()) query.setString(parameter++, id);
    }

    @Override public String getConfirmationMessage() { return "Removed six reviewed retired OAuth consent rows."; }
    @Override public ValidationErrors validate(Database database) { return new ValidationErrors(); }
    @Override public void setUp() {}
    @Override public void setFileOpener(ResourceAccessor fileOpener) {}
}
