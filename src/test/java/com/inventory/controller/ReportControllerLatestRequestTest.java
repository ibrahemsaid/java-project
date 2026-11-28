package com.inventory.controller;

import com.inventory.dao.ReportDao;
import com.inventory.model.InventoryReportRow;
import com.inventory.model.SalesSummary;
import com.inventory.model.StockMovementReportRow;
import com.inventory.model.StockMovementType;
import com.inventory.model.StockStatus;
import com.inventory.service.ReportService;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ReportControllerLatestRequestTest {
    private static final AuthenticatedSession ADMIN =
            new AuthenticatedSession(1, "admin", "ADMIN");

    @BeforeAll
    static void startJavaFx() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        Platform.startup(started::countDown);
        assertTrue(started.await(10, TimeUnit.SECONDS));
    }

    @AfterAll
    static void stopJavaFx() {
        Platform.exit();
    }

    @Test
    void dateReportsKeepLatestRangesAndDoNotRefreshUnrelatedReports()
            throws Exception {
        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        FakeReportService service = new FakeReportService();
        AtomicReference<ReportController> controllerReference = new AtomicReference<>();
        runFx(() -> {
            try {
                controllerReference.set(loadReports(service, executor));
            } catch (IOException exception) {
                throw new AssertionError("Reports view could not be loaded.", exception);
            }
        });
        ReportController controller = controllerReference.get();

        for (int i = 0; i < 4; i++) {
            executor.runNextAndWait();
        }
        assertEquals(1, service.inventoryCalls.get());
        assertEquals(1, service.lowStockCalls.get());

        LocalDate oldSalesStart = LocalDate.of(2026, 11, 1);
        LocalDate oldSalesEnd = LocalDate.of(2026, 11, 10);
        LocalDate latestSalesStart = LocalDate.of(2026, 11, 18);
        LocalDate latestSalesEnd = LocalDate.of(2026, 11, 28);
        Gate staleSales = new Gate(false);
        service.blockNextSales(staleSales);
        runFx(() -> {
            setDate(controller, "salesStartDate", oldSalesStart);
            setDate(controller, "salesEndDate", oldSalesEnd);
            invoke(controller, "refreshSales");
        });
        Thread slowSales = executor.startNext();
        assertTrue(staleSales.started.await(10, TimeUnit.SECONDS));
        runFx(() -> {
            setDate(controller, "salesStartDate", latestSalesStart);
            setDate(controller, "salesEndDate", latestSalesEnd);
            invoke(controller, "refreshSales");
        });
        staleSales.release.countDown();
        finishWorker(slowSales);
        executor.runNextAndWait();

        assertEquals(new DateRange(latestSalesStart, latestSalesEnd),
                last(service.salesRanges));
        assertEquals("28.00", fxLabel(controller, "salesTotalLabel"));
        assertEquals("Inclusive start date through end of selected end date.",
                fxLabel(controller, "salesStatusLabel"));

        LocalDate oldMovementStart = LocalDate.of(2026, 11, 2);
        LocalDate oldMovementEnd = LocalDate.of(2026, 11, 12);
        LocalDate latestMovementStart = LocalDate.of(2026, 11, 20);
        LocalDate latestMovementEnd = LocalDate.of(2026, 11, 28);
        Gate failedMovement = new Gate(true);
        service.blockNextMovement(failedMovement);
        runFx(() -> {
            setDate(controller, "movementStartDate", oldMovementStart);
            setDate(controller, "movementEndDate", oldMovementEnd);
            invoke(controller, "refreshMovements");
        });
        Thread slowMovement = executor.startNext();
        assertTrue(failedMovement.started.await(10, TimeUnit.SECONDS));
        runFx(() -> {
            setDate(controller, "movementStartDate", latestMovementStart);
            setDate(controller, "movementEndDate", latestMovementEnd);
            invoke(controller, "refreshMovements");
        });
        failedMovement.release.countDown();
        finishWorker(slowMovement);
        executor.runNextAndWait();

        assertEquals(new DateRange(latestMovementStart, latestMovementEnd),
                last(service.movementRanges));
        assertEquals("1 movement", fxLabel(controller, "movementStatusLabel"));
        assertEquals(1, tableSize(controller, "movementTable"));
        assertEquals(1, service.inventoryCalls.get());
        assertEquals(1, service.lowStockCalls.get());

        service.failNextSales();
        runFx(() -> invoke(controller, "refreshSales"));
        executor.runNextAndWait();
        assertEquals("Unable to load sales summary.",
                fxLabel(controller, "salesStatusLabel"));
        assertTrue(!fxLabel(controller, "salesStatusLabel").equals("Loading..."));
    }

    @Test
    void invalidSalesRangeClearsSummaryAndSuppressesLateSuccess()
            throws Exception {
        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        FakeReportService service = new FakeReportService();
        ReportController controller;
        AtomicReference<ReportController> reference = new AtomicReference<>();
        runFx(() -> {
            try {
                reference.set(loadReports(service, executor));
            } catch (IOException exception) {
                throw new AssertionError(exception);
            }
        });
        controller = reference.get();
        runInitialReports(executor);
        assertEquals("28.00", fxLabel(controller, "salesTotalLabel"));
        assertEquals(1, tableSize(controller, "inventoryTable"));

        Gate lateSales = new Gate(false);
        service.blockNextSales(lateSales);
        runFx(() -> {
            setDate(controller, "salesStartDate", LocalDate.of(2026, 11, 1));
            setDate(controller, "salesEndDate", LocalDate.of(2026, 11, 20));
            invoke(controller, "refreshSales");
        });
        Thread worker = executor.startNext();
        assertTrue(lateSales.started.await(10, TimeUnit.SECONDS));

        runFx(() -> {
            setDate(controller, "salesStartDate", LocalDate.of(2026, 11, 21));
            setDate(controller, "salesEndDate", LocalDate.of(2026, 11, 20));
            invoke(controller, "refreshSales");
        });
        assertEquals("—", fxLabel(controller, "salesTotalLabel"));
        assertEquals("—", fxLabel(controller, "salesCountLabel"));
        assertEquals("Start date must not be after end date.",
                fxLabel(controller, "salesStatusLabel"));

        lateSales.release.countDown();
        finishWorker(worker);
        assertEquals("—", fxLabel(controller, "salesTotalLabel"),
                "The old request cannot repopulate invalidated summary data.");
        assertEquals(1, tableSize(controller, "inventoryTable"),
                "Invalid sales dates do not clear the unrelated inventory section.");
    }

    @Test
    void invalidMovementRangeClearsTableAndSuppressesLateSuccess()
            throws Exception {
        ControlledTaskExecutor executor = new ControlledTaskExecutor();
        FakeReportService service = new FakeReportService();
        AtomicReference<ReportController> reference = new AtomicReference<>();
        runFx(() -> {
            try {
                reference.set(loadReports(service, executor));
            } catch (IOException exception) {
                throw new AssertionError(exception);
            }
        });
        ReportController controller = reference.get();
        runInitialReports(executor);
        assertEquals(1, tableSize(controller, "movementTable"));
        String salesTotal = fxLabel(controller, "salesTotalLabel");

        Gate lateMovement = new Gate(false);
        service.blockNextMovement(lateMovement);
        runFx(() -> invoke(controller, "refreshMovements"));
        Thread worker = executor.startNext();
        assertTrue(lateMovement.started.await(10, TimeUnit.SECONDS));

        runFx(() -> {
            setDate(controller, "movementStartDate", LocalDate.of(2026, 11, 22));
            setDate(controller, "movementEndDate", LocalDate.of(2026, 11, 20));
            invoke(controller, "refreshMovements");
        });
        assertEquals(0, tableSize(controller, "movementTable"));
        assertEquals("Start date must not be after end date.",
                fxLabel(controller, "movementStatusLabel"));

        lateMovement.release.countDown();
        finishWorker(worker);
        assertEquals(0, tableSize(controller, "movementTable"),
                "The old movement request cannot repopulate invalidated results.");
        assertEquals(salesTotal, fxLabel(controller, "salesTotalLabel"),
                "Invalid movement dates do not clear the unrelated sales section.");
    }

    private static void runInitialReports(ControlledTaskExecutor executor)
            throws InterruptedException {
        for (int i = 0; i < 4; i++) {
            executor.runNextAndWait();
        }
    }

    private static ReportController loadReports(
            FakeReportService service,
            ControlledTaskExecutor executor) throws IOException {
        FXMLLoader loader = new FXMLLoader(
                ReportControllerLatestRequestTest.class.getResource(
                        "/com/inventory/view/reports-view.fxml"));
        loader.setControllerFactory(type -> {
            if (type == ReportController.class) {
                return new ReportController(service, ADMIN, executor);
            }
            throw new IllegalStateException("Unexpected controller: " + type.getName());
        });
        loader.load();
        return loader.getController();
    }

    private static void setDate(
            ReportController controller, String fieldName, LocalDate value) {
        ((DatePicker) field(controller, fieldName)).setValue(value);
    }

    private static String fxLabel(ReportController controller, String fieldName)
            throws InterruptedException {
        AtomicReference<String> result = new AtomicReference<>();
        runFx(() -> result.set(((Label) field(controller, fieldName)).getText()));
        return result.get();
    }

    private static int tableSize(ReportController controller, String fieldName)
            throws InterruptedException {
        AtomicInteger result = new AtomicInteger();
        runFx(() -> result.set(((TableView<?>) field(controller, fieldName))
                .getItems().size()));
        return result.get();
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

    private static void runFx(Runnable action) throws InterruptedException {
        ControlledTaskExecutor.runOnFxAndWait(action);
    }

    private static DateRange last(Queue<DateRange> ranges) {
        return ranges.stream().reduce((first, second) -> second).orElseThrow();
    }

    private static void finishWorker(Thread worker) throws InterruptedException {
        worker.join(TimeUnit.SECONDS.toMillis(10));
        assertTrue(!worker.isAlive(), "The controlled background task should finish.");
        runFx(() -> {});
    }

    private record DateRange(LocalDate start, LocalDate end) {
    }

    private static final class Gate {
        private final CountDownLatch started = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final boolean fail;

        private Gate(boolean fail) {
            this.fail = fail;
        }
    }

    private static final class FakeReportService extends ReportService {
        private final Queue<DateRange> salesRanges = new ConcurrentLinkedQueue<>();
        private final Queue<DateRange> movementRanges = new ConcurrentLinkedQueue<>();
        private final AtomicInteger inventoryCalls = new AtomicInteger();
        private final AtomicInteger lowStockCalls = new AtomicInteger();
        private volatile Gate nextSalesGate;
        private volatile Gate nextMovementGate;
        private volatile boolean failNextSales;

        private FakeReportService() {
            super(new ReportDao());
        }

        private void blockNextSales(Gate gate) {
            nextSalesGate = gate;
        }

        private void blockNextMovement(Gate gate) {
            nextMovementGate = gate;
        }

        private void failNextSales() {
            failNextSales = true;
        }

        @Override
        public SalesSummary getSalesSummary(
                AuthenticatedSession session, LocalDate start, LocalDate end)
                throws SQLException {
            salesRanges.add(new DateRange(start, end));
            Gate gate = nextSalesGate;
            nextSalesGate = null;
            awaitGate(gate);
            if (failNextSales) {
                failNextSales = false;
                throw new SQLException("Intentional report failure.");
            }
            return new SalesSummary(
                    new BigDecimal(end.getDayOfMonth() + ".00"),
                    1,
                    new BigDecimal("28.00"));
        }

        @Override
        public List<InventoryReportRow> getInventoryReport(AuthenticatedSession session) {
            inventoryCalls.incrementAndGet();
            return List.of(new InventoryReportRow(
                    1, "Mouse", "M-1", "Accessories", 2, 1, StockStatus.IN_STOCK));
        }

        @Override
        public List<StockMovementReportRow> getStockMovementReport(
                AuthenticatedSession session, LocalDate start, LocalDate end)
                throws SQLException {
            movementRanges.add(new DateRange(start, end));
            Gate gate = nextMovementGate;
            nextMovementGate = null;
            awaitGate(gate);
            return List.of(new StockMovementReportRow(
                    1, 1, "Mouse", StockMovementType.ADJUSTMENT,
                    1, 1, 2, 1, "admin", "Count", null,
                    end.atTime(10, 0)));
        }

        @Override
        public List<InventoryReportRow> getLowStockReport(AuthenticatedSession session) {
            lowStockCalls.incrementAndGet();
            return List.of();
        }

        private void awaitGate(Gate gate) throws SQLException {
            if (gate == null) {
                return;
            }
            gate.started.countDown();
            try {
                if (!gate.release.await(10, TimeUnit.SECONDS)) {
                    throw new SQLException("Test gate timed out.");
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new SQLException("Test gate interrupted.", exception);
            }
            if (gate.fail) {
                throw new SQLException("Intentional stale report failure.");
            }
        }
    }
}
