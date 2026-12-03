package com.tiny.platform.examples.mysql;

import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import com.tiny.platform.examples.mysql.infrastructure.*;
import org.springframework.jdbc.core.JdbcTemplate;

/** 独立 JVM 真库探针；halt 只作用于本脚本启动的验收子进程，不操作本地应用。 */
public final class CheckpointCrashProbe {
    private static final DatasetIdentity SCOPE=new DatasetIdentity(null,"e2e_unload_12345678");
    private static final String KEY="checkpoint_1001_1";
    private static final String DIGEST="a".repeat(64);

    public static void main(String[] args) throws Exception {
        var source=ExampleDatabase.connect(System.getenv("PROBE_URL"),System.getenv("PROBE_USER"),System.getenv("PROBE_PASSWORD"));
        var business=new ExampleStore(source);
        var store=new CheckpointExportStore(source);
        var jdbc=new JdbcTemplate(source);
        switch(args[0]) {
            case "migrate" -> ExampleDatabase.migrate(source);
            case "seed-ui" -> {
                business.seed(SCOPE);business.prepare(SCOPE);business.increment(SCOPE);business.full(SCOPE);
                System.out.println("PASS prepared checkpoint UI dataset "+SCOPE.key());
            }
            case "pause-crash" -> {
                business.seed(SCOPE); business.prepare(SCOPE); business.increment(SCOPE); business.full(SCOPE);
                store.accept(SCOPE,KEY,DIGEST);
                for(int n=0;n<3;n++) store.step(SCOPE,KEY,1,DIGEST);
                var paused=store.pause(SCOPE,KEY,1,DIGEST);
                check("PAUSED".equals(paused.phase()) && paused.rows()==30,"三批后暂停");
                // 退出前不运行 shutdown hook，验证确认暂停水位确实在库里，不依赖 JVM 内存。
                System.out.println("CHECKPOINT_COMMITTED rows=30"); System.out.flush();
                Runtime.getRuntime().halt(73);
            }
            case "batch-crash" -> {
                var paused=store.query(SCOPE,KEY,DIGEST);
                check("PAUSED".equals(paused.phase()) && paused.rows()==30,"新 JVM 读到暂停水位");
                rejected(()->store.resume(SCOPE,KEY,2,"b".repeat(64)),"错误摘要");
                rejected(()->store.query(new DatasetIdentity(99L,SCOPE.key()),KEY,DIGEST),"跨租户");
                store.resume(SCOPE,KEY,2,DIGEST);
                check(store.step(SCOPE,KEY,1,DIGEST).rows()==30,"旧执行段不得写入");
                rejected(()->store.pause(SCOPE,KEY,1,DIGEST),"旧代次控制");
                rejected(()->store.resume(SCOPE,KEY,3,DIGEST),"运行中不可抢占");
                check(store.step(SCOPE,KEY,2,DIGEST).rows()==40,"恢复后首批提交");
                var tx=new org.springframework.transaction.support.TransactionTemplate(
                        new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));
                tx.executeWithoutResult(status -> {
                    check(store.step(SCOPE,KEY,2,DIGEST).rows()==50,"事务内下一批");
                    System.out.println("UNCOMMITTED_BATCH rows=50"); System.out.flush();
                    Runtime.getRuntime().halt(74); // 不提交本批，连接断开后 MySQL 必须回滚业务与水位。
                });
            }
            case "resume" -> {
                var interrupted=store.query(SCOPE,KEY,DIGEST);
                check("RUNNING".equals(interrupted.phase()) && interrupted.epoch()==2 && interrupted.rows()==40,
                        "未提交批次必须完整回滚");
                check(jdbc.queryForObject("SELECT COUNT(*) FROM example_export_full WHERE tenant_id IS NULL AND dataset_key=? AND batch_key=?",
                        Long.class,SCOPE.key(),KEY)==40,"出口明细与水位同时回滚");
                rejected(()->store.resume(SCOPE,KEY,3,DIGEST),"重启不自动抢占 RUNNING");
                // 仅事务内副作用：同一行锁确认不存在未退出事务，并对旧代次加屏障；不是通用远端强停。
                store.pause(SCOPE,KEY,2,DIGEST); store.resume(SCOPE,KEY,3,DIGEST);
                check(store.step(SCOPE,KEY,2,DIGEST).rows()==40,"第二个旧执行段不能写入");
                for(int n=0;n<20 && !"SUCCESS".equals(store.query(SCOPE,KEY,DIGEST).phase());n++)
                    store.step(SCOPE,KEY,3,DIGEST);
                var result=store.query(SCOPE,KEY,DIGEST);
                check("SUCCESS".equals(result.phase()) && result.rows()==100 && result.amountCent()==110000,"完整恢复结果");
                var totals=jdbc.queryForMap("""
                        SELECT COUNT(*) rows_count,COUNT(DISTINCT business_id) distinct_count,SUM(amount_cent) amount
                        FROM example_export_full WHERE tenant_id IS NULL AND dataset_key=? AND batch_key=?
                        """,SCOPE.key(),KEY);
                check(((Number)totals.get("rows_count")).longValue()==100
                        && ((Number)totals.get("distinct_count")).longValue()==100
                        && ((Number)totals.get("amount")).longValue()==110000,"真实出口明细无重复无丢失");
                check(store.step(SCOPE,KEY,3,DIGEST).equals(result),"终态不可重复写入");
                business.cleanup(SCOPE);
                check(business.count("example_dataset",SCOPE)==0,"业务夹具对称清理");
                System.out.println("PASS JVM checkpoint recovery: 100 unique rows, 110000 cents; scope/digest/epoch denied; cleanup");
            }
            case "bean", "http", "grpc" -> {
                business.seed(SCOPE);business.prepare(SCOPE);business.increment(SCOPE);business.full(SCOPE);
                var delegate=new CheckpointBeanHandler(store,100);
                var mode=com.tiny.platform.infrastructure.scheduling.service.JobHandler.Mode.valueOf(args[0].toUpperCase(java.util.Locale.ROOT));
                // HTTP/gRPC 使用真实回环套接字和调度模块标准适配器，不以直接调用冒充传输验收。
                try(var endpoint=mode==com.tiny.platform.infrastructure.scheduling.service.JobHandler.Mode.BEAN?null:
                        new CheckpointRemoteEndpoint(store,100,java.util.UUID.randomUUID().toString())) {
                com.tiny.platform.infrastructure.scheduling.service.JobControlHandler handler=endpoint==null?
                        new com.tiny.platform.infrastructure.scheduling.executor.transport.BeanJobHandler(
                                java.util.Set.of("PLATFORM"),parameters->{},delegate):endpoint.handler(mode);
                var context=com.tiny.platform.infrastructure.scheduling.service.SchedulingExecutionContext.builder().build();
                var invocation=new com.tiny.platform.infrastructure.scheduling.service.JobHandler.Invocation(1001L,1,context,null,1,DIGEST);
                var executor=java.util.concurrent.Executors.newSingleThreadExecutor();
                try {
                    var submitted=executor.submit(()->handler.submit(invocation,java.util.Map.of("datasetKey",SCOPE.key())));
                    long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
                    while(System.nanoTime()<deadline) {
                        try { if(store.query(SCOPE,KEY,DIGEST).rows()>=20) break; }
                        catch(org.springframework.dao.EmptyResultDataAccessException notSubmittedYet) { }
                        Thread.sleep(10);
                    }
                    check(store.query(SCOPE,KEY,DIGEST).rows()>=20,"BEAN 已写入真实批次");
                    var pause=new com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.Command(
                            java.util.UUID.randomUUID(),new com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.ExecutionIdentity(1001L,1,1,null),
                            com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.Action.PAUSE,0,java.time.Instant.now().plusSeconds(60),"真实 BEAN 暂停");
                    var receipt=handler.requestPause(pause);
                    check(receipt.phase()==com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.ControlPhase.PAUSED,"持久化暂停回执");
                    try { submitted.get(5,java.util.concurrent.TimeUnit.SECONDS);throw new AssertionError("暂停不能返回成功"); }
                    catch(java.util.concurrent.ExecutionException expected) {
                        check(expected.getCause() instanceof com.tiny.platform.infrastructure.scheduling.service.JobPausedException,"提交段协作退出");
                    }
                    var watermark=store.query(SCOPE,KEY,DIGEST).rows();Thread.sleep(200);
                    check(store.query(SCOPE,KEY,DIGEST).rows()==watermark && watermark<100,"暂停期间无继续写入");
                    var resume=new com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.Command(
                            java.util.UUID.randomUUID(),new com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.ExecutionIdentity(1001L,1,2,null),
                            com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.Action.RESUME,1,java.time.Instant.now().plusSeconds(60),"真实 BEAN 恢复");
                    var resumed=handler.resume(resume,new com.tiny.platform.infrastructure.scheduling.service.JobHandler.Invocation(1001L,1,context,null,2,DIGEST),receipt.checkpoint());
                    check(resumed.result()!=null && resumed.result().phase()==com.tiny.platform.infrastructure.scheduling.service.JobHandler.Phase.SUCCESS,"恢复必须交回最终业务结果");
                    check(store.query(SCOPE,KEY,DIGEST).rows()==100 && store.query(SCOPE,KEY,DIGEST).amountCent()==110000,"恢复明细金额正确");
                    var totals=jdbc.queryForMap("SELECT COUNT(*) n,COUNT(DISTINCT business_id) u,SUM(amount_cent) amount FROM example_export_full WHERE tenant_id IS NULL AND dataset_key=? AND batch_key=?",SCOPE.key(),KEY);
                    check(((Number)totals.get("n")).longValue()==100 && ((Number)totals.get("u")).longValue()==100
                            && ((Number)totals.get("amount")).longValue()==110000,"真实明细无重复无丢失");
                    check(handler.observeControl(resume).result()!=null,"重查持久化恢复结果");
                    check(handler.query(1001L,1,null,KEY).phase()==com.tiny.platform.infrastructure.scheduling.service.JobHandler.Phase.SUCCESS,"传输查询与真库终态一致");
                    business.cleanup(SCOPE);
                    System.out.println("PASS generic "+mode+": real writes -> pause -> submit exited -> no progress -> resume -> 100 unique rows / 110000 cents");
                } finally {executor.shutdownNow();executor.awaitTermination(5,java.util.concurrent.TimeUnit.SECONDS);}
                }
            }
            case "shell" -> {
                business.seed(SCOPE);business.prepare(SCOPE);business.increment(SCOPE);business.full(SCOPE);
                var handler=CheckpointSshHandler.create("127.0.0.1",Integer.parseInt(System.getenv("PROBE_SSH_PORT")),
                        "exporter",System.getenv("PROBE_SSH_FINGERPRINT"),
                        com.tiny.platform.infrastructure.scheduling.executor.transport.SshJobExchange.Authentication.PRIVATE_KEY,
                        java.nio.file.Path.of(System.getenv("PROBE_SSH_PRIVATE_KEY")),null);
                var context=com.tiny.platform.infrastructure.scheduling.service.SchedulingExecutionContext.builder().build();
                var first=new com.tiny.platform.infrastructure.scheduling.service.JobHandler.Invocation(1001L,1,context,null,1,DIGEST);
                rejected(()->handler.validate(first,java.util.Map.of("datasetKey",SCOPE.key(),"sql","DELETE FROM example_full")),
                        "SSH 不允许任意 SQL 参数");
                try {handler.query(1001L,1,99L,KEY);throw new AssertionError("SSH 跨租户查询未拒绝");}
                catch(SecurityException expected) { /* 标准远端处理器先于网络传输拒绝跨域。 */ }
                var accepted=handler.submit(first,java.util.Map.of("datasetKey",SCOPE.key()));
                check(accepted.phase()==com.tiny.platform.infrastructure.scheduling.service.JobHandler.Phase.ACCEPTED,"SSH 接受任务");
                for(int n=0;n<20 && store.query(SCOPE,KEY,DIGEST).rows()<20;n++)
                    handler.query(1001L,1,null,KEY);
                check(store.query(SCOPE,KEY,DIGEST).rows()>=20,"SSH 已提交真实批次");
                var pause=new com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.Command(
                        java.util.UUID.randomUUID(),new com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.ExecutionIdentity(1001L,1,1,null),
                        com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.Action.PAUSE,0,java.time.Instant.now().plusSeconds(60),"SSH 检查点暂停");
                var receipt=handler.requestPause(pause);
                check(receipt.phase()==com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.ControlPhase.PAUSED,"SSH 持久化暂停回执");
                long watermark=store.query(SCOPE,KEY,DIGEST).rows();
                check(handler.query(1001L,1,null,KEY).phase()==com.tiny.platform.infrastructure.scheduling.service.JobHandler.Phase.PAUSED,
                        "暂停后远端状态必须为 PAUSED");
                check(store.query(SCOPE,KEY,DIGEST).rows()==watermark && watermark<100,"暂停后水位不得增长");
                check(handler.observeControl(pause).phase()==com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.ControlPhase.PAUSED,
                        "控制结果必须可重查");
                try {
                    handler.submit(new com.tiny.platform.infrastructure.scheduling.service.JobHandler.Invocation(1001L,1,context,null,1,"b".repeat(64)),
                            java.util.Map.of("datasetKey",SCOPE.key()));
                    throw new AssertionError("相同 SSH 身份不允许变更输入摘要");
                } catch (java.io.IOException expected) {
                    check(store.query(SCOPE,KEY,DIGEST).rows()==watermark,"冲突提交不得改变水位");
                }
                var resume=new com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.Command(
                        java.util.UUID.randomUUID(),new com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.ExecutionIdentity(1001L,1,2,null),
                        com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.Action.RESUME,1,java.time.Instant.now().plusSeconds(60),"SSH 检查点恢复");
                var resumed=handler.resume(resume,new com.tiny.platform.infrastructure.scheduling.service.JobHandler.Invocation(1001L,1,context,null,2,DIGEST),receipt.checkpoint());
                check(resumed.phase()==com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.ControlPhase.RESUMED,"SSH 恢复回执");
                com.tiny.platform.infrastructure.scheduling.service.JobHandler.Observation finalState=null;
                for(int n=0;n<20;n++) {
                    finalState=handler.query(1001L,1,null,KEY);
                    if(finalState.phase().terminal())break;
                }
                check(finalState!=null && finalState.phase()==com.tiny.platform.infrastructure.scheduling.service.JobHandler.Phase.SUCCESS,
                        "SSH 远端最终成功");
                var totals=jdbc.queryForMap("SELECT COUNT(*) n,COUNT(DISTINCT business_id) u,SUM(amount_cent) amount FROM example_export_full WHERE tenant_id IS NULL AND dataset_key=? AND batch_key=?",SCOPE.key(),KEY);
                check(((Number)totals.get("n")).longValue()==100 && ((Number)totals.get("u")).longValue()==100
                        && ((Number)totals.get("amount")).longValue()==110000,"SSH 真库明细不得重复或丢失");
                business.cleanup(SCOPE);
                System.out.println("PASS generic SHELL: real SSH -> MySQL batches -> pause -> stable watermark -> resume -> 100 unique rows / 110000 cents");
            }
            default -> throw new IllegalArgumentException("Unknown operation");
        }
    }
    private static void check(boolean ok,String message) { if(!ok) throw new AssertionError(message); }
    private static void rejected(Runnable operation,String message) {
        try { operation.run(); } catch(RuntimeException expected) { return; }
        throw new AssertionError("未拒绝："+message);
    }
}
