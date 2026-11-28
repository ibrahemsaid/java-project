package com.inventory.controller;

import javafx.application.Platform;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

final class ControlledTaskExecutor implements Executor {
    private final Deque<Runnable> tasks = new ArrayDeque<>();

    @Override
    public synchronized void execute(Runnable command) {
        tasks.add(command);
    }

    synchronized int pendingCount() {
        return tasks.size();
    }

    Thread startNext() {
        Runnable task;
        synchronized (this) {
            task = tasks.poll();
        }
        if (task == null) {
            throw new AssertionError("No background task is queued.");
        }
        Thread worker = new Thread(task, "controlled-test-worker");
        worker.setDaemon(true);
        worker.start();
        return worker;
    }

    Thread startLast() {
        Runnable task;
        synchronized (this) {
            if (tasks.isEmpty()) {
                throw new AssertionError("No background task is queued.");
            }
            task = tasks.pollLast();
        }
        Thread worker = new Thread(task, "controlled-test-worker-newer");
        worker.setDaemon(true);
        worker.start();
        return worker;
    }

    void runNextAndWait() throws InterruptedException {
        Thread worker = startNext();
        worker.join(TimeUnit.SECONDS.toMillis(10));
        if (worker.isAlive()) {
            worker.interrupt();
            throw new AssertionError("Background task did not finish.");
        }
        runOnFxAndWait(() -> {});
    }

    static void runOnFxAndWait(Runnable action) throws InterruptedException {
        if (Platform.isFxApplicationThread()) {
            action.run();
            return;
        }
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Platform.runLater(() -> {
            try {
                action.run();
            } catch (Throwable exception) {
                failure.set(exception);
            } finally {
                completed.countDown();
            }
        });
        if (!completed.await(10, TimeUnit.SECONDS)) {
            throw new AssertionError("JavaFX action did not finish.");
        }
        if (failure.get() != null) {
            throw new AssertionError("JavaFX action failed.", failure.get());
        }
    }
}
