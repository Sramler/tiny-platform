package com.tiny.platform.infrastructure.scheduling.service;

import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

/** done()/isDone() may precede actual exit when cancelled; only run() finally acknowledges termination. */
final class ExitConfirmedTask<T> extends FutureTask<T> {
    private final Runnable acknowledgeExit;
    ExitConfirmedTask(Callable<T> callable, Runnable acknowledgeExit) {
        super(callable);
        this.acknowledgeExit = acknowledgeExit;
    }
    @Override public void run() {
        try { super.run(); }
        finally { acknowledgeExit.run(); }
    }
}
