package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.adapter.web.pbac.JdbcHttpResourceBindingSource;
import com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyBundle;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Clock;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Local component comparison. All permission-source transactions release their shared locks by rollback. */
public class ResponseReadBench {
    private static final int CLIENTS = 4;

    public static void main(String[] args) throws Exception {
        String host = System.getenv("DB_HOST");
        if (!Set.of("localhost", "127.0.0.1").contains(host) || !"tiny_web".equals(System.getenv("DB_NAME"))) {
            throw new IllegalArgumentException("The local tiny_web dev database is required");
        }
        var config = new HikariConfig();
        config.setJdbcUrl("jdbc:mysql://" + host + ":" + System.getenv("DB_PORT") + "/tiny_web");
        config.setUsername(System.getenv("DB_USER"));
        config.setPassword(System.getenv("DB_PASSWORD"));
        config.setMaximumPoolSize(CLIENTS);
        config.setMinimumIdle(CLIENTS);
        config.setConnectionTimeout(5000);

        try (var data = new HikariDataSource(config)) {
            var registry = OperationRegistry.configured(new JdbcOperationConfiguration(data));
            var transaction = new TransactionTemplate(new DataSourceTransactionManager(data));
            transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
            transaction.setTimeout(8);
            if (List.of(args).equals(List.of("policy"))) {
                if (!"tiny_web".equals(new JdbcTemplate(data).queryForObject("SELECT DATABASE()", String.class)))
                    throw new IllegalStateException("Unexpected database");
                measureRelease(data, registry, transaction);
                return;
            }
            if (args.length != 0) throw new IllegalArgumentException("Expected no arguments or policy");
            var manager = TinyAuthorizationManager.persistent(new JdbcHttpResourceBindingSource(data, registry), Clock.systemUTC());
            var fence = new JdbcPlatformRoleGrantFence(data, ZoneId.of("Asia/Shanghai"), Clock.systemUTC());
            long subject = new JdbcTemplate(data).queryForObject("SELECT id FROM user WHERE username='platform_admin'", Long.class);
            IntSupplier routes = () -> manager.routes().size();
            IntSupplier roleSources = () -> transaction.execute(status -> {
                int count = fence.lockSources(subject).size();
                status.setRollbackOnly();
                return count;
            });

            measure("route", routes, 5, 0);
            measure("role", roleSources, 2, 0);
            for (int round = 1; round <= 3; round++) {
                measure("route", routes, 10, round);
                measure("role", roleSources, 4, round);
            }
        }
    }

    private static void measureRelease(HikariDataSource data, OperationRegistry registry,
                                       TransactionTemplate transaction) throws Exception {
        var releases = new JdbcPolicyReleaseStore(data, registry, Set.of());
        PolicyRelease expected = transaction.execute(status -> {
            status.setRollbackOnly();
            return releases.readActiveForExecution();
        });
        System.out.printf("policy-baseline epoch=%d policies=%d constraints=%d%n", expected.epoch(),
            expected.policies().size(), expected.platformConstraints().size());
        IntSupplier twice = () -> readRelease(releases, registry, transaction, expected, false);
        IntSupplier once = () -> readRelease(releases, registry, transaction, expected, true);
        for (int warmup = 0; warmup < 3; warmup++) {
            measure("twice", twice, 12, 0);
            measure("once", once, 12, 0);
        }
        for (int round = 1; round <= 6; round++) {
            if (round % 2 == 1) measure("twice", twice, 12, round);
            measure("once", once, 12, round);
            if (round % 2 == 0) measure("twice", twice, 12, round);
        }
    }

    private static int readRelease(JdbcPolicyReleaseStore releases, OperationRegistry registry,
                                   TransactionTemplate transaction, PolicyRelease expected, boolean reuse) {
        return transaction.execute(status -> {
            status.setRollbackOnly();
            PolicyRelease release;
            PolicyBundle bundle;
            if (reuse) {
                var validated = releases.readValidatedActiveForExecution(registry, Set.of());
                release = validated.release();
                bundle = validated.bundle();
            } else {
                release = releases.readActiveForExecution();
                bundle = release.compile(registry, Set.of());
            }
            if (!expected.equals(release) || bundle.epoch() != release.epoch()
                    || !bundle.platformConstraints().equals(release.platformConstraints()))
                throw new IllegalStateException("Policy definitions, epoch, or constraints changed");
            return release.policies().size();
        });
    }

    private static void measure(String name, IntSupplier operation, int perClient, int round) throws Exception {
        var ready = new CountDownLatch(CLIENTS);
        var gate = new CountDownLatch(1);
        int expected = operation.getAsInt();
        var times = new ArrayList<Long>();
        try (var pool = Executors.newFixedThreadPool(CLIENTS)) {
            List<Future<List<Long>>> results = new ArrayList<>();
            for (int client = 0; client < CLIENTS; client++) {
                results.add(pool.submit(() -> {
                    ready.countDown();
                    gate.await();
                    var samples = new ArrayList<Long>();
                    for (int sample = 0; sample < perClient; sample++) {
                        long start = System.nanoTime();
                        if (operation.getAsInt() != expected) throw new IllegalStateException("Result count changed");
                        samples.add(System.nanoTime() - start);
                    }
                    return samples;
                }));
            }
            ready.await();
            long start = System.nanoTime();
            gate.countDown();
            for (var result : results) times.addAll(result.get(45, TimeUnit.SECONDS));
            double seconds = (System.nanoTime() - start) / 1e9;
            times.sort(Comparator.naturalOrder());
            if (round == 0) return;
            int count = times.size();
            double p50 = (times.get((count - 1) / 2) + times.get(count / 2)) / 2e6;
            double p95 = times.get((int) Math.ceil(count * .95) - 1) / 1e6;
            System.out.printf(Locale.ROOT,
                    "%s round=%d concurrency=%d ok=%d rows=%d seconds=%.4f throughput=%.2f p50ms=%.2f p95ms=%.2f%n",
                    name, round, CLIENTS, count, expected, seconds, count / seconds, p50, p95);
        }
    }
}
