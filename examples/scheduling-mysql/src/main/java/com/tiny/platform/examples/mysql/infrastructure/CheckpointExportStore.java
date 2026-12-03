package com.tiny.platform.examples.mysql.infrastructure;

import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 验收业务：把封存的 full 快照分批复制到出口明细。
 * 水位、业务写入与执行代次共享 MySQL 事务；仅适用于本库事务内的副作用，
 * 不能据此声称任意外部系统写入都具备恰好一次语义。
 * 不接收 SQL、表名或文件路径，不自动抢占未确认的 RUNNING 执行。
 */
public final class CheckpointExportStore {
    private static final String OPERATION = "CHECKPOINT_EXPORT_V1";
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ObjectMapper json = new ObjectMapper();

    public record State(String phase, long epoch, long watermark, long rows, long amountCent) {}
    public record Binding(DatasetIdentity scope, String key, String digest) {}

    /** 控制查询只能通过可信实例身份定位原绑定，不能由调用者重新指定数据集。 */
    public Binding binding(Long tenant,String key) {
        if(key==null || !key.matches("checkpoint_[0-9]+_[0-9]+")) throw new IllegalArgumentException("非法检查点身份");
        var row=jdbc.queryForMap("SELECT * FROM example_remote_job WHERE tenant_id <=> ? AND job_key=?",tenant,key);
        state(row); // 同时校验确实归属检查点业务，不接管其他处理器的数据。
        return new Binding(new DatasetIdentity(tenant,row.get("dataset_key").toString()),key,row.get("request_hash").toString());
    }

    public CheckpointExportStore(DataSource source) {
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(10);
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.setTimeout(15);
    }

    /** 提交只建立持久化执行身份；重复提交必须具有完全相同的业务输入。 */
    public State accept(DatasetIdentity scope, String key, String digest) {
        identity(key, digest);
        return tx.execute(status -> {
            lockDataset(scope);
            var request = json.writeValueAsString(Map.of("operation", OPERATION, "epoch", 1));
            jdbc.update("""
                    INSERT INTO example_remote_job
                      (tenant_id,dataset_key,job_key,operation_key,request_hash,phase,request_json,result_json)
                    VALUES(?,?,?,?,?,'RUNNING',?,?) ON DUPLICATE KEY UPDATE id=id
                    """, scope.tenantId(), scope.key(), key, key, digest, request,
                    json.writeValueAsString(Map.of("watermark",0,"rows",0,"amountCent",0)));
            var row = locked(scope,key);
            requireDigest(row,digest);
            return state(row);
        });
    }

    /** 一批最多十行。旧执行段或已暂停执行只读返回，绝不产生后续副作用。 */
    public State step(DatasetIdentity scope, String key, long epoch, String digest) {
        identity(key,digest);
        return tx.execute(status -> {
            lockDataset(scope);
            var row = locked(scope,key);
            requireDigest(row,digest);
            var before = state(row);
            if (before.epoch()!=epoch || !"RUNNING".equals(before.phase())) return before;
            var source = jdbc.queryForList("""
                    SELECT business_id,amount_cent,text_value,operation,source_sequence FROM example_full
                    WHERE tenant_id <=> ? AND dataset_key=? AND batch_key=? AND business_id>?
                    ORDER BY business_id LIMIT 10
                    """, scope.tenantId(),scope.key(),scope.key(),before.watermark());
            long watermark=before.watermark(), rows=before.rows(), amount=before.amountCent();
            for(var item:source) {
                // 不使用 INSERT IGNORE 掩盖重复执行；若水位失真，唯一键应使整批回滚。
                jdbc.update("""
                        INSERT INTO example_export_full
                        (tenant_id,dataset_key,batch_key,business_id,amount_cent,text_value,operation,source_sequence)
                        VALUES(?,?,?,?,?,?,?,?)
                        """,scope.tenantId(),scope.key(),key,item.get("business_id"),item.get("amount_cent"),
                        item.get("text_value"),item.get("operation"),item.get("source_sequence"));
                watermark=((Number)item.get("business_id")).longValue();
                amount+=((Number)item.get("amount_cent")).longValue(); rows++;
            }
            String phase=source.isEmpty()?"SUCCESS":"RUNNING";
            jdbc.update("""
                    UPDATE example_remote_job SET phase=?,result_json=?
                    WHERE tenant_id <=> ? AND dataset_key=? AND job_key=?
                    """,phase,json.writeValueAsString(Map.of("watermark",watermark,"rows",rows,"amountCent",amount)),
                    scope.tenantId(),scope.key(),key);
            return new State(phase,epoch,watermark,rows,amount);
        });
    }

    /**
     * 获得同一事务锁即确认当前批已退出；之后旧代次的 step 不能再写入。
     * 这只是该事务型业务的停止证据，平台仍须验证自己的控制命令和本地执行段退出。
     */
    public State pause(DatasetIdentity scope,String key,long epoch,String digest) {
        return transition(scope,key,epoch,digest,false);
    }

    /** 只从已确认 PAUSED 水位恢复，必须使用恰好下一代次，禁止 RUNNING 失联抢占。 */
    public State resume(DatasetIdentity scope,String key,long newEpoch,String digest) {
        return transition(scope,key,newEpoch,digest,true);
    }

    private State transition(DatasetIdentity scope,String key,long epoch,String digest,boolean resume) {
        identity(key,digest);
        return tx.execute(status -> {
            lockDataset(scope);
            var row=locked(scope,key); requireDigest(row,digest);
            var before=state(row);
            if(resume) {
                if(before.epoch()==epoch && "RUNNING".equals(before.phase())) return before;
                if(!"PAUSED".equals(before.phase()) || epoch!=before.epoch()+1)
                    throw new IllegalStateException("未确认暂停或恢复代次不匹配");
            } else {
                if(before.epoch()!=epoch) throw new IllegalStateException("旧代次不能暂停新执行");
                if("PAUSED".equals(before.phase())) return before;
                if(!"RUNNING".equals(before.phase())) throw new IllegalStateException("终态不能暂停");
            }
            String phase=resume?"RUNNING":"PAUSED";
            jdbc.update("""
                    UPDATE example_remote_job SET phase=?,request_json=?
                    WHERE tenant_id <=> ? AND dataset_key=? AND job_key=?
                    """,phase,json.writeValueAsString(Map.of("operation",OPERATION,"epoch",epoch)),
                    scope.tenantId(),scope.key(),key);
            return new State(phase,epoch,before.watermark(),before.rows(),before.amountCent());
        });
    }

    public State query(DatasetIdentity scope,String key,String digest) {
        identity(key,digest);
        var row=jdbc.queryForMap("SELECT * FROM example_remote_job WHERE tenant_id <=> ? AND dataset_key=? AND job_key=?",
                scope.tenantId(),scope.key(),key);
        requireDigest(row,digest); return state(row);
    }

    private void lockDataset(DatasetIdentity scope) {
        var states=jdbc.queryForList("SELECT state FROM example_dataset WHERE tenant_id <=> ? AND dataset_key=? FOR UPDATE",
                String.class,scope.tenantId(),scope.key());
        if(states.size()!=1 || !"SEALED".equals(states.getFirst())) throw new IllegalStateException("未封存的输入");
        // 完整快照先由已有 FULL 业务建立；不把缺少快照解释为空数据成功。
        var batches=jdbc.queryForList("SELECT state FROM example_export_batch WHERE tenant_id <=> ? AND dataset_key=? AND kind='FULL'",
                String.class,scope.tenantId(),scope.key());
        if(batches.size()!=1 || !"SNAPSHOT_READY".equals(batches.getFirst())) throw new IllegalStateException("缺少完成的 full 快照");
    }

    private Map<String,Object> locked(DatasetIdentity scope,String key) {
        return jdbc.queryForMap("SELECT * FROM example_remote_job WHERE tenant_id <=> ? AND dataset_key=? AND job_key=? FOR UPDATE",
                scope.tenantId(),scope.key(),key);
    }

    private State state(Map<String,Object> row) {
        var request=json.readTree(row.get("request_json").toString());
        if(!OPERATION.equals(request.path("operation").asText())) throw new IllegalArgumentException("错误的业务处理器");
        var result=json.readTree(row.get("result_json").toString());
        return new State(row.get("phase").toString(),request.path("epoch").asLong(),result.path("watermark").asLong(),
                result.path("rows").asLong(),result.path("amountCent").asLong());
    }

    private static void requireDigest(Map<String,Object> row,String digest) {
        if(!digest.equals(row.get("request_hash"))) throw new IllegalArgumentException("检查点输入摘要不匹配");
    }
    private static void identity(String key,String digest) {
        if(key==null || !key.matches("checkpoint_[0-9]+_[0-9]+") || key.length()>64
                || digest==null || !digest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("非法检查点身份");
    }
}
