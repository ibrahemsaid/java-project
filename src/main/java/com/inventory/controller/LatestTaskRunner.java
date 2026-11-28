package com.inventory.controller;

import javafx.application.Platform;
import javafx.concurrent.Task;

import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

final class LatestTaskRunner<T> {
    private final Executor executor;
    private long generation;
    private Request<T> pendingRequest;
    private Task<T> activeTask;

    LatestTaskRunner(Executor executor) {
        this.executor = Objects.requireNonNull(executor);
    }

    void submit(
            Callable<T> work,
            Consumer<T> onSucceeded,
            Consumer<Throwable> onFailed) {
        pendingRequest = new Request<>(
                ++generation,
                Objects.requireNonNull(work),
                Objects.requireNonNull(onSucceeded),
                Objects.requireNonNull(onFailed));
        launchPending();
    }

    void invalidate() {
        generation++;
        pendingRequest = null;
    }

    private void launchPending() {
        if (activeTask != null || pendingRequest == null) {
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
        activeTask = task;
        task.setOnSucceeded(event ->
                complete(task, request, task.getValue(), null));
        task.setOnFailed(event ->
                complete(task, request, null, task.getException()));
        task.setOnCancelled(event ->
                complete(task, request, null,
                        new CancellationException("Background task was cancelled.")));

        try {
            executor.execute(() -> {
                if (Platform.isFxApplicationThread()) {
                    throw new IllegalStateException(
                            "Background tasks must not execute on the JavaFX Application Thread.");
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
        if (activeTask != task) {
            return;
        }
        activeTask = null;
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
        }
    }

    private record Request<T>(
            long generation,
            Callable<T> work,
            Consumer<T> onSucceeded,
            Consumer<Throwable> onFailed) {
    }
}
