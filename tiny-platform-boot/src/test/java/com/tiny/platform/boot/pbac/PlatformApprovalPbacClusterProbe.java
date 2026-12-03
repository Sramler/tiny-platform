package com.tiny.platform.boot.pbac;

import java.lang.reflect.InvocationTargetException;
import java.util.Arrays;
import java.util.Comparator;
import org.junit.jupiter.api.Test;

/** Runs the real application/PEP/MySQL fixture in an isolated cluster pod, never the business DB. */
public final class PlatformApprovalPbacClusterProbe {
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
                if(statement.executeUpdate("DELETE FROM role_permission WHERE permission_id IN(941,942,955,961)")!=4)
                    throw new IllegalStateException("Expected two task activation grants");
                statement.executeUpdate("UPDATE pbac_probe_control SET stage='ACTIVATION_REVOKED' WHERE id=1");
                connection.commit();
                long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
                while(true){
                    boolean checked;
                    try(var rows=statement.executeQuery("SELECT stage FROM pbac_probe_control WHERE id=1 FOR UPDATE")){
                        checked=rows.next()&&"ACTIVATION_CHECKED".equals(rows.getString(1));
                    }
                    connection.commit();
                    if(checked)break;
                    if(System.nanoTime()>=deadline)throw new IllegalStateException("Activation revocation not observed");
                    Thread.sleep(100);
                }
                if (statement.executeUpdate("UPDATE role_assignment SET status='REVOKED' WHERE id=1 AND status='ACTIVE'") != 1) {
                    throw new IllegalStateException("Expected active fixture source");
                }
                if(statement.executeUpdate("UPDATE role_assignment SET status='REVOKED' WHERE id=70001 AND status='ACTIVE'")!=1)
                    throw new IllegalStateException("Expected active tenant member source");
                statement.executeUpdate("UPDATE pbac_probe_control SET stage='REVOKED' WHERE id=1");
                connection.commit();
            } catch (Exception failure) { connection.rollback(); throw failure; }
        }
        System.out.println("PASS BUSINESS SHARED remote source revocation committed");
    }

    public static void main(String[] args) throws Exception {
        String prefix = System.getenv("PBAC_TEST_DATABASE_PREFIX");
        if (prefix == null || !prefix.matches("tp_pbac_[a-f0-9]{16}_")) {
            throw new IllegalArgumentException("Cluster probe requires a uniquely owned database namespace");
        }
        if (args.length == 1 && args[0].equals("observe-revocation")) {
            var fixture = new PlatformApprovalPbacExecutionMySqlIT();
            try { fixture.setup(); fixture.observeCrossNodeRevocation(); }
            finally { fixture.cleanup(); }
            return;
        }
        if (args.length == 2 && args[0].equals("revoke")) {
            revoke(prefix, args[1]);
            return;
        }
        int batch=0,batches=1;
        if(args.length==3&&args[0].equals("batch")){batch=Integer.parseInt(args[1]);batches=Integer.parseInt(args[2]);if(batches<1||batches>64||batch<0||batch>=batches)throw new IllegalArgumentException("Invalid probe batch");}
        else if(args.length!=0)throw new IllegalArgumentException("Unknown probe mode");
        var tests = Arrays.stream(PlatformApprovalPbacExecutionMySqlIT.class.getDeclaredMethods())
            .filter(method -> method.isAnnotationPresent(Test.class))
            .sorted(Comparator.comparing(java.lang.reflect.Method::getName)).toList();
        if (tests.isEmpty()) { throw new IllegalStateException("No application tests found"); }
        int completed = 0;
        for (int index=0;index<tests.size();index++) {
            if(index%batches!=batch)continue;
            var test=tests.get(index);
            var fixture = new PlatformApprovalPbacExecutionMySqlIT();
            try {
                fixture.setup();
                test.invoke(fixture);
                completed++;
                System.out.println("PASS BUSINESS " + test.getName());
            } catch (InvocationTargetException failure) {
                throw new IllegalStateException("Business scenario failed: " + test.getName(), failure.getCause());
            } finally { try{fixture.cleanup();}finally{org.mockito.Mockito.framework().clearInlineMocks();} }
        }
        if(batches==1)System.out.println("PASS BUSINESS TOTAL " + completed);
        else System.out.println("PASS BUSINESS BATCH "+batch+"/"+batches+" COUNT "+completed);
    }
}
