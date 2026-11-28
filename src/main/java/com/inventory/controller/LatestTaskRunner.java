package com.inventory.controller;

import javafx.application.Platform;
import javafx.concurrent.Task;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

final class LatestTaskRunner<T> {
    private static final int MAX_IN_FLIGHT_TASKS = 2;

    private final Executor executor;
    private final BackgroundTaskExecutor lifecycleExecutor;
    private final Map<Task<T>, Request<T>> activeTasks = new IdentityHashMap<>();
    private long generation;
    private Request<T> pendingRequest;
    private boolean registeredWithExecutor;
    private boolean shutDown;

    LatestTaskRunner(Executor executor) {
        this.executor = Objects.requireNonNull(executor);
        lifecycleExecutor = executor instanceof BackgroundTaskExecutor managed
                ? managed
                : null;
    }

    void submit(
            Callable<T> work,
            Consumer<T> onSucceeded,
            Consumer<Throwable> onFailed) {
        requireFxThread();
        Callable<T> requestedWork = Objects.requireNonNull(work);
        Consumer<T> successCallback = Objects.requireNonNull(onSucceeded);
        Consumer<Throwable> failureCallback = Objects.requireNonNull(onFailed);
        if (shutDown) {
            throw new RejectedExecutionException("The latest-task runner is shut down.");
        }
        if (lifecycleExecutor != null && !registeredWithExecutor) {
            if (!lifecycleExecutor.register(this)) {
                shutdownFromExecutor();
                throw new RejectedExecutionException(
                        "The background task executor is shutting down.");
            }
            registeredWithExecutor = true;
        }
        pendingRequest = new Request<>(
                ++generation,
                requestedWork,
                successCallback,
                failureCallback);
        launchPending();
    }

    void invalidate() {
        requireFxThread();
        generation++;
        pendingRequest = null;
        unregisterIfIdle();
    }

    void shutdownFromExecutor() {
        requireFxThread();
        if (shutDown) {
            return;
        }
        shutDown = true;
        generation++;
        pendingRequest = null;
        activeTasks.clear();
        if (registeredWithExecutor) {
            lifecycleExecutor.unregister(this);
            registeredWithExecutor = false;
        }
    }

    private void requireFxThread() {
        if (!Platform.isFxApplicationThread()) {
            throw new IllegalStateException(
                    "Latest-task requests must be managed on the JavaFX Application Thread.");
        }
    }

    private void launchPending() {
        if (shutDown
                || pendingRequest == null
                || activeTasks.size() >= MAX_IN_FLIGHT_TASKS) {
            return;
        }

        Request<T> request = pendingRequest;
        pendingRequest = null;
        Task<T> task = new Task<>() {
            @Override
            protected T call() throws Exception {
                return request.work().call();
            }
        };
        activeTasks.put(task, request);
        task.setOnSucceeded(event ->
                complete(task, request, task.getValue(), null));
        task.setOnFailed(event -> {
            Throwable failure = task.getException();
            complete(
                    task,
                    request,
                    null,
                    failure == null
                            ? new IllegalStateException("The background task failed.")
                            : failure);
        });
        task.setOnCancelled(event ->
                complete(task, request, null,
                        new CancellationException("Background task was cancelled.")));

        try {
            executor.execute(() -> {
                if (Platform.isFxApplicationThread()) {
                    complete(
                            task,
                            request,
                            null,
                            new IllegalStateException(
                                    "Background tasks must not execute on the JavaFX Application Thread."));
                    return;
                }
                task.run();
            });
        } catch (RuntimeException exception) {
            complete(task, request, null, exception);
        }
    }

    private void complete(
            Task<T> task,
            Request<T> request,
            T value,
            Throwable failure) {
        if (shutDown
                || (lifecycleExecutor != null && lifecycleExecutor.isShuttingDown())) {
            shutdownFromExecutor();
            return;
        }
        if (activeTasks.remove(task) != request) {
            return;
        }
        try {
            if (request.generation() == generation) {
                if (failure == null) {
                    request.onSucceeded().accept(value);
                } else {
                    request.onFailed().accept(failure);
                }
            }
        } finally {
            launchPending();
            unregisterIfIdle();
        }
    }

    void submitSafely(
            Callable<T> work,
            Consumer<T> onSucceeded,
            Consumer<Throwable> onFailed) {
        try {
            submit(work, onSucceeded, onFailed);
        } catch (RejectedExecutionException exception) {
            onFailed.accept(exception);
        }
    }

    private void unregisterIfIdle() {
        if (registeredWithExecutor && activeTasks.isEmpty() && pendingRequest == null) {
            lifecycleExecutor.unregister(this);
            registeredWithExecutor = false;
        }
    }

    private record Request<T>(
            long generation,
            Callable<T> work,
            Consumer<T> onSucceeded,
            Consumer<Throwable> onFailed) {
    }
}
