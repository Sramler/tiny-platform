package com.tiny.platform.examples.mysql;

import com.tiny.platform.examples.mysql.infrastructure.*;
import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import com.tiny.platform.infrastructure.scheduling.service.*;
import java.nio.file.Path;
import java.util.Map;

/** Real cross-node SSH probe; the platform worker/chain is not part of this component test. */
public final class ExampleSshProbe {
    public static void main(String[] args) throws Exception {
        var source=ExampleDatabase.connect(System.getenv("PROBE_URL"),System.getenv("PROBE_USER"),System.getenv("PROBE_PASSWORD"));
        var store=new ExampleStore(source);
        var scope=new DatasetIdentity(null,"e2e_unload_88990011");
        var key=Path.of("/tmp/example/ssh-client.pem");
        var handler=new SshExportHandler(args[1],2222,args[2],key,null);
        if (args[0].equals("submit")) {
            store.seed(scope); store.prepare(scope); store.increment(scope); store.full(scope);
            try {
                new SshExportHandler(args[1],2222,"SHA256:"+"A".repeat(43),key,null)
                        .query(201L,1,null,"ssh_job_201_1");
                throw new AssertionError("Untrusted SSH host accepted");
            } catch (java.io.IOException expected) { }
            var observation=handler.submit(new JobHandler.Invocation(201L,1,SchedulingExecutionContext.builder().build(),null),Map.of("dataset",scope.key()));
            if (observation.phase()!=JobHandler.Phase.ACCEPTED) throw new AssertionError("SSH submit not accepted");
            System.out.println("PASS SSH submit and wrong-host-key rejection; client process exits now");
        } else if (args[0].equals("verify")) {
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
            JobHandler.Observation state;
            do {
                state=handler.query(201L,1,null,"ssh_job_201_1");
                if (state.phase().terminal()) break;
                Thread.sleep(100);
            } while (System.nanoTime()<deadline);
            if (state.phase()!=JobHandler.Phase.SUCCESS || ((Number)((Map<?,?>)state.result()).get("rows")).longValue()!=100)
                throw new AssertionError("SSH full export did not succeed");
            var repeated=handler.submit(new JobHandler.Invocation(201L,1,SchedulingExecutionContext.builder().build(),null),Map.of("dataset",scope.key()));
            if (!state.equals(repeated)) throw new AssertionError("Repeated SSH submit changed result");
            if (store.count("example_export_full",scope)!=100) throw new AssertionError("Missing MySQL export snapshot");
            try { handler.query(201L,1,11L,"ssh_job_201_1"); throw new AssertionError("Cross scope accepted"); }
            catch (SecurityException expected) { }
            try { handler.query(201L,2,null,"ssh_job_201_1"); throw new AssertionError("Wrong attempt accepted"); }
            catch (SecurityException expected) { }
            String secret = java.util.UUID.randomUUID().toString();
            var invocation = new JobHandler.Invocation(301L, 1, SchedulingExecutionContext.builder().build(), null);
            Map<String,Object> parameters = Map.of("dataset", scope.key(), "exportInstanceId", 201L, "exportAttempt", 1);
            JobHandler.Observation delivered;
            try (var receiver = new ExampleReceiptHttp(new ExampleReceiptStore(source), null, secret)) {
                var delivery = new HttpDeliveryHandler(receiver.deliveryEndpoint(), secret, null, handler);
                var accepted = delivery.submit(invocation, parameters);
                if (accepted.phase() != JobHandler.Phase.ACCEPTED) throw new AssertionError("Missing durable ACCEPTED");
                long until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
                do {
                    delivered = delivery.query(301L, 1, null, accepted.remoteId());
                    if (delivered.phase().terminal()) break;
                    Thread.sleep(100);
                } while (System.nanoTime() < until);
                if (delivered.phase() != JobHandler.Phase.SUCCESS) throw new AssertionError("Async delivery incomplete");
            }
            try (var receiver = new ExampleReceiptHttp(new ExampleReceiptStore(source), null, secret)) {
                var delivery = new HttpDeliveryHandler(receiver.deliveryEndpoint(), secret, null, handler);
                if (!delivered.equals(delivery.query(301L, 1, null, delivered.remoteId()))
                        || !delivered.equals(delivery.submit(invocation, parameters))) throw new AssertionError("Restart/duplicate changed terminal result");
                try { delivery.query(301L, 2, null, delivered.remoteId()); throw new AssertionError("Wrong delivery attempt accepted"); }
                catch (SecurityException expected) { }
            }
            DeliveryCallbackChecks.verify(source, handler, scope, parameters);
            var jdbc = new org.springframework.jdbc.core.JdbcTemplate(source);
            Long amount = jdbc.queryForObject("SELECT SUM(amount_cent) FROM example_received_row WHERE tenant_id IS NULL AND dataset_key=?", Long.class, scope.key());
            Long equal = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM example_received_row r JOIN example_export_full e
                      ON r.tenant_id <=> e.tenant_id AND r.dataset_key=e.dataset_key AND r.business_id=e.business_id
                    WHERE r.tenant_id IS NULL AND r.dataset_key=? AND r.amount_cent=e.amount_cent
                      AND r.text_value <=> e.text_value AND r.operation=e.operation
                    """, Long.class, scope.key());
            if (store.count("example_receipt", scope) != 1 || store.count("example_received_row", scope) != 100
                    || amount == null || amount != 110000 || equal == null || equal != 100)
                throw new AssertionError("Received artifact differs from exported MySQL snapshot");
            System.out.println("PASS actual SSH artifact -> HTTP/POLL ACCEPTED -> atomic receipt/SUCCESS: 100 exact rows, 110000 cents, restart/duplicate safe");
            store.cleanup(scope);
            System.out.println("PASS SSH reconnect/new JVM, full=100, duplicate submit and scope/attempt denial");
        } else throw new IllegalArgumentException("Unknown action");
    }
}
