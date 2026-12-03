package com.tiny.platform.boot.pbac;

import java.lang.reflect.InvocationTargetException;
import java.util.Arrays;
import java.util.Comparator;
import org.junit.jupiter.api.Test;

/** Real workflow lifecycle and transaction checks, restricted to this run's isolated schemas. */
public final class WorkflowTaskPbacClusterProbe {
    private static void revoke(String prefix, String database) throws Exception {
        if (!database.matches(java.util.regex.Pattern.quote(prefix) + "[a-f0-9]{32}")) {
            throw new IllegalArgumentException("Only this probe namespace may be changed");
        }
        String url = "jdbc:mysql://" + System.getenv("DB_HOST") + ":" + System.getenv("DB_PORT") + "/" + database
            + "?allowPublicKeyRetrieval=true&useSSL=false&connectTimeout=5000&socketTimeout=30000";
        try (var connection = java.sql.DriverManager.getConnection(url, System.getenv("DB_USER"), System.getenv("DB_PASSWORD"))) {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                try (var rows = statement.executeQuery("SELECT stage FROM pbac_probe_control WHERE id=1 FOR UPDATE")) {
                    if (!rows.next() || !"READY".equals(rows.getString(1))) { throw new IllegalStateException("Observer not ready"); }
                }
                if (statement.executeUpdate("UPDATE role_assignment SET status='REVOKED' WHERE id=10 AND status='ACTIVE'") != 1) {
                    throw new IllegalStateException("Expected active fixture source");
                }
                statement.executeUpdate("UPDATE pbac_probe_control SET stage='REVOKED' WHERE id=1");
                connection.commit();
            } catch (Exception failure) { connection.rollback(); throw failure; }
        }
        System.out.println("PASS BUSINESS SHARED remote source revocation committed");
    }

    public static void main(String[] args) throws Exception {
        String prefix = System.getenv("PBAC_TEST_DATABASE_PREFIX");
        if (prefix == null || !prefix.matches("tp_pbac_[a-f0-9]{16}_")) {
            throw new IllegalArgumentException("An owned cluster probe namespace is required");
        }
        if (args.length == 1 && args[0].equals("observe-revocation")) {
            var fixture = new WorkflowTaskClaimPbacMySqlIT();
            try { fixture.setup(); fixture.observeCrossNodeRevocation(); }
            finally { fixture.cleanup(); }
            return;
        }
        if (args.length == 2 && args[0].equals("revoke")) {
            revoke(prefix, args[1]);
            return;
        }
        if (args.length != 0) throw new IllegalArgumentException("Unknown probe mode");
        var tests = Arrays.stream(WorkflowTaskClaimPbacMySqlIT.class.getDeclaredMethods())
            .filter(method -> method.isAnnotationPresent(Test.class))
            .sorted(Comparator.comparing(java.lang.reflect.Method::getName)).toList();
        if (tests.isEmpty()) throw new IllegalStateException("No workflow scenarios");
        int completed = 0;
        for (var test : tests) {
            var fixture = new WorkflowTaskClaimPbacMySqlIT();
            try {
                fixture.setup(); test.invoke(fixture); completed++;
                System.out.println("PASS BUSINESS " + test.getName());
            } catch (InvocationTargetException failure) {
                throw new IllegalStateException("Workflow scenario failed: " + test.getName(), failure.getCause());
            } finally { fixture.cleanup(); }
        }
        System.out.println("PASS BUSINESS TOTAL " + completed);
    }
}
