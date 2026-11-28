package com.inventory.controller;

import javafx.application.Platform;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

public final class BackgroundTaskExecutor implements Executor {
    private static final int MAX_CONCURRENT_TASKS = 4;
    private static final int MAX_QUEUED_TASKS = 16;
    private static final BackgroundTaskExecutor SHARED_EXECUTOR =
            new BackgroundTaskExecutor(
                    MAX_CONCURRENT_TASKS,
                    MAX_QUEUED_TASKS,
                    "inventory-background");

    private final ThreadPoolExecutor executor;
    private final Set<LatestTaskRunner<?>> activeRunners =
            Collections.newSetFromMap(new IdentityHashMap<>());
    private volatile boolean shuttingDown;

    private BackgroundTaskExecutor(
            int workerCount, int queueCapacity, String threadNamePrefix) {
        executor = createBoundedExecutor(workerCount, queueCapacity, threadNamePrefix);
    }

    static Executor shared() {
        return SHARED_EXECUTOR;
    }

    static BackgroundTaskExecutor createForTesting(
            int workerCount, int queueCapacity, String threadNamePrefix) {
        return new BackgroundTaskExecutor(workerCount, queueCapacity, threadNamePrefix);
    }

    static ThreadPoolExecutor createBoundedExecutor(
            int workerCount, int queueCapacity, String threadNamePrefix) {
        if (workerCount <= 0) {
            throw new IllegalArgumentException("Worker count must be positive.");
        }
        if (queueCapacity <= 0) {
            throw new IllegalArgumentException("Queue capacity must be positive.");
        }
        Objects.requireNonNull(threadNamePrefix);
        AtomicLong threadNumber = new AtomicLong();
        ThreadFactory threadFactory = command -> {
            Thread worker = new Thread(
                    command,
                    threadNamePrefix + "-" + threadNumber.incrementAndGet());
            worker.setDaemon(true);
            return worker;
        };
        return new ThreadPoolExecutor(
                workerCount,
                workerCount,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                threadFactory,
                new ThreadPoolExecutor.AbortPolicy());
    }

    @Override
    public void execute(Runnable command) {
        if (shuttingDown) {
            throw new java.util.concurrent.RejectedExecutionException(
                    "The background task executor is shutting down.");
        }
        executor.execute(command);
    }

    synchronized boolean register(LatestTaskRunner<?> runner) {
        if (shuttingDown) {
            return false;
        }
        activeRunners.add(runner);
        return true;
    }

    synchronized void unregister(LatestTaskRunner<?> runner) {
        activeRunners.remove(runner);
    }

    boolean isShuttingDown() {
        return shuttingDown;
    }

    boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        return executor.awaitTermination(timeout, unit);
    }

    public static void shutdown() {
        SHARED_EXECUTOR.shutdownExecutor();
    }

    void shutdownExecutor() {
        if (!Platform.isFxApplicationThread()) {
            throw new IllegalStateException(
                    "The background task executor must shut down on the JavaFX Application Thread.");
        }
        List<LatestTaskRunner<?>> runners;
        synchronized (this) {
            if (shuttingDown) {
                return;
            }
            shuttingDown = true;
            runners = new ArrayList<>(activeRunners);
            activeRunners.clear();
        }
        runners.forEach(LatestTaskRunner::shutdownFromExecutor);
        executor.shutdown();
    }
}
