package com.tiny.platform.infrastructure.export.config;

import com.tiny.platform.infrastructure.export.core.PrivateTemporaryFiles;
import com.tiny.platform.infrastructure.export.writer.WriterAdapter;
import com.tiny.platform.infrastructure.export.writer.fesod.FesodWriterAdapter;
import com.tiny.platform.infrastructure.export.writer.poi.POIWriterAdapter;
import io.micrometer.context.ContextRegistry;
import io.micrometer.context.ContextSnapshotFactory;
import io.micrometer.context.integration.Slf4jThreadLocalAccessor;
import io.micrometer.tracing.Tracer;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskDecorator;
import org.springframework.context.annotation.*;

/** Bounded native writers and transport. Credential/tenant thread contexts are never propagated to background work. */
@Configuration(proxyBeanMethods=false)
public class ExportConfig {
    @Bean public PrivateTemporaryFiles exportPrivateTemporaryFiles(@Value("${tiny.export.native.scratch-directory}")String directory,@Value("${tiny.export.native.scratch-max-bytes:104857600}")long bytes)throws java.io.IOException{return new PrivateTemporaryFiles(Path.of(directory),bytes);}
    @Bean public WriterAdapter writerAdapter(PrivateTemporaryFiles files,@Value("${export.writer.type:fesod}")String type,
        @Value("${export.poi.row-access-window-size:64}")int window,@Value("${export.poi.max-rows-per-sheet:1048576}")int poiRows,
        @Value("${export.fesod.batch-size:64}")int batch,@Value("${export.fesod.max-rows-per-sheet:1048576}")int fesodRows){
        if(window<1||window>64||batch<1||batch>64)throw new IllegalArgumentException("Native writer buffers must not exceed 64 authorized rows");
        return switch(type.trim().toLowerCase(Locale.ROOT)){case "poi"->new POIWriterAdapter(window,poiRows,true,files);case "fesod"->new FesodWriterAdapter(batch,fesodRows,files);default->throw new IllegalArgumentException("Registered native writer required");};
    }
    @Bean(name="nativeExportWorkerExecutor",destroyMethod="shutdown")public ExecutorService workerExecutor(@Value("${tiny.export.native.worker-pool-size:2}")int size){return bounded(size,2,"native-export-worker",task -> task);}
    @Bean(name="nativeExportResponseExecutor",destroyMethod="shutdown")
    public ExecutorService responseExecutor(@Value("${tiny.export.native.response-pool-size:4}") int size,
                                            ObjectProvider<Tracer> tracers) {
        var registry = new ContextRegistry().registerThreadLocalAccessor(
                new Slf4jThreadLocalAccessor("requestId", "correlationId"));
        var snapshots = ContextSnapshotFactory.builder().contextRegistry(registry).clearMissing(true).build();
        return bounded(size, 8, "native-export-response", task -> {
            var tracer = tracers.getIfAvailable();
            var span = tracer == null ? null : tracer.currentSpan();
            return snapshots.captureAll().wrap(() -> {
                try (var scope = tracer == null ? null : tracer.withSpan(span)) {
                    task.run();
                }
            });
        });
    }
    @Bean(name="nativeExportOutputTimers",destroyMethod="shutdown")public ScheduledExecutorService outputTimers(){var timer=new ScheduledThreadPoolExecutor(1,named("native-export-deadline"));timer.setRemoveOnCancelPolicy(true);return timer;}
    private static ExecutorService bounded(int size, int queue, String name, TaskDecorator decorator) {
        if (size < 1 || size > 4) throw new IllegalArgumentException("Bounded native export pool required");
        return new ThreadPoolExecutor(size, size, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(queue),
                named(name), new ThreadPoolExecutor.AbortPolicy()) {
            @Override
            public void execute(Runnable task) {
                super.execute(decorator.decorate(task));
            }
        };
    }
    private static ThreadFactory named(String name){var index=new java.util.concurrent.atomic.AtomicInteger();return runnable->{var thread=new Thread(runnable,name+"-"+index.incrementAndGet());thread.setDaemon(true);return thread;};}
}
