package com.inventory.controller;

import com.inventory.TestDashboardService;
import com.inventory.dao.CategoryDao;
import com.inventory.dao.ProductDao;
import com.inventory.dao.ReportDao;
import com.inventory.dao.StockMovementDao;
import com.inventory.dao.UserDao;
import com.inventory.model.Product;
import com.inventory.model.StockMovement;
import com.inventory.model.StockMovementReportRow;
import com.inventory.model.StockMovementType;
import com.inventory.service.ProductService;
import com.inventory.service.ReportService;
import com.inventory.service.StockMovementService;
import com.inventory.service.UserService;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.TableView;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public final class StockMovementUiTest {
    private static final AuthenticatedSession ADMIN =
            new AuthenticatedSession(20, "admin", "ADMIN");
    private static final AuthenticatedSession USER =
            new AuthenticatedSession(21, "cashier", "USER");

    @Test
    void adminNavigationAndUserRestrictions() throws Exception {
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        try {
            Platform.startup(() -> {});
        } catch (IllegalStateException exception) {
            // The JavaFX toolkit may already be initialized by another test.
        }
        TestDashboardService dashboardService = new TestDashboardService(2);
        Platform.runLater(() -> {
            try {
                FXMLLoader adminLoader = mainLoader(dashboardService);
                Parent adminRoot = adminLoader.load();
                MainController admin = adminLoader.getController();
                admin.initializeAuthenticatedSession(ADMIN);
                require(
                        adminRoot.lookup("#stockMovementsButton") instanceof Button adminButton
                                && adminButton.isVisible()
                                && adminButton.isManaged(),
                        "Admin can see the Stock Movements navigation item.");

                FXMLLoader userLoader = mainLoader(dashboardService);
                Parent userRoot = userLoader.load();
                MainController user = userLoader.getController();
                user.initializeAuthenticatedSession(USER);
                require(
                        userRoot.lookup("#stockMovementsButton") instanceof Button userButton
                                && !userButton.isVisible()
                                && !userButton.isManaged(),
                        "USER cannot see the Stock Movements navigation item.");
                assertThrows(
                        SecurityException.class,
                        () -> new StockMovementController(
                                new FakeStockMovementService(),
                                new FakeProductService(),
                                USER),
                        "USER cannot construct the Stock Movements controller.");
            } catch (Throwable exception) {
                failure.set(exception);
            } finally {
                completed.countDown();
            }
        });
        require(completed.await(10, TimeUnit.SECONDS),
                "Navigation authorization checks should complete.");
        require(dashboardService.awaitRequests(5, TimeUnit.SECONDS)
                        && dashboardService.requestCount() == 2,
                "Both authenticated MainControllers use the test DashboardService.");
        if (failure.get() != null) {
            throw new AssertionError("Stock Movement navigation test failed.", failure.get());
        }
    }

    @Test
    void filtersAdjustmentValidationAndStaleSafeRefresh() throws Exception {
        CountDownLatch toolkitStarted = new CountDownLatch(1);
        try {
            Platform.startup(toolkitStarted::countDown);
        } catch (IllegalStateException exception) {
            toolkitStarted.countDown();
        }
        require(toolkitStarted.await(10, TimeUnit.SECONDS),
                "JavaFX toolkit should start.");

        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        FakeStockMovementService movements = new FakeStockMovementService();
        FakeProductService products = new FakeProductService();
        AtomicReference<StockMovementController> controllerRef =
                new AtomicReference<>();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            try {
                FXMLLoader loader = new FXMLLoader(
                        StockMovementUiTest.class.getResource(
                                "/com/inventory/view/stock-movement-view.fxml"));
                loader.setControllerFactory(type -> {
                    if (type == StockMovementController.class) {
                        return new StockMovementController(
                                movements,
                                products,
                                ADMIN,
                                executor);
                    }
                    throw new IllegalStateException(
                            "Unexpected controller: " + type.getName());
                });
                Parent root = loader.load();
                controllerRef.set(loader.getController());
            } catch (IOException exception) {
                throw new AssertionError("Stock Movement FXML could not load.", exception);
            }
        });
        require(executor.pendingCount() == 2,
                "Initialization queues product and history background tasks.");
        executor.runNextAndWait();
        executor.runNextAndWait();

        StockMovementController controller = controllerRef.get();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            require(tableSize(controller, "movementTable") == 2,
                    "History table displays returned movements.");
            require(statusTextNow(controller).contains("2 movements"),
                    "History status reports the loaded movement count.");

            ComboBox<Object> productFilter =
                    (ComboBox<Object>) field(controller, "productFilter");
            Product mouse = products.products.get(0);
            productFilter.getSelectionModel().select(mouse);
            require(tableSize(controller, "movementTable") == 1,
                    "Product filter limits movement rows.");

            ComboBox<String> typeFilter =
                    (ComboBox<String>) field(controller, "movementTypeFilter");
            typeFilter.getSelectionModel().select("ADJUSTMENT");
            require(tableSize(controller, "movementTable") == 1,
                    "Movement-type filter limits movement rows.");

            DatePicker start = (DatePicker) field(controller, "startDate");
            DatePicker end = (DatePicker) field(controller, "endDate");
            end.setValue(LocalDate.of(2026, 11, 1));
            start.setValue(LocalDate.of(2026, 11, 28));
            invoke(controller, "refreshHistory");
            require("Start date must not be after end date.".equals(
                            statusTextNow(controller)),
                    "Invalid date range is rejected before service access.");
        });
        require(movements.historyCalls.get() == 1,
                "Invalid date range does not submit another history task.");

        ControlledTaskExecutor.runOnFxAndWait(() -> {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> controller.submitAdjustment(10, 0, "Inventory correction"),
                    "Zero quantity is rejected.");
            assertThrows(
                    IllegalArgumentException.class,
                    () -> controller.submitAdjustment(10, 2, " "),
                    "Blank reason is rejected.");
            controller.submitAdjustment(10, 2, "Inventory correction");
            controller.submitAdjustment(10, 3, "Duplicate attempt");
        });
        require(executor.pendingCount() == 1,
                "Duplicate adjustment submission queues only one task.");
        executor.runNextAndWait();
        require(movements.lastSession == ADMIN,
                "Adjustment uses the authenticated Admin session.");
        require(movements.lastProductId == 10,
                "Adjustment uses the selected product ID.");
        require(movements.lastQuantityChange == 2,
                "Adjustment uses the entered quantity change.");
        require("Inventory correction".equals(movements.lastReason),
                "Adjustment uses the entered reason.");
    }

    @Test
    void failedHistoryRefreshClearsRowsAndFiltersCannotRestoreThem() throws Exception {
        startJavaFx();
        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        FakeStockMovementService movements = new FakeStockMovementService();
        StockMovementController controller =
                loadController(executor, movements, new FakeProductService());
        executor.runNextAndWait();
        executor.runNextAndWait();
        require(tableSize(controller, "movementTable") == 2,
                "Initial successful history loads both rows.");

        movements.failNextHistory();
        ControlledTaskExecutor.runOnFxAndWait(() -> invoke(controller, "refreshHistory"));
        executor.runNextAndWait();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            require(tableSize(controller, "movementTable") == 0,
                    "A failed refresh clears visible movement rows.");
            ((javafx.scene.control.TextField) field(controller, "searchField"))
                    .setText("mouse");
            require(tableSize(controller, "movementTable") == 0,
                    "Changing filters cannot restore rows from the failed refresh.");
        });
    }

    @Test
    void reversedRangeDuringHistoryLoadClearsRowsAndRestoresControls()
            throws Exception {
        startJavaFx();
        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        FakeStockMovementService movements = new FakeStockMovementService();
        StockMovementController controller =
                loadController(executor, movements, new FakeProductService());
        executor.runNextAndWait();
        executor.runNextAndWait();
        assertEquals(2, tableSize(controller, "movementTable"));

        CountDownLatch oldStarted = new CountDownLatch(1);
        CountDownLatch releaseOld = new CountDownLatch(1);
        movements.failNextHistoryAfter(oldStarted, releaseOld);
        ControlledTaskExecutor.runOnFxAndWait(() -> invoke(controller, "refreshHistory"));
        Thread oldWorker = executor.startNext();
        assertTrue(oldStarted.await(10, TimeUnit.SECONDS),
                "The old request is in flight before the range becomes invalid.");
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            assertTrue(((Button) field(controller, "refreshButton")).isDisabled(),
                    "History controls are disabled while a request is in flight.");
            ((DatePicker) field(controller, "startDate"))
                    .setValue(LocalDate.of(2026, 11, 28));
            ((DatePicker) field(controller, "endDate"))
                    .setValue(LocalDate.of(2026, 11, 20));
            invoke(controller, "refreshHistory");
            assertEquals(0, tableSize(controller, "movementTable"),
                    "Invalidating an in-flight range clears stale rows.");
            assertFalse(((Button) field(controller, "refreshButton")).isDisabled(),
                    "Invalidating an in-flight range restores the refresh control.");
            assertFalse(((DatePicker) field(controller, "startDate")).isDisabled(),
                    "Invalidating an in-flight range restores date controls.");
            assertEquals("Start date must not be after end date.",
                    statusTextNow(controller));
        });

        releaseOld.countDown();
        finishWorker(oldWorker);
        assertEquals(0, tableSize(controller, "movementTable"),
                "The obsolete request cannot restore rows after invalidation.");
        assertEquals("Start date must not be after end date.",
                statusText(controller));
    }

    @Test
    void missingRangeClearsPreviouslyLoadedHistory() throws Exception {
        startJavaFx();
        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        StockMovementController controller =
                loadController(
                        executor,
                        new FakeStockMovementService(),
                        new FakeProductService());
        executor.runNextAndWait();
        executor.runNextAndWait();
        assertEquals(2, tableSize(controller, "movementTable"));

        ControlledTaskExecutor.runOnFxAndWait(() -> {
            ((DatePicker) field(controller, "startDate")).setValue(null);
            invoke(controller, "refreshHistory");
            assertEquals(0, tableSize(controller, "movementTable"),
                    "A missing range clears rows from the previous valid range.");
            assertFalse(((Button) field(controller, "refreshButton")).isDisabled(),
                    "A missing range leaves history controls enabled.");
            assertEquals("Choose both start and end dates.", statusTextNow(controller));
        });
    }

    @Test
    void obsoleteHistoryFailureCannotEraseNewerSuccessfulRows() throws Exception {
        startJavaFx();
        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        FakeStockMovementService movements = new FakeStockMovementService();
        StockMovementController controller =
                loadController(executor, movements, new FakeProductService());
        executor.runNextAndWait();
        executor.runNextAndWait();

        CountDownLatch oldStarted = new CountDownLatch(1);
        CountDownLatch releaseOld = new CountDownLatch(1);
        movements.failNextHistoryAfter(oldStarted, releaseOld);
        ControlledTaskExecutor.runOnFxAndWait(() -> invoke(controller, "refreshHistory"));
        Thread oldWorker = executor.startNext();
        require(oldStarted.await(10, TimeUnit.SECONDS),
                "The old request reaches its deterministic failure gate.");

        StockMovementReportRow newerRow = movementRow(99, "Latest row");
        movements.returnNextHistory(List.of(newerRow));
        ControlledTaskExecutor.runOnFxAndWait(() -> invoke(controller, "refreshHistory"));
        executor.runNextAndWait();
        require(movementId(controller) == 99,
                "The newer successful history is rendered first.");

        releaseOld.countDown();
        finishWorker(oldWorker);
        require(movementId(controller) == 99,
                "The obsolete failure cannot erase the newer successful history.");
    }

    @Test
    void productLoadingEmptySuccessNonEmptySuccessAndFailureAreDistinct()
            throws Exception {
        startJavaFx();
        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        FakeProductService products = new FakeProductService();
        StockMovementController controller =
                loadController(executor, new FakeStockMovementService(), products);

        ControlledTaskExecutor.runOnFxAndWait(() -> {
            require("Loading products...".equals(productStatus(controller)),
                    "Product loading is distinct from an empty result.");
            require(((Button) field(controller, "adjustButton")).isDisabled(),
                    "Adjustment stays disabled while products are loading.");
        });
        executor.runNextAndWait();
        executor.runNextAndWait();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            require("2 products available for adjustment.".equals(
                            productStatus(controller)),
                    "Successful non-empty product results are shown.");
            require(!((Button) field(controller, "adjustButton")).isDisabled(),
                    "Adjustment is enabled when products are available.");
        });

        products.returnNextProducts(List.of());
        ControlledTaskExecutor.runOnFxAndWait(
                () -> invoke(controller, "refreshProductsAction"));
        executor.runNextAndWait();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            require("No products are available for adjustment.".equals(
                            productStatus(controller)),
                    "An empty message appears only after successful empty completion.");
            require(((Button) field(controller, "adjustButton")).isDisabled(),
                    "Adjustment is disabled for a successful empty result.");
        });

        products.failNextProducts();
        ControlledTaskExecutor.runOnFxAndWait(
                () -> invoke(controller, "refreshProductsAction"));
        executor.runNextAndWait();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            require(productStatus(controller).startsWith("Unable to load products."),
                    "Product failure is distinct from a successful empty result.");
            require(!productStatus(controller).contains("No products"),
                    "Failure is never represented as an empty dataset.");
            require(!((Button) field(controller, "refreshProductsButton")).isDisabled(),
                    "Product retry is restored after failure.");
        });
    }

    @Test
    void disposalSuppressesObsoleteHistoryFailureWithoutAffectingReplacement()
            throws Exception {
        startJavaFx();
        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        FakeStockMovementService movements = new FakeStockMovementService();
        FakeProductService products = new FakeProductService();
        StockMovementController obsolete =
                loadController(executor, movements, products);
        executor.runNextAndWait();

        CountDownLatch oldStarted = new CountDownLatch(1);
        CountDownLatch releaseOld = new CountDownLatch(1);
        movements.failNextHistoryAfter(oldStarted, releaseOld);
        Thread oldWorker = executor.startNext();
        require(oldStarted.await(10, TimeUnit.SECONDS),
                "The old controller has a running history request.");
        ControlledTaskExecutor.runOnFxAndWait(obsolete::dispose);
        String disposedStatus = statusText(obsolete);
        require(oldWorker.isAlive() && releaseOld.getCount() == 1,
                "Disposal suppresses callbacks without cancelling the worker.");

        StockMovementReportRow replacementRow = movementRow(88, "Replacement row");
        movements.returnNextHistory(List.of(replacementRow));
        StockMovementController replacement =
                loadController(executor, movements, products);
        executor.runNextAndWait();
        executor.runNextAndWait();
        require(movementId(replacement) == 88,
                "The replacement controller renders its own history result.");

        releaseOld.countDown();
        finishWorker(oldWorker);
        require(disposedStatus.equals(statusText(obsolete)),
                "A disposed controller's late failure callback is suppressed.");
        require(movementId(replacement) == 88,
                "The old controller's completion cannot clear replacement data.");
    }

    private static StockMovementController loadController(
            ControlledTaskExecutor executor,
            FakeStockMovementService movements,
            FakeProductService products) throws Exception {
        AtomicReference<StockMovementController> controllerRef =
                new AtomicReference<>();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            try {
                FXMLLoader loader = new FXMLLoader(
                        StockMovementUiTest.class.getResource(
                                "/com/inventory/view/stock-movement-view.fxml"));
                loader.setControllerFactory(type -> type == StockMovementController.class
                        ? new StockMovementController(movements, products, ADMIN, executor)
                        : null);
                loader.load();
                controllerRef.set(loader.getController());
            } catch (IOException exception) {
                throw new AssertionError("Stock Movement FXML could not be loaded.", exception);
            }
        });
        return controllerRef.get();
    }

    private static String productStatus(StockMovementController controller) {
        return ((Label) field(controller, "productStatusLabel")).getText();
    }

    private static long movementId(StockMovementController controller)
            throws InterruptedException {
        AtomicReference<Long> result = new AtomicReference<>();
        ControlledTaskExecutor.runOnFxAndWait(() -> {
            TableView<StockMovementReportRow> table =
                    (TableView<StockMovementReportRow>) field(controller, "movementTable");
            result.set(table.getItems().isEmpty()
                    ? -1L
                    : table.getItems().get(0).movementId());
        });
        return result.get();
    }

    private static StockMovementReportRow movementRow(long id, String reason) {
        return new StockMovementReportRow(
                id, 10, "Mouse", StockMovementType.ADJUSTMENT,
                1, 5, 6, 20, "admin", reason, null,
                LocalDateTime.of(2026, 11, 28, 10, 0));
    }

    private static void finishWorker(Thread worker) throws InterruptedException {
        worker.join(TimeUnit.SECONDS.toMillis(10));
        require(!worker.isAlive(), "The controlled background task should finish.");
        ControlledTaskExecutor.runOnFxAndWait(() -> {});
    }

    private static void startJavaFx() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        try {
            Platform.startup(started::countDown);
        } catch (IllegalStateException exception) {
            started.countDown();
        }
        require(started.await(10, TimeUnit.SECONDS),
                "JavaFX toolkit should start.");
    }

    private static FXMLLoader mainLoader(TestDashboardService dashboardService)
            throws IOException {
        FXMLLoader loader = new FXMLLoader(
                StockMovementUiTest.class.getResource(
                        "/com/inventory/view/main-view.fxml"));
        loader.setControllerFactory(type -> {
            if (type == MainController.class) {
                CategoryDao categoryDao = new CategoryDao();
                ProductDao productDao = new ProductDao();
                StockMovementDao stockMovementDao = new StockMovementDao();
                return new MainController(
                        new com.inventory.service.CategoryService(categoryDao),
                        new ProductService(productDao, categoryDao, stockMovementDao),
                        new com.inventory.service.SaleService(
                                productDao,
                                new com.inventory.dao.SaleDao(),
                                new com.inventory.dao.SaleItemDao(),
                                stockMovementDao),
                        new com.inventory.dao.SaleDao(),
                        new com.inventory.dao.SaleItemDao(),
                        new UserService(new UserDao()),
                        new ReportService(new ReportDao()),
                        new StockMovementService(productDao, stockMovementDao),
                        dashboardService);
            }
            throw new IllegalStateException("Unexpected controller: " + type.getName());
        });
        return loader;
    }

    private static String statusText(StockMovementController controller)
            throws InterruptedException {
        AtomicReference<String> value = new AtomicReference<>();
        ControlledTaskExecutor.runOnFxAndWait(
                () -> value.set(((Label) field(controller, "statusLabel")).getText()));
        return value.get();
    }

    private static String statusTextNow(StockMovementController controller) {
        return ((Label) field(controller, "statusLabel")).getText();
    }

    private static int tableSize(StockMovementController controller, String name) {
        TableView<?> table = (TableView<?>) field(controller, name);
        return table.getItems().size();
    }

    private static Object field(Object target, String name) {
        try {
            var field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
    }

    private static void invoke(Object target, String name) {
        try {
            var method = target.getClass().getDeclaredMethod(name);
            method.setAccessible(true);
            method.invoke(target);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final class FakeStockMovementService extends StockMovementService {
        private final AtomicInteger historyCalls = new AtomicInteger();
        private final Queue<HistoryResponse> historyResponses =
                new ConcurrentLinkedQueue<>();
        private AuthenticatedSession lastSession;
        private long lastProductId;
        private int lastQuantityChange;
        private String lastReason;

        private FakeStockMovementService() {
            super(new ProductDao(), new StockMovementDao());
        }

        @Override
        public List<StockMovementReportRow> getStockMovementReport(
                AuthenticatedSession session,
                LocalDate start,
                LocalDate end) {
            historyCalls.incrementAndGet();
            if (!session.isAdmin()) {
                throw new SecurityException("Admin required.");
            }
            HistoryResponse response = historyResponses.poll();
            if (response != null) {
                if (response.started() != null) {
                    response.started().countDown();
                    try {
                        if (!response.release().await(10, TimeUnit.SECONDS)) {
                            throw new AssertionError("History test gate timed out.");
                        }
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError("History test gate interrupted.", exception);
                    }
                }
                if (response.failure()) {
                    throw new IllegalStateException("Injected history failure.");
                }
                return response.rows();
            }
            return defaultHistoryRows();
        }

        private void failNextHistory() {
            historyResponses.add(new HistoryResponse(List.of(), null, null, true));
        }

        private void failNextHistoryAfter(
                CountDownLatch started, CountDownLatch release) {
            historyResponses.add(new HistoryResponse(List.of(), started, release, true));
        }

        private void returnNextHistory(List<StockMovementReportRow> rows) {
            historyResponses.add(new HistoryResponse(rows, null, null, false));
        }

        private List<StockMovementReportRow> defaultHistoryRows() {
            return List.of(
                    new StockMovementReportRow(
                            1, 10, "Mouse", StockMovementType.ADJUSTMENT,
                            2, 5, 7, 20, "admin",
                            "Inventory correction", null,
                            LocalDateTime.of(2026, 11, 28, 10, 0)),
                    new StockMovementReportRow(
                            2, 11, "Keyboard", StockMovementType.SALE,
                            -1, 4, 3, 21, "cashier",
                            "Sale 3", 3L,
                            LocalDateTime.of(2026, 11, 27, 10, 0)));
        }

        @Override
        public StockMovement adjustStock(
                AuthenticatedSession session,
                long productId,
                int quantityChange,
                String reason) {
            lastSession = session;
            lastProductId = productId;
            lastQuantityChange = quantityChange;
            lastReason = reason;
            return new StockMovement(
                    99, productId, session.getUserId(),
                    StockMovementType.ADJUSTMENT,
                    quantityChange,
                    5,
                    5 + quantityChange,
                    reason,
                    null,
                    LocalDateTime.now());
        }

        private record HistoryResponse(
                List<StockMovementReportRow> rows,
                CountDownLatch started,
                CountDownLatch release,
                boolean failure) {
        }
    }

    private static final class FakeProductService extends ProductService {
        private final List<Product> products = List.of(
                new Product(
                        10, "Mouse", "MOUSE-1", 1,
                        new BigDecimal("100.00"),
                        new BigDecimal("150.00"),
                        5, 2),
                new Product(
                        11, "Keyboard", "KEY-1", 1,
                        new BigDecimal("200.00"),
                        new BigDecimal("250.00"),
                        3, 2));
        private final Queue<ProductResponse> productResponses =
                new ConcurrentLinkedQueue<>();

        private FakeProductService() {
            super(new ProductDao(), new CategoryDao(), new StockMovementDao());
        }

        @Override
        public List<Product> getAllProducts() throws SQLException {
            ProductResponse response = productResponses.poll();
            if (response != null) {
                if (response.failure()) {
                    throw new SQLException("Injected product failure.");
                }
                return response.products();
            }
            return products;
        }

        private void returnNextProducts(List<Product> result) {
            productResponses.add(new ProductResponse(result, false));
        }

        private void failNextProducts() {
            productResponses.add(new ProductResponse(List.of(), true));
        }

        private record ProductResponse(List<Product> products, boolean failure) {
        }
    }
}
