package com.tiny.platform.examples.mysql;

import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import com.tiny.platform.examples.mysql.infrastructure.*;
import org.springframework.jdbc.core.JdbcTemplate;

/** Fixture/DB assertions for the separate real Perl process; no scheduling state is manufactured. */
public final class ExampleExportProbe {
    public static void main(String[] args) throws Exception {
        var source = ExampleDatabase.connect(System.getenv("PROBE_URL"), System.getenv("PROBE_USER"), System.getenv("PROBE_PASSWORD"));
        var business = new ExampleStore(source);
        var jdbc = new JdbcTemplate(source);
        for (String name : java.util.List.of("e2e_unload_77778888", "e2e_unload_88889999")) {
            var scope = new DatasetIdentity(null, name);
            if (args[0].equals("prepare")) {
                business.seed(scope, name.endsWith("9999") ? ExampleStore.Fixture.EMPTY : ExampleStore.Fixture.CHANGED);
                business.prepare(scope); business.increment(scope); business.full(scope);
            } else if (args[0].equals("verify")) {
                boolean empty = name.endsWith("9999");
                if (business.count("example_export_full", scope) != (empty ? 0 : 100)
                        || business.count("example_export_increment", scope) != (empty ? 0 : 20)) throw new AssertionError("Export snapshot rows");
                Long ready = jdbc.queryForObject("SELECT COUNT(*) FROM `example_export_batch` WHERE `tenant_id` IS NULL AND `dataset_key`=? AND `state`='FILE_READY'", Long.class, name);
                if (ready != 2) throw new AssertionError("Missing FILE_READY batch");
            } else if (args[0].equals("cleanup")) business.cleanup(scope);
            else throw new IllegalArgumentException("Unknown probe action");
        }
        System.out.println("PASS Perl export DB " + args[0]);
    }
}
