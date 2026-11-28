package com.inventory.controller;

import javafx.application.Platform;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class BackgroundTaskExecutorTest {
    @Test
    void submitSafelyRestoresUiWhenSubmissionIsRejected()
            throws Exception {
        startJavaFx();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicInteger successCallbacks = new AtomicInteger();
        AtomicInteger failureCallbacks = new AtomicInteger();
        Executor rejectingExecutor = command -> {
            throw new RejectedExecutionException("Test executor rejection.");
        };
        LatestTaskRunner<String> runner =
                new LatestTaskRunner<>(rejectingExecutor);

        ControlledTaskExecutor.runOnFxAndWait(() ->
                runner.submitSafely(
                        () -> "unexpected",
                        ignored -> successCallbacks.incrementAndGet(),
                        thrown -> {
                            assertTrue(Platform.isFxApplicationThread(),
                                    "Rejection callbacks remain on the FX thread.");
                            failure.set(thrown);
                            failureCallbacks.incrementAndGet();
                        }));

        assertTrue(failure.get() instanceof RejectedExecutionException,
                "A rejected submission reaches the UI failure callback.");
        assertEquals(0, successCallbacks.get(),
                "A rejected submission does not report success.");
        assertEquals(1, failureCallbacks.get(),
                "A rejected submission restores the loading state through one failure callback.");
    }

    @Test
    void boundedExecutorLimitsWorkersQueueAndShutsDownGracefully()
            throws InterruptedException {
        ThreadPoolExecutor executor =
                BackgroundTaskExecutor.createBoundedExecutor(2, 1, "bounded-test");
        CountDownLatch workersStarted = new CountDownLatch(2);
        CountDownLatch releaseWorkers = new CountDownLatch(1);
        AtomicInteger activeWorkers = new AtomicInteger();
        AtomicInteger maximumActiveWorkers = new AtomicInteger();
        AtomicInteger completedTasks = new AtomicInteger();
        AtomicReference<Throwable> workerFailure = new AtomicReference<>();
        AtomicReference<Boolean> daemonWorker = new AtomicReference<>();

        Runnable task = () -> {
            daemonWorker.set(Thread.currentThread().isDaemon());
            int active = activeWorkers.incrementAndGet();
            maximumActiveWorkers.accumulateAndGet(active, Math::max);
            workersStarted.countDown();
            try {
                releaseWorkers.await();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                workerFailure.set(exception);
            } finally {
                activeWorkers.decrementAndGet();
                completedTasks.incrementAndGet();
            }
        };

        try {
            executor.execute(task);
            executor.execute(task);
            assertTrue(workersStarted.await(10, TimeUnit.SECONDS),
                    "Both configured workers should start.");

            executor.execute(task);
            assertEquals(1, executor.getQueue().size(),
                    "Only the configured number of waiting tasks can be queued.");
            assertThrows(RejectedExecutionException.class,
                    () -> executor.execute(task),
                    "Submissions beyond worker and queue capacity are rejected.");

            executor.shutdown();
            assertFalse(executor.isTerminated(),
                    "Shutdown drains accepted work without interrupting active tasks.");
            assertThrows(RejectedExecutionException.class,
                    () -> executor.execute(task),
                    "A shut-down executor rejects new work.");
            releaseWorkers.countDown();

            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS),
                    "Accepted work should drain after shutdown.");
            assertEquals(3, completedTasks.get(),
                    "All accepted tasks complete.");
            assertEquals(2, maximumActiveWorkers.get(),
                    "Concurrent execution reaches but never exceeds the limit.");
            assertNull(workerFailure.get(), "No worker should be interrupted.");
            assertEquals(Boolean.TRUE, daemonWorker.get(),
                    "Background executor workers remain daemon threads.");
        } finally {
            releaseWorkers.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void shutdownDiscardsRunnerPendingWorkWithoutInterruptingAcceptedTasks()
            throws Exception {
        startJavaFx();
        BackgroundTaskExecutor executor =
                BackgroundTaskExecutor.createForTesting(1, 2, "shutdown-test");
        LatestTaskRunner<String> runner = new LatestTaskRunner<>(executor);
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);
        AtomicInteger executed = new AtomicInteger();
        AtomicInteger callbacks = new AtomicInteger();
        AtomicReference<Throwable> workerFailure = new AtomicReference<>();
        AtomicReference<Throwable> postShutdownSubmissionFailure =
                new AtomicReference<>();

        try {
            ControlledTaskExecutor.runOnFxAndWait(() -> {
                runner.submit(
                        () -> {
                            executed.incrementAndGet();
                            firstStarted.countDown();
                            try {
                                releaseFirst.await();
                            } catch (InterruptedException exception) {
                                Thread.currentThread().interrupt();
                                workerFailure.set(exception);
                            }
                            return "first";
                        },
                        ignored -> callbacks.incrementAndGet(),
                        ignored -> callbacks.incrementAndGet());
            });
            assertTrue(firstStarted.await(10, TimeUnit.SECONDS),
                    "The first task should be running before shutdown.");

            ControlledTaskExecutor.runOnFxAndWait(() -> {
                runner.submit(
                        () -> {
                            executed.incrementAndGet();
                            secondStarted.countDown();
                            return "second";
                        },
                        ignored -> callbacks.incrementAndGet(),
                        ignored -> callbacks.incrementAndGet());
                runner.submit(
                        () -> {
                            executed.incrementAndGet();
                            return "pending";
                        },
                        ignored -> callbacks.incrementAndGet(),
                        ignored -> callbacks.incrementAndGet());
            });

            ControlledTaskExecutor.runOnFxAndWait(executor::shutdownExecutor);
            ControlledTaskExecutor.runOnFxAndWait(() -> {
                try {
                    runner.submit(
                            () -> "after-shutdown",
                            ignored -> callbacks.incrementAndGet(),
                            ignored -> callbacks.incrementAndGet());
                } catch (Throwable exception) {
                    postShutdownSubmissionFailure.set(exception);
                }
            });
            assertTrue(postShutdownSubmissionFailure.get()
                            instanceof RejectedExecutionException,
                    "A closed runner rejects new requests without scheduling callbacks.");

            releaseFirst.countDown();
            assertTrue(secondStarted.await(10, TimeUnit.SECONDS),
                    "Already accepted queued work should drain after shutdown.");
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS),
                    "The executor should terminate after accepted work completes.");
            ControlledTaskExecutor.runOnFxAndWait(() -> {});

            assertEquals(2, executed.get(),
                    "The running and accepted queued tasks finish; runner-pending work is discarded.");
            assertEquals(0, callbacks.get(),
                    "Shutdown suppresses success and failure callbacks.");
            assertNull(workerFailure.get(),
                    "Shutdown must not interrupt a database operation.");
        } finally {
            releaseFirst.countDown();
            ControlledTaskExecutor.runOnFxAndWait(executor::shutdownExecutor);
        }
    }

    @Test
    void submissionRacingExecutorShutdownUsesRejectionCleanup()
            throws Exception {
        startJavaFx();
        ThreadPoolExecutor executor =
                BackgroundTaskExecutor.createBoundedExecutor(1, 1, "race-test");
        CountDownLatch executeEntered = new CountDownLatch(1);
        CountDownLatch allowExecute = new CountDownLatch(1);
        CountDownLatch submissionFinished = new CountDownLatch(1);
        AtomicInteger successCallbacks = new AtomicInteger();
        AtomicInteger failureCallbacks = new AtomicInteger();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Executor racingExecutor = command -> {
            executeEntered.countDown();
            try {
                if (!allowExecute.await(10, TimeUnit.SECONDS)) {
                    throw new RejectedExecutionException("Timed out at submit barrier.");
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new RejectedExecutionException(
                        "Submission barrier was interrupted.", exception);
            }
            executor.execute(command);
        };
        LatestTaskRunner<String> runner = new LatestTaskRunner<>(racingExecutor);

        try {
            Platform.runLater(() -> {
                try {
                    runner.submit(
                            () -> "never-run",
                            ignored -> successCallbacks.incrementAndGet(),
                            thrown -> {
                                assertTrue(Platform.isFxApplicationThread(),
                                        "Rejection cleanup remains on the FX thread.");
                                failure.set(thrown);
                                failureCallbacks.incrementAndGet();
                            });
                } finally {
                    submissionFinished.countDown();
                }
            });
            assertTrue(executeEntered.await(10, TimeUnit.SECONDS),
                    "Submission should reach the executor before shutdown.");
            executor.shutdown();
            allowExecute.countDown();
            assertTrue(submissionFinished.await(10, TimeUnit.SECONDS),
                    "Rejected submission should complete its FX callback path.");
            assertTrue(failure.get() instanceof RejectedExecutionException,
                    "A shutdown race must report executor rejection.");

            ControlledTaskExecutor.runOnFxAndWait(() ->
                    runner.submit(
                            () -> "also-rejected",
                            ignored -> successCallbacks.incrementAndGet(),
                            thrown -> failureCallbacks.incrementAndGet()));
            assertEquals(2, failureCallbacks.get(),
                    "A rejected task does not leave the runner busy.");
            assertEquals(0, successCallbacks.get(),
                    "Rejected work never reports success.");
        } finally {
            allowExecute.countDown();
            executor.shutdownNow();
        }
    }

    private static void startJavaFx() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        try {
            Platform.startup(started::countDown);
        } catch (IllegalStateException exception) {
            started.countDown();
        }
        assertTrue(started.await(10, TimeUnit.SECONDS),
                "JavaFX toolkit should start.");
    }
}
