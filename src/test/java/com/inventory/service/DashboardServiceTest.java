package com.inventory.service;

import com.inventory.controller.AuthenticatedSession;
import com.inventory.dao.CategoryDao;
import com.inventory.dao.ProductDao;
import com.inventory.dao.ReportDao;
import com.inventory.dao.StockMovementDao;
import com.inventory.model.Category;
import com.inventory.model.DashboardSnapshot;
import com.inventory.model.InventoryReportRow;
import com.inventory.model.Product;
import com.inventory.model.Sale;
import com.inventory.model.StockMovement;
import com.inventory.model.StockMovementType;
import com.inventory.model.StockStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.lang.reflect.Constructor;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class DashboardServiceTest {
    private static final AuthenticatedSession ADMIN =
            session(20, "admin", "ADMIN");
    private static final AuthenticatedSession USER =
            session(21, "cashier", "USER");

    private static AuthenticatedSession session(long id, String username, String role) {
        try {
            Constructor<AuthenticatedSession> constructor =
                    AuthenticatedSession.class.getDeclaredConstructor(
                            long.class, String.class, String.class);
            constructor.setAccessible(true);
            return constructor.newInstance(id, username, role);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Could not create dashboard test session.", exception);
        }
    }

    @Test
    void adminSnapshotIncludesAdministrativeAndVisibleSalesData() throws SQLException {
        FakeProductService products = new FakeProductService();
        FakeCategoryService categories = new FakeCategoryService();
        FakeSaleService sales = new FakeSaleService();
        FakeReportService reports = new FakeReportService();
        FakeStockMovementService movements = new FakeStockMovementService();
        DashboardService service = new DashboardService(
                products, categories, sales, reports, movements);

        DashboardSnapshot snapshot = service.getSnapshot(ADMIN);

        assertTrue(snapshot.admin());
        assertEquals(2, snapshot.totalProducts());
        assertEquals(2, snapshot.totalCategories());
        assertEquals(2, snapshot.visibleSalesCount());
        assertEquals(new BigDecimal("300.00"), snapshot.visibleSalesAmount());
        assertEquals(2, snapshot.lowStockCount());
        assertEquals(1, snapshot.outOfStockCount());
        assertEquals(2, snapshot.recentSales().size());
        assertEquals(1, snapshot.recentStockMovements().size());
    }

    @Test
    void userSnapshotUsesOnlyOwnSalesAndNeverLoadsAdminData() throws SQLException {
        FakeProductService products = new FakeProductService();
        FakeCategoryService categories = new FakeCategoryService();
        FakeSaleService sales = new FakeSaleService();
        FakeReportService reports = new FakeReportService();
        FakeStockMovementService movements = new FakeStockMovementService();
        DashboardService service = new DashboardService(
                products, categories, sales, reports, movements);

        DashboardSnapshot snapshot = service.getSnapshot(USER);

        assertFalse(snapshot.admin());
        assertEquals(2, snapshot.visibleSalesCount());
        assertEquals(new BigDecimal("300.00"), snapshot.visibleSalesAmount());
        assertEquals(0, snapshot.lowStockCount());
        assertEquals(0, snapshot.outOfStockCount());
        assertTrue(snapshot.recentStockMovements().isEmpty());
        assertEquals(0, reports.calls.get());
        assertEquals(0, movements.calls.get());
        assertEquals(1, sales.calls.get());
    }

    @Test
    void serviceFailureIsNotConvertedToAFalseEmptySnapshot() {
        FakeProductService products = new FakeProductService();
        FakeCategoryService categories = new FakeCategoryService();
        FakeSaleService sales = new FakeSaleService();
        sales.fail = true;
        DashboardService service = new DashboardService(
                products,
                categories,
                sales,
                new FakeReportService(),
                new FakeStockMovementService());

        assertThrows(SQLException.class, () -> service.getSnapshot(ADMIN));
    }

    @Test
    void validEmptySessionsReturnRealZerosAndEmptyCollections() throws SQLException {
        DashboardService adminService = new DashboardService(
                new EmptyProductService(),
                new EmptyCategoryService(),
                new EmptySaleService(),
                new EmptyReportService(),
                new EmptyStockMovementService());

        DashboardSnapshot admin = adminService.getSnapshot(ADMIN);
        assertTrue(admin.admin());
        assertEquals(0, admin.totalProducts());
        assertEquals(0, admin.totalCategories());
        assertEquals(0, admin.visibleSalesCount());
        assertEquals(new BigDecimal("0.00"), admin.visibleSalesAmount());
        assertEquals(0, admin.lowStockCount());
        assertEquals(0, admin.outOfStockCount());
        assertTrue(admin.recentSales().isEmpty());
        assertTrue(admin.recentStockMovements().isEmpty());

        DashboardService userService = new DashboardService(
                new EmptyProductService(),
                new EmptyCategoryService(),
                new EmptySaleService(),
                new EmptyReportService(),
                new EmptyStockMovementService());
        DashboardSnapshot user = userService.getSnapshot(USER);
        assertFalse(user.admin());
        assertEquals(0, user.visibleSalesCount());
        assertEquals(new BigDecimal("0.00"), user.visibleSalesAmount());
        assertTrue(user.recentSales().isEmpty());
        assertTrue(user.recentStockMovements().isEmpty());
    }

    private static final class EmptyProductService extends ProductService {
        private EmptyProductService() {
            super(new ProductDao(), new CategoryDao(), new StockMovementDao());
        }

        @Override
        public List<Product> getAllProducts() {
            return List.of();
        }
    }

    private static final class EmptyCategoryService extends CategoryService {
        private EmptyCategoryService() {
            super(new CategoryDao());
        }

        @Override
        public List<Category> getAllCategories() {
            return List.of();
        }
    }

    private static final class EmptySaleService extends SaleService {
        private EmptySaleService() {
            super(
                    new ProductDao(),
                    new com.inventory.dao.SaleDao(),
                    new com.inventory.dao.SaleItemDao(),
                    new StockMovementDao());
        }

        @Override
        public List<Sale> getSales(AuthenticatedSession session) {
            return List.of();
        }
    }

    private static final class EmptyReportService extends ReportService {
        private EmptyReportService() {
            super(
                    new ReportDao(),
                    new StockMovementService(
                            new ProductDao(), new StockMovementDao()));
        }

        @Override
        public List<InventoryReportRow> getLowStockReport(
                AuthenticatedSession session) {
            return List.of();
        }
    }

    private static final class EmptyStockMovementService extends StockMovementService {
        private EmptyStockMovementService() {
            super(new ProductDao(), new StockMovementDao());
        }

        @Override
        public List<StockMovement> getAllMovements(
                AuthenticatedSession session) {
            return List.of();
        }
    }

    private static final class FakeProductService extends ProductService {
        private FakeProductService() {
            super(new ProductDao(), new CategoryDao(), new StockMovementDao());
        }

        @Override
        public List<Product> getAllProducts() {
            return List.of(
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
        }
    }

    private static final class FakeCategoryService extends CategoryService {
        private FakeCategoryService() {
            super(new CategoryDao());
        }

        @Override
        public List<Category> getAllCategories() {
            return List.of(
                    new Category(1, "Office"),
                    new Category(2, "Computer"));
        }
    }

    private static final class FakeSaleService extends SaleService {
        private final AtomicInteger calls = new AtomicInteger();
        private boolean fail;

        private FakeSaleService() {
            super(
                    new ProductDao(),
                    new com.inventory.dao.SaleDao(),
                    new com.inventory.dao.SaleItemDao(),
                    new StockMovementDao());
        }

        @Override
        public List<Sale> getSales(AuthenticatedSession session) throws SQLException {
            calls.incrementAndGet();
            if (fail) {
                throw new SQLException("Intentional dashboard failure.");
            }
            return List.of(
                    new Sale(
                            1,
                            session.getUserId(),
                            LocalDateTime.of(2026, 11, 28, 12, 0),
                            new BigDecimal("100.00")),
                    new Sale(
                            2,
                            session.getUserId(),
                            LocalDateTime.of(2026, 11, 27, 12, 0),
                            new BigDecimal("200.00")));
        }
    }

    private static final class FakeReportService extends ReportService {
        private final AtomicInteger calls = new AtomicInteger();

        private FakeReportService() {
            super(
                    new ReportDao(),
                    new StockMovementService(
                            new ProductDao(), new StockMovementDao()));
        }

        @Override
        public List<InventoryReportRow> getLowStockReport(
                AuthenticatedSession session) {
            calls.incrementAndGet();
            if (!session.isAdmin()) {
                throw new SecurityException("Admin required.");
            }
            return List.of(
                    new InventoryReportRow(
                            10, "Mouse", "MOUSE-1", "Office",
                            0, 2, StockStatus.OUT_OF_STOCK),
                    new InventoryReportRow(
                            11, "Keyboard", "KEY-1", "Computer",
                            1, 2, StockStatus.LOW_STOCK));
        }
    }

    private static final class FakeStockMovementService extends StockMovementService {
        private final AtomicInteger calls = new AtomicInteger();

        private FakeStockMovementService() {
            super(new ProductDao(), new StockMovementDao());
        }

        @Override
        public List<StockMovement> getAllMovements(
                AuthenticatedSession session) {
            calls.incrementAndGet();
            if (!session.isAdmin()) {
                throw new SecurityException("Admin required.");
            }
            return List.of(new StockMovement(
                    99, 10, session.getUserId(),
                    StockMovementType.ADJUSTMENT,
                    2, 5, 7,
                    "Inventory correction",
                    null,
                    LocalDateTime.of(2026, 11, 28, 11, 0)));
        }
    }
}
