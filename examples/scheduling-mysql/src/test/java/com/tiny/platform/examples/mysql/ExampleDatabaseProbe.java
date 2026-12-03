package com.tiny.platform.examples.mysql;

import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import com.tiny.platform.examples.mysql.infrastructure.ExampleDatabase;
import com.tiny.platform.examples.mysql.infrastructure.ExampleStore;
import javax.sql.DataSource;

/** Explicit real MySQL probe, excluded from default unit tests. */
public final class ExampleDatabaseProbe {
    public static void main(String[] args) throws Exception {
        DataSource source = ExampleDatabase.connect(System.getenv("PROBE_URL"), System.getenv("PROBE_USER"), System.getenv("PROBE_PASSWORD"));
        if (args.length == 1 && args[0].equals("migrate")) {
            ExampleDatabase.migrate(source);
            System.out.println("PASS migration");
            return;
        }
        ExampleStore store = new ExampleStore(source);
        if (args.length == 2 && args[0].equals("seed-platform")) {
            DatasetIdentity fixture = new DatasetIdentity(null, args[1]);
            store.seed(fixture); // Deliberately rejects an existing dataset; never resets live work.
            if (store.count("example_business", fixture) != 100 || store.count("example_change", fixture) != 24) {
                throw new AssertionError("Persistent fixture initialization failed");
            }
            System.out.println("PASS retained platform fixture " + fixture.key());
            return;
        }
        DatasetIdentity platform = new DatasetIdentity(null, "e2e_unload_12345678");
        DatasetIdentity tenant = new DatasetIdentity(11L, "e2e_unload_12345678");
        DatasetIdentity empty = new DatasetIdentity(null, "e2e_unload_87654321");
        DatasetIdentity unchanged = new DatasetIdentity(null, "e2e_unload_11223344");
        try {
            store.seed(platform);
            store.seed(tenant);
            store.seed(empty, ExampleStore.Fixture.EMPTY);
            store.seed(unchanged, ExampleStore.Fixture.UNCHANGED);
            if (store.count("example_business", platform) != 100 || store.count("example_change", platform) != 24) {
                throw new AssertionError("Unexpected fixture");
            }
            try {
                store.prepare(new DatasetIdentity(12L, platform.key()));
                throw new AssertionError("Cross-scope dataset accepted");
            } catch (IllegalStateException expected) {
                System.out.println("PASS unknown tenant denied");
            }
            store.prepare(platform);
            store.increment(platform);
            var first = store.full(platform);
            store.increment(platform);
            var second = store.full(platform);
            if (!first.equals(second) || !Long.valueOf(100).equals(second.get("rows"))
                    || !Long.valueOf(110000).equals(second.get("amountCent"))
                    || store.count("example_increment", platform) != 20 || store.count("example_full", tenant) != 0) {
                throw new AssertionError("Business totals, idempotency or scope isolation failed");
            }
            for (DatasetIdentity boundary : java.util.List.of(empty, unchanged)) {
                store.prepare(boundary);
                store.increment(boundary);
                var result = store.full(boundary);
                long expected = boundary.equals(empty) ? 0 : 100;
                if (store.count("example_increment", boundary) != 0
                        || !Long.valueOf(expected).equals(result.get("rows"))) {
                    throw new AssertionError("Empty/unchanged snapshot incorrect");
                }
            }
            System.out.println("PASS 24 events, 20 increments, 100 full rows, 110000 cents, idempotency, empty/unchanged day");
        } finally {
            for (DatasetIdentity fixture : java.util.List.of(platform, tenant, empty, unchanged)) {
                if (store.count("example_dataset", fixture) > 0) {
                    store.cleanup(fixture);
                }
            }
        }
        if (store.count("example_dataset", platform) != 0 || store.count("example_business", tenant) != 0) {
            throw new AssertionError("Fixture residue");
        }
        System.out.println("PASS symmetric fixture cleanup");
    }
}
