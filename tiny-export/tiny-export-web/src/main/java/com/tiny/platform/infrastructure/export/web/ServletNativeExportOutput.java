package com.tiny.platform.infrastructure.export.web;

import com.tiny.platform.infrastructure.export.core.NativeExportOutput;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** One bounded pending chunk, readiness-driven 8 KiB writes, absolute original-evidence deadline. */
public final class ServletNativeExportOutput implements NativeExportOutput,WriteListener {
    private final AsyncContext async;
    private final ServletOutputStream output;
    private final Clock clock;
    private final Instant finalUntil;
    private final ScheduledExecutorService timers;
    private final ScheduledFuture<?> finalTimer;
    private final Runnable verifiedFinish;
    private byte[] pending;
    private int offset;
    private long written;
    private Checkpoint checkpoint;
    private CompletableFuture<Void> drained;
    private ScheduledFuture<?> checkpointTimer;
    private volatile Throwable failure;
    private volatile boolean completed;

    public ServletNativeExportOutput(AsyncContext async,ServletOutputStream output,Clock clock,Instant finalUntil,ScheduledExecutorService timers,Runnable verifiedFinish)throws IOException {
        this.async=Objects.requireNonNull(async);this.output=Objects.requireNonNull(output);this.clock=Objects.requireNonNull(clock);this.finalUntil=Objects.requireNonNull(finalUntil);this.timers=Objects.requireNonNull(timers);
        this.verifiedFinish=Objects.requireNonNull(verifiedFinish);
        if(finalUntil.isAfter(clock.instant().plusSeconds(60)))throw new IOException("Native final output window exceeds 60 seconds");
        long delay=remaining(finalUntil);
        // The container measures this async cycle from startAsync(), before synchronous file generation.
        // The final timer below enforces the output deadline without replacing the request deadline.
        async.addListener(new AsyncListener(){
            public void onTimeout(AsyncEvent event){cancel(new IOException("Native export response timeout"));}
            public void onError(AsyncEvent event){cancel(event.getThrowable()==null?new IOException("Native export transport failed"):event.getThrowable());}
            public void onComplete(AsyncEvent event){if(!completed)cancel(new IOException("Native export response completed before verified finish"));}
            public void onStartAsync(AsyncEvent event){cancel(new IOException("Native export response must not restart async lifecycle"));}
        });
        finalTimer=timers.schedule(()->cancel(new IOException("Native export final output deadline expired")),delay,TimeUnit.MILLISECONDS);
        output.setWriteListener(this);
    }
    public Instant finalOutputUntil(){return finalUntil;}
    synchronized long writtenBytes(){return written;}
    public void write(byte[] frame,Checkpoint bound)throws Exception {
        Objects.requireNonNull(frame);Objects.requireNonNull(bound);
        CompletableFuture<Void> receipt;
        synchronized(this){
            live();
            if(frame.length<1||frame.length>bound.maximumBytes()||bound.outputUntil().isAfter(finalUntil)||bound.checkedAt().isAfter(clock.instant()))throw new IOException("Native output checkpoint exceeds fixed response authority");
            remaining(bound.outputUntil());
            if(pending!=null)throw new IOException("Native output allows only one pending chunk");
            pending=frame.clone();offset=0;checkpoint=bound;drained=new CompletableFuture<>();receipt=drained;
            checkpointTimer=timers.schedule(()->cancel(new IOException("Native export chunk output deadline expired")),remaining(bound.outputUntil()),TimeUnit.MILLISECONDS);
        }
        // isReady/write are the Servlet nonblocking protocol. This holds no database transaction.
        try {onWritePossible();}catch(IOException failure){cancel(failure);throw failure;}
        try {receipt.get(remaining(bound.outputUntil()),TimeUnit.MILLISECONDS);}
        catch(TimeoutException timeout){cancel(timeout);throw new IOException("Native export slow client exceeded output checkpoint",timeout);}
        catch(InterruptedException interrupted){Thread.currentThread().interrupt();cancel(interrupted);throw interrupted;}
        catch(ExecutionException failed){throw new IOException("Native export output was cancelled",failed.getCause());}
    }
    @Override public synchronized void onWritePossible()throws IOException {
        live();
        while(pending!=null&&output.isReady()){
            remaining(checkpoint.outputUntil());
            int bytes=Math.min(8192,pending.length-offset);
            output.write(pending,offset,bytes);offset+=bytes;written+=bytes;
            if(offset==pending.length){
                pending=null;offset=0;checkpoint=null;
                if(checkpointTimer!=null)checkpointTimer.cancel(false);
                drained.complete(null);
            }
        }
    }
    @Override public void onError(Throwable error){cancel(error);}
    @Override public void finish()throws IOException {
        synchronized(this){live();if(pending!=null)throw new IOException("Native export finish requires fully drained output");completed=true;finalTimer.cancel(false);}
        verifiedFinish.run();
        async.complete();
    }
    @Override public void cancel(Throwable cause){
        synchronized(this){
            if(completed||failure!=null)return;
            failure=cause==null?new IOException("Native export output cancelled"):cause;
            pending=null;
            if(drained!=null)drained.completeExceptionally(failure);
            if(checkpointTimer!=null)checkpointTimer.cancel(false);
            if(finalTimer!=null)finalTimer.cancel(false);
        }
        // Container cancellation ends the nonblocking response; do not block on flush/close.
        try{async.complete();}catch(IllegalStateException alreadyCompleted){/* completion is idempotent */}
    }
    private void live()throws IOException {if(failure!=null)throw new IOException("Native export output cancelled",failure);if(completed)throw new IOException("Native export output already finished");remaining(finalUntil);}
    private long remaining(Instant until)throws IOException {
        if(!clock.instant().isBefore(until))throw new IOException("Native export output authority expired");
        long millis=Duration.between(clock.instant(),until).toMillis();return Math.max(1,millis);
    }
}
