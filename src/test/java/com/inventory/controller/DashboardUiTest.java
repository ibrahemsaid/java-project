package com.inventory.controller;

import com.inventory.model.DashboardSnapshot;
import com.inventory.model.Sale;
import com.inventory.model.StockMovement;
import com.inventory.service.DashboardService;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public final class DashboardUiTest {
    private static final AuthenticatedSession ADMIN =
            new AuthenticatedSession(20, "admin", "ADMIN");
    private static final AuthenticatedSession USER =
            new AuthenticatedSession(21, "cashier", "USER");

    @Test
    void adminSnapshotAndUserRestrictionsAreRendered() throws Exception {
        CountDownLatch toolkitStarted = new CountDownLatch(1);
        try {
            Platform.startup(toolkitStarted::countDown);
        } catch (IllegalStateException exception) {
            toolkitStarted.countDown();
        }
        require(toolkitStarted.await(10, TimeUnit.SECONDS),
                "JavaFX toolkit should start.");

        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        FakeDashboardService adminService =
                new FakeDashboardService(adminSnapshot());
        AtomicReference<DashboardController> adminController =
                new AtomicReference<>();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            try {
                DashboardController controller =
                        loadDashboard(adminService, executor, ADMIN);
                adminController.set(controller);
            } catch (IOException exception) {
                throw new AssertionError("Dashboard FXML could not load.", exception);
            }
        });
        require(executor.pendingCount() == 1,
                "Dashboard initialization queues one background refresh.");
        executor.runNextAndWait();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            require("2".equals(fxLabel(adminController.get(), "productsValue")),
                    "Admin dashboard renders product count.");
            require("1".equals(fxLabel(adminController.get(), "lowStockValue")),
                    "Admin dashboard renders low-stock count.");
            require("1".equals(fxLabel(adminController.get(), "outOfStockValue")),
                    "Admin dashboard renders out-of-stock count.");
            require(((HBox) fxField(adminController.get(), "adminStockCards")).isVisible(),
                    "Admin dashboard shows administrative stock cards.");
            require(((VBox) fxField(
                            adminController.get(), "recentMovementsSection")).isVisible(),
                    "Admin dashboard shows recent stock activity.");
            require(tableSize(adminController.get(), "recentSalesTable") == 1,
                    "Admin dashboard renders visible recent sales.");
            require(tableSize(adminController.get(), "recentMovementsTable") == 1,
                    "Admin dashboard renders recent stock activity.");
        });

        FakeDashboardService userService =
                new FakeDashboardService(userSnapshot());
        AtomicReference<DashboardController> userController =
                new AtomicReference<>();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            try {
                userController.set(loadDashboard(userService, executor, USER));
            } catch (IOException exception) {
                throw new AssertionError("User Dashboard FXML could not load.", exception);
            }
        });
        require(executor.pendingCount() == 1,
                "User dashboard queues one session-protected refresh.");
        executor.runNextAndWait();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            require("Hidden".equals(fxLabel(userController.get(), "lowStockValue")),
                    "USER dashboard hides low-stock metrics.");
            require("Hidden".equals(fxLabel(userController.get(), "outOfStockValue")),
                    "USER dashboard hides out-of-stock metrics.");
            require(!((HBox) fxField(
                            userController.get(), "adminStockCards")).isVisible(),
                    "USER dashboard hides administrative stock cards.");
            require(!((VBox) fxField(
                            userController.get(), "recentMovementsSection")).isVisible(),
                    "USER dashboard hides stock-movement activity.");
            require(tableSize(userController.get(), "recentMovementsTable") == 0,
                    "USER dashboard has no stock-movement rows.");
        });
    }

    @Test
    void userAdminSectionsStayHiddenDuringLoadingFailureAndEmptyRefresh()
            throws Exception {
        CountDownLatch toolkitStarted = new CountDownLatch(1);
        try {
            Platform.startup(toolkitStarted::countDown);
        } catch (IllegalStateException exception) {
            toolkitStarted.countDown();
        }
        require(toolkitStarted.await(10, TimeUnit.SECONDS),
                "JavaFX toolkit should start.");

        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        FakeDashboardService service = new FakeDashboardService(emptyUserSnapshot());
        service.fail = true;
        AtomicReference<DashboardController> controllerRef = new AtomicReference<>();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            try {
                controllerRef.set(loadDashboard(service, executor, USER));
                assertUserAdminSectionsHidden(controllerRef.get());
            } catch (IOException exception) {
                throw new AssertionError("Dashboard FXML could not load.", exception);
            }
        });

        executor.runNextAndWait();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            assertUserAdminSectionsHidden(controllerRef.get());
            require("Hidden".equals(fxLabel(controllerRef.get(), "lowStockValue")),
                    "Dashboard failure keeps USER stock values hidden.");
        });

        service.fail = false;
        ControlledTaskExecutor.runOnFxAndWait(() ->
                invoke(controllerRef.get(), "refreshDashboard"));
        executor.runNextAndWait();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            assertUserAdminSectionsHidden(controllerRef.get());
            require("0".equals(fxLabel(controllerRef.get(), "salesCountValue")),
                    "An empty USER snapshot is rendered without exposing admin data.");
        });
    }

    @Test
    void newerDashboardRequestStaysVisibleWhenOlderRequestCompletesLast()
            throws Exception {
        CountDownLatch toolkitStarted = new CountDownLatch(1);
        try {
            Platform.startup(toolkitStarted::countDown);
        } catch (IllegalStateException exception) {
            toolkitStarted.countDown();
        }
        require(toolkitStarted.await(10, TimeUnit.SECONDS),
                "JavaFX toolkit should start.");

        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        ControlledDashboardService service =
                new ControlledDashboardService();
        AtomicReference<DashboardController> controllerRef =
                new AtomicReference<>();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            try {
                controllerRef.set(loadDashboard(service, executor, ADMIN));
            } catch (IOException exception) {
                throw new AssertionError("Dashboard FXML could not load.", exception);
            }
        });
        require(executor.pendingCount() == 1,
                "Initial Dashboard refresh is queued once.");

        ControlledTaskExecutor.runOnFxAndWait(() ->
                invoke(controllerRef.get(), "refreshDashboard"));
        require(executor.pendingCount() == 2,
                "A second Dashboard refresh is submitted before the first completes.");

        Thread newerWorker = executor.startLast();
        finishWorker(newerWorker);
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            require("7".equals(fxLabel(controllerRef.get(), "productsValue")),
                    "Newer snapshot is displayed before the older request completes.");
            require("900.00".equals(
                            fxLabel(controllerRef.get(), "salesAmountValue")),
                    "Newer sales amount is displayed before the older request completes.");
        });

        Thread olderWorker = executor.startNext();
        require(service.started.await(10, TimeUnit.SECONDS),
                "Older Dashboard request starts and remains controlled.");
        service.release.countDown();
        finishWorker(olderWorker);
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            require("7".equals(fxLabel(controllerRef.get(), "productsValue")),
                    "Older snapshot must not replace the newer product count.");
            require("900.00".equals(
                            fxLabel(controllerRef.get(), "salesAmountValue")),
                    "Older snapshot must not replace the newer sales amount.");
            require(!((Button) fxField(
                            controllerRef.get(), "refreshButton")).isDisabled(),
                    "Loading controls remain enabled after stale completion.");
        });
    }

    @Test
    void disposeSuppressesOldCallbacksDropsPendingWorkAndPreservesReplacement()
            throws Exception {
        CountDownLatch toolkitStarted = new CountDownLatch(1);
        try {
            Platform.startup(toolkitStarted::countDown);
        } catch (IllegalStateException exception) {
            toolkitStarted.countDown();
        }
        require(toolkitStarted.await(10, TimeUnit.SECONDS),
                "JavaFX toolkit should start.");

        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        DisposalDashboardService service = new DisposalDashboardService();
        AtomicReference<DashboardController> obsoleteRef = new AtomicReference<>();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            try {
                obsoleteRef.set(loadDashboard(service, executor, ADMIN));
            } catch (IOException exception) {
                throw new AssertionError("Obsolete Dashboard could not load.", exception);
            }
        });
        Thread runningWorker = executor.startNext();
        require(service.firstStarted.await(10, TimeUnit.SECONDS),
                "The first dashboard request is running before disposal.");

        ControlledTaskExecutor.runOnFxAndWait(() -> {
            invoke(obsoleteRef.get(), "refreshDashboard");
            invoke(obsoleteRef.get(), "refreshDashboard");
            require(executor.pendingCount() == 1,
                    "Two requests are accepted and the newest third request is runner-pending.");
            obsoleteRef.get().dispose();
        });

        require(runningWorker.isAlive() && service.firstRelease.getCount() == 1,
                "Disposal does not cancel already-running background work.");
        executor.runNextAndWait();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            require("Loading...".equals(fxLabel(obsoleteRef.get(), "productsValue")),
                    "A completed obsolete request cannot mutate the disposed controller.");
            require("Loading dashboard...".equals(
                            fxLabel(obsoleteRef.get(), "statusLabel")),
                    "The obsolete status callback is suppressed.");
        });
        require(service.callCount.get() == 2,
                "The runner-pending third request is discarded at disposal.");

        AtomicReference<DashboardController> replacementRef = new AtomicReference<>();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            try {
                replacementRef.set(loadDashboard(service, executor, ADMIN));
            } catch (IOException exception) {
                throw new AssertionError("Replacement Dashboard could not load.", exception);
            }
        });
        executor.runNextAndWait();
        require("9".equals(fxLabel(replacementRef.get(), "productsValue")),
                "The replacement controller receives its own successful result.");

        service.firstRelease.countDown();
        finishWorker(runningWorker);
        require(!service.firstInterrupted.get(),
                "Disposal did not interrupt the running worker.");
        require("Loading...".equals(fxLabel(obsoleteRef.get(), "productsValue")),
                "Late completion remains suppressed after disposal.");
        require("9".equals(fxLabel(replacementRef.get(), "productsValue")),
                "Late obsolete completion cannot affect the replacement controller.");
    }

    @Test
    void latestTaskRunnerCoalescesPendingRequestsAndRunsNewestNext()
            throws Exception {
        CountDownLatch toolkitStarted = new CountDownLatch(1);
        try {
            Platform.startup(toolkitStarted::countDown);
        } catch (IllegalStateException exception) {
            toolkitStarted.countDown();
        }
        require(toolkitStarted.await(10, TimeUnit.SECONDS),
                "JavaFX toolkit should start.");

        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        AtomicReference<String> displayed = new AtomicReference<>();
        List<String> executedRequests = new CopyOnWriteArrayList<>();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            LatestTaskRunner<String> runner = new LatestTaskRunner<>(executor);
            submitRunnerRequest(runner, "A", executedRequests, displayed);
            submitRunnerRequest(runner, "B", executedRequests, displayed);
            submitRunnerRequest(runner, "C", executedRequests, displayed);
            submitRunnerRequest(runner, "D", executedRequests, displayed);
        });

        require(executor.pendingCount() == 2,
                "Only two tasks per runner may be in flight.");
        finishWorker(executor.startLast());
        require(executor.pendingCount() == 2,
                "Completing one task schedules only the latest coalesced request.");
        finishWorker(executor.startLast());
        finishWorker(executor.startNext());

        require(executedRequests.equals(List.of("B", "D", "A")),
                "The obsolete pending request is discarded and the newest runs.");
        require("D".equals(displayed.get()),
                "Only the latest generation updates the result.");
    }

    @Test
    void rejectedLatestTaskReportsFailureAndAllowsLaterSubmission()
            throws Exception {
        CountDownLatch toolkitStarted = new CountDownLatch(1);
        try {
            Platform.startup(toolkitStarted::countDown);
        } catch (IllegalStateException exception) {
            toolkitStarted.countDown();
        }
        require(toolkitStarted.await(10, TimeUnit.SECONDS),
                "JavaFX toolkit should start.");

        AtomicBoolean reject = new AtomicBoolean(true);
        ControlledTaskExecutor acceptedTasks = new ControlledTaskExecutor();
        Executor executor = command -> {
            if (reject.get()) {
                throw new RejectedExecutionException("Test rejection.");
            }
            acceptedTasks.execute(command);
        };
        LatestTaskRunner<String> runner = new LatestTaskRunner<>(executor);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicReference<String> succeeded = new AtomicReference<>();

        ControlledTaskExecutor.runOnFxAndWait(() ->
                runner.submit(
                        () -> "rejected",
                        succeeded::set,
                        thrown -> {
                            require(Platform.isFxApplicationThread(),
                                    "Rejected-task callbacks run on the FX thread.");
                            failure.set(thrown);
                        }));
        require(failure.get() instanceof RejectedExecutionException,
                "Executor rejection is surfaced to the latest request.");

        reject.set(false);
        ControlledTaskExecutor.runOnFxAndWait(() ->
                runner.submit(
                        () -> "accepted",
                        value -> {
                            require(Platform.isFxApplicationThread(),
                                    "Success callbacks run on the FX thread.");
                            succeeded.set(value);
                        },
                        thrown -> {
                            throw new AssertionError(
                                    "The later request should not fail.", thrown);
                        }));
        acceptedTasks.runNextAndWait();
        require("accepted".equals(succeeded.get()),
                "A rejected task does not leave the runner busy.");
    }

    @Test
    void mainDashboardNavigationLoadsResourcesAndPropagatesSession() throws Exception {
        CountDownLatch toolkitStarted = new CountDownLatch(1);
        try {
            Platform.startup(toolkitStarted::countDown);
        } catch (IllegalStateException exception) {
            toolkitStarted.countDown();
        }
        require(toolkitStarted.await(10, TimeUnit.SECONDS),
                "JavaFX toolkit should start.");

        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        for (AuthenticatedSession session : new AuthenticatedSession[]{ADMIN, USER}) {
            AtomicReference<MainController> mainRef = new AtomicReference<>();
            ControlledTaskExecutor.runOnFxAndWait(() -> {
                try {
                    FXMLLoader loader = new FXMLLoader(
                            DashboardUiTest.class.getResource(
                                    "/com/inventory/view/main-view.fxml"));
                    loader.setControllerFactory(type -> {
                        if (type == MainController.class) {
                            return mainWithDashboard(executor);
                        }
                        throw new IllegalStateException(
                                "Unexpected controller: " + type.getName());
                    });
                    Parent root = loader.load();
                    MainController main = loader.getController();
                    mainRef.set(main);
                    main.initializeAuthenticatedSession(session);
                    invoke(main, "handleDashboardNavigation");
                    require(root.lookup("#dashboardButton") instanceof Button,
                            "Main Dashboard navigation remains available.");
                    VBox content = (VBox) fxField(main, "contentArea");
                    require(mainSessionField(main) == session,
                            "MainController propagates the authenticated session.");
                    Parent dashboardRoot = (Parent) content.getChildren().get(0);
                    require(dashboardRootLookup(content, "#refreshButton") instanceof Button,
                            "Dashboard FXML is loaded through the Main navigation path.");
                    DashboardController navigated =
                            (DashboardController) fxField(
                                    main, "currentDashboardController");
                    require(navigated != null && sessionField(navigated) == session,
                            "The navigated DashboardController receives the same session.");
                    require(fxField(navigated, "refreshButton")
                                    == dashboardRoot.lookup("#refreshButton"),
                            "The Dashboard FXML controls belong to the navigated controller.");
                    require(dashboardRoot.lookup("#recentSalesTable") instanceof TableView<?>,
                            "The actual navigated Dashboard FXML exposes its sales table.");
                    if (session.isAdmin()) {
                        main.initializeAuthenticatedSession(USER);
                        DashboardController switched =
                                (DashboardController) fxField(
                                        main, "currentDashboardController");
                        require(sessionField(switched) == USER,
                                "A session change creates a Dashboard for the new session.");
                        assertUserAdminSectionsHidden(switched);
                        require("Hidden".equals(fxLabel(navigated, "lowStockValue"))
                                        && tableSize(navigated, "recentMovementsTable") == 0,
                                "The detached ADMIN dashboard clears privileged data.");
                    }
                } catch (IOException exception) {
                    throw new AssertionError("Main Dashboard navigation failed.",
                            exception);
                }
            });
        }

        ControlledTaskExecutor.runOnFxAndWait(() -> {
            FXMLLoader loader;
            try {
                loader = new FXMLLoader(
                        DashboardUiTest.class.getResource(
                                "/com/inventory/view/main-view.fxml"));
                AtomicReference<DashboardController> unused =
                        new AtomicReference<>();
                loader.setControllerFactory(type -> {
                    if (type == MainController.class) {
                    return mainWithDashboard(executor);
                    }
                    throw new IllegalStateException(
                            "Unexpected controller: " + type.getName());
                });
                Parent root = loader.load();
                MainController main = loader.getController();
                org.junit.jupiter.api.Assertions.assertThrows(
                        NullPointerException.class,
                        () -> main.initializeAuthenticatedSession(null),
                        "Missing authenticated session is rejected.");
            } catch (IOException exception) {
                throw new AssertionError("Main FXML could not load.", exception);
            }
        });
    }

    private static MainController mainWithDashboard(
            ControlledTaskExecutor executor) {
        com.inventory.dao.CategoryDao categoryDao =
                new com.inventory.dao.CategoryDao();
        com.inventory.dao.ProductDao productDao =
                new com.inventory.dao.ProductDao();
        com.inventory.dao.SaleDao saleDao =
                new com.inventory.dao.SaleDao();
        com.inventory.dao.SaleItemDao saleItemDao =
                new com.inventory.dao.SaleItemDao();
        com.inventory.dao.StockMovementDao stockMovementDao =
                new com.inventory.dao.StockMovementDao();
        com.inventory.service.CategoryService categoryService =
                new com.inventory.service.CategoryService(categoryDao);
        com.inventory.service.ProductService productService =
                new com.inventory.service.ProductService(
                        productDao, categoryDao, stockMovementDao);
        com.inventory.service.SaleService saleService =
                new com.inventory.service.SaleService(
                        productDao, saleDao, saleItemDao, stockMovementDao);
        com.inventory.service.ReportService reportService =
                new com.inventory.service.ReportService(
                        new com.inventory.dao.ReportDao());
        com.inventory.service.StockMovementService stockMovementService =
                new com.inventory.service.StockMovementService(
                        productDao, stockMovementDao);
        DashboardService dashboardService =
                new FakeDashboardService(adminSnapshot());
        return new MainController(
                categoryService,
                productService,
                saleService,
                saleDao,
                saleItemDao,
                new com.inventory.service.UserService(
                        new com.inventory.dao.UserDao()),
                reportService,
                stockMovementService,
                dashboardService);
    }

    private static AuthenticatedSession sessionField(
            DashboardController controller) {
        try {
            var field = DashboardController.class.getDeclaredField(
                    "authenticatedSession");
            field.setAccessible(true);
            return (AuthenticatedSession) field.get(controller);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Could not inspect Dashboard session.",
                    exception);
        }
    }

    private static AuthenticatedSession mainSessionField(MainController controller) {
        try {
            var field = MainController.class.getDeclaredField("authenticatedSession");
            field.setAccessible(true);
            return (AuthenticatedSession) field.get(controller);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Could not inspect Main session.", exception);
        }
    }

    private static void invoke(Object target, String methodName) {
        try {
            var method = target.getClass().getDeclaredMethod(methodName);
            method.setAccessible(true);
            method.invoke(target);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
    }

    private static void submitRunnerRequest(
            LatestTaskRunner<String> runner,
            String name,
            List<String> executedRequests,
            AtomicReference<String> displayed) {
        runner.submit(
                () -> {
                    executedRequests.add(name);
                    return name;
                },
                value -> {
                    require(Platform.isFxApplicationThread(),
                            "Latest-task success callbacks run on the FX thread.");
                    displayed.set(value);
                },
                failure -> {
                    throw new AssertionError("Unexpected controlled-task failure.",
                            failure);
                });
    }

    private static void finishWorker(Thread worker) throws InterruptedException {
        worker.join(TimeUnit.SECONDS.toMillis(10));
        require(!worker.isAlive(), "Controlled background task should finish.");
        ControlledTaskExecutor.runOnFxAndWait(() -> {});
    }

    @Test
    void dashboardFailureUsesSafeErrorStateAndReenablesRefresh() throws Exception {
        CountDownLatch toolkitStarted = new CountDownLatch(1);
        try {
            Platform.startup(toolkitStarted::countDown);
        } catch (IllegalStateException exception) {
            toolkitStarted.countDown();
        }
        require(toolkitStarted.await(10, TimeUnit.SECONDS),
                "JavaFX toolkit should start.");

        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        FakeDashboardService service = new FakeDashboardService(null);
        service.fail = true;
        AtomicReference<DashboardController> controllerRef =
                new AtomicReference<>();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            try {
                controllerRef.set(loadDashboard(service, executor, ADMIN));
            } catch (IOException exception) {
                throw new AssertionError("Dashboard FXML could not load.", exception);
            }
        });
        require(executor.pendingCount() == 1,
                "Failed dashboard refresh is queued once.");
        executor.runNextAndWait();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            require("Unable to load dashboard data. Refresh to try again.".equals(
                            fxLabel(controllerRef.get(), "statusLabel")),
                    "Dashboard failure uses a safe error state.");
            require(!((Button) fxField(
                            controllerRef.get(), "refreshButton")).isDisabled(),
                    "Dashboard refresh is re-enabled after failure.");
        });
    }

    private static DashboardController loadDashboard(
            DashboardService service,
            ControlledTaskExecutor executor,
            AuthenticatedSession session) throws IOException {
        FXMLLoader loader = new FXMLLoader(
                DashboardUiTest.class.getResource(
                        "/com/inventory/view/dashboard-view.fxml"));
        loader.setControllerFactory(type -> {
            if (type == DashboardController.class) {
                return new DashboardController(service, session, executor);
            }
            throw new IllegalStateException("Unexpected controller: " + type.getName());
        });
        loader.load();
        return loader.getController();
    }

    private static DashboardSnapshot adminSnapshot() {
        return new DashboardSnapshot(
                true,
                2,
                2,
                1,
                new BigDecimal("100.00"),
                1,
                1,
                List.of(new Sale(
                        1,
                        20,
                        LocalDateTime.of(2026, 11, 28, 12, 0),
                        new BigDecimal("100.00"))),
                List.of(new StockMovement(
                        99,
                        10,
                        20,
                        com.inventory.model.StockMovementType.ADJUSTMENT,
                        2,
                        5,
                        7,
                        "Inventory correction",
                        null,
                        LocalDateTime.of(2026, 11, 28, 11, 0))));
    }

    private static DashboardSnapshot userSnapshot() {
        return new DashboardSnapshot(
                false,
                2,
                2,
                1,
                new BigDecimal("100.00"),
                0,
                0,
                List.of(new Sale(
                        1,
                        21,
                        LocalDateTime.of(2026, 11, 28, 12, 0),
                        new BigDecimal("100.00"))),
                List.of());
    }

    private static DashboardSnapshot emptyUserSnapshot() {
        return new DashboardSnapshot(
                false,
                0,
                0,
                0,
                BigDecimal.ZERO.setScale(2),
                0,
                0,
                List.of(),
                List.of());
    }

    private static void assertUserAdminSectionsHidden(DashboardController controller) {
        require(!((HBox) fxField(controller, "adminStockCards")).isVisible(),
                "USER never sees the administrative stock cards.");
        require(!((HBox) fxField(controller, "adminStockCards")).isManaged(),
                "Hidden USER stock cards do not occupy layout space.");
        require(!((VBox) fxField(controller, "recentMovementsSection")).isVisible(),
                "USER never sees the recent movement section.");
        require(!((VBox) fxField(controller, "recentMovementsSection")).isManaged(),
                "Hidden USER movement section does not occupy layout space.");
        require(tableSize(controller, "recentMovementsTable") == 0,
                "USER has no administrative stock-movement rows.");
        require("Hidden".equals(fxLabel(controller, "lowStockValue"))
                        && "Hidden".equals(fxLabel(controller, "outOfStockValue")),
                "USER stock metrics remain hidden.");
    }

    private static String fxLabel(DashboardController controller, String name) {
        return ((Label) fxField(controller, name)).getText();
    }

    private static javafx.scene.Node dashboardRootLookup(
            VBox content, String selector) {
        if (content.getChildren().isEmpty()) {
            return null;
        }
        return content.getChildren().get(0).lookup(selector);
    }

    private static int tableSize(DashboardController controller, String name) {
        return ((TableView<?>) fxField(controller, name)).getItems().size();
    }

    private static Object fxField(Object controller, String name) {
        try {
            var field = controller.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(controller);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
    }

    private static LatestTaskRunner<DashboardSnapshot> dashboardRunner(
            DashboardController controller) {
        try {
            var field = DashboardController.class.getDeclaredField("dashboardTasks");
            field.setAccessible(true);
            return (LatestTaskRunner<DashboardSnapshot>) field.get(controller);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Could not access dashboard task runner.", exception);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final class ControlledDashboardService extends DashboardService {
        private final CountDownLatch started = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final AtomicInteger callCount = new AtomicInteger();

        private ControlledDashboardService() {
            super(
                    new com.inventory.service.ProductService(
                            new com.inventory.dao.ProductDao(),
                            new com.inventory.dao.CategoryDao(),
                            new com.inventory.dao.StockMovementDao()),
                    new com.inventory.service.CategoryService(
                            new com.inventory.dao.CategoryDao()),
                    new com.inventory.service.SaleService(
                            new com.inventory.dao.ProductDao(),
                            new com.inventory.dao.SaleDao(),
                            new com.inventory.dao.SaleItemDao(),
                            new com.inventory.dao.StockMovementDao()),
                    new com.inventory.service.ReportService(
                            new com.inventory.dao.ReportDao()),
                    new com.inventory.service.StockMovementService(
                            new com.inventory.dao.ProductDao(),
                            new com.inventory.dao.StockMovementDao()));
        }

        @Override
        public DashboardSnapshot getSnapshot(AuthenticatedSession session)
                throws SQLException {
            int call = callCount.incrementAndGet();
            if (call == 1) {
                return new DashboardSnapshot(
                        true,
                        7,
                        4,
                        3,
                        new BigDecimal("900.00"),
                        2,
                        1,
                        List.of(),
                        List.of());
            }
            if (call == 2) {
                started.countDown();
                try {
                    require(release.await(10, TimeUnit.SECONDS),
                            "Older dashboard refresh should be released.");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new SQLException(
                            "Older dashboard refresh was interrupted.", exception);
                }
                return adminSnapshot();
            }
            return new DashboardSnapshot(
                    true,
                    7,
                    4,
                    3,
                    new BigDecimal("900.00"),
                    2,
                    1,
                    List.of(),
                    List.of());
        }
    }

    private static final class DisposalDashboardService extends DashboardService {
        private final CountDownLatch firstStarted = new CountDownLatch(1);
        private final CountDownLatch firstRelease = new CountDownLatch(1);
        private final AtomicBoolean firstInterrupted = new AtomicBoolean();
        private final AtomicInteger callCount = new AtomicInteger();

        private DisposalDashboardService() {
            super(
                    new com.inventory.service.ProductService(
                            new com.inventory.dao.ProductDao(),
                            new com.inventory.dao.CategoryDao(),
                            new com.inventory.dao.StockMovementDao()),
                    new com.inventory.service.CategoryService(
                            new com.inventory.dao.CategoryDao()),
                    new com.inventory.service.SaleService(
                            new com.inventory.dao.ProductDao(),
                            new com.inventory.dao.SaleDao(),
                            new com.inventory.dao.SaleItemDao(),
                            new com.inventory.dao.StockMovementDao()),
                    new com.inventory.service.ReportService(
                            new com.inventory.dao.ReportDao()),
                    new com.inventory.service.StockMovementService(
                            new com.inventory.dao.ProductDao(),
                            new com.inventory.dao.StockMovementDao()));
        }

        @Override
        public DashboardSnapshot getSnapshot(AuthenticatedSession session)
                throws SQLException {
            int call = callCount.incrementAndGet();
            if (call == 1) {
                firstStarted.countDown();
                try {
                    if (!firstRelease.await(10, TimeUnit.SECONDS)) {
                        throw new SQLException("Disposal test gate timed out.");
                    }
                } catch (InterruptedException exception) {
                    firstInterrupted.set(true);
                    Thread.currentThread().interrupt();
                    throw new SQLException("Running work was interrupted.", exception);
                }
                return snapshot(1);
            }
            return snapshot(call == 2 ? 2 : 9);
        }

        private DashboardSnapshot snapshot(long productCount) {
            return new DashboardSnapshot(
                    true,
                    productCount,
                    1,
                    0,
                    BigDecimal.ZERO.setScale(2),
                    0,
                    0,
                    List.of(),
                    List.of());
        }
    }

    private static final class FakeDashboardService extends DashboardService {
        private final DashboardSnapshot snapshot;
        private boolean fail;

        private FakeDashboardService(DashboardSnapshot snapshot) {
            super(
                    new com.inventory.service.ProductService(
                            new com.inventory.dao.ProductDao(),
                            new com.inventory.dao.CategoryDao(),
                            new com.inventory.dao.StockMovementDao()),
                    new com.inventory.service.CategoryService(
                            new com.inventory.dao.CategoryDao()),
                    new com.inventory.service.SaleService(
                            new com.inventory.dao.ProductDao(),
                            new com.inventory.dao.SaleDao(),
                            new com.inventory.dao.SaleItemDao(),
                            new com.inventory.dao.StockMovementDao()),
                    new com.inventory.service.ReportService(
                            new com.inventory.dao.ReportDao()),
                    new com.inventory.service.StockMovementService(
                            new com.inventory.dao.ProductDao(),
                            new com.inventory.dao.StockMovementDao()));
            this.snapshot = snapshot;
        }

        @Override
        public DashboardSnapshot getSnapshot(AuthenticatedSession session)
                throws SQLException {
            if (fail) {
                throw new SQLException("Intentional dashboard failure.");
            }
            return snapshot;
        }
    }
}
