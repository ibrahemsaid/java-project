package com.inventory.controller;

import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;

final class BackgroundTaskExecutor {
    private BackgroundTaskExecutor() {
    }

    static Executor daemonThreads(String threadNamePrefix) {
        Objects.requireNonNull(threadNamePrefix);
        AtomicLong threadNumber = new AtomicLong();
        return command -> {
            Thread worker = new Thread(
                    command, threadNamePrefix + "-" + threadNumber.incrementAndGet());
            worker.setDaemon(true);
            worker.start();
        };
    }
}
