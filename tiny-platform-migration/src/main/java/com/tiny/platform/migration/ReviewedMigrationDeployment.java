package com.tiny.platform.migration;

import java.io.IOException;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/** Deployment evidence packaged separately from the reviewed migration plan. */
final class ReviewedMigrationDeployment {
    private ReviewedMigrationDeployment() {}

    static boolean matches(String migration, String formalUuid, String configurationDigest,
                           Map<String, Object> deployment) {
        if ("tiny_web".equals(deployment.get("databaseName"))) {
            return formalUuid.equals(deployment.get("serverUuid"));
        }
        try (var source = ReviewedMigrationDeployment.class.getResourceAsStream(migration + "-deployment-review.json")) {
            if (source == null) {
                return false;
            }
            var review = JsonMapper.builder().build().readTree(source);
            String database = review.path("database").asText();
            String uuid = review.path("serverUuid").asText();
            return review.path("schemaVersion").asInt() == 1
                && migration.equals(review.path("migration").asText())
                && configurationDigest.equals(review.path("configurationDigest").asText())
                && database.matches("tp_pbac_[a-f0-9]{32}")
                && uuid.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
                && database.equals(deployment.get("databaseName"))
                && uuid.equals(deployment.get("serverUuid"));
        } catch (IOException failure) {
            throw new IllegalStateException("Reviewed deployment document unavailable", failure);
        }
    }
}
