package com.tiny.platform.infrastructure.scheduling.service;

import org.junit.jupiter.api.Test;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.assertThat;

class ExitConfirmedTaskTest {
    @Test void nonCooperativeHandlerDoesNotAcknowledgeExitOnFutureCancellation() throws Exception {
        var started = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var exited = new CountDownLatch(1);
        var task = new ExitConfirmedTask<>(() -> {
            started.countDown();
            while (release.getCount() > 0) {
                try { release.await(); }
                catch (InterruptedException ignored) { interrupted.countDown(); }
            }
            return "finished";
        }, exited::countDown);
        Thread thread = Thread.ofVirtual().start(task);
        try {
            assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
            task.cancel(true);
            assertThat(interrupted.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(task.isDone()).isTrue();
            assertThat(exited.getCount()).isEqualTo(1);
        } finally { release.countDown(); thread.join(3000); }
        assertThat(exited.getCount()).isZero();
    }
    @Test void cancelledQueuedTaskAcknowledgesExitWhenDequeuedWithoutInvokingHandler() {
        var invoked = new java.util.concurrent.atomic.AtomicBoolean();
        var exited = new java.util.concurrent.atomic.AtomicBoolean();
        var task = new ExitConfirmedTask<>(() -> { invoked.set(true); return "bad"; }, () -> exited.set(true));
        task.cancel(true);
        task.run();
        assertThat(invoked).isFalse();
        assertThat(exited).isTrue();
    }
}
