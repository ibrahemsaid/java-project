package com.inventory;

import com.inventory.controller.AuthenticatedSession;
import com.inventory.dao.CategoryDao;
import com.inventory.dao.ProductDao;
import com.inventory.dao.ReportDao;
import com.inventory.dao.SaleDao;
import com.inventory.dao.SaleItemDao;
import com.inventory.dao.StockMovementDao;
import com.inventory.model.Category;
import com.inventory.model.DashboardSnapshot;
import com.inventory.model.InventoryReportRow;
import com.inventory.model.Product;
import com.inventory.model.Sale;
import com.inventory.model.StockMovement;
import com.inventory.service.CategoryService;
import com.inventory.service.DashboardService;
import com.inventory.service.ProductService;
import com.inventory.service.ReportService;
import com.inventory.service.SaleService;
import com.inventory.service.StockMovementService;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

public final class TestDashboardService extends DashboardService {
    private final Function<AuthenticatedSession, DashboardSnapshot> snapshotProvider;
    private final AtomicInteger requestCount = new AtomicInteger();
    private final CountDownLatch expectedRequests;

    public TestDashboardService(int expectedRequestCount) {
        this(expectedRequestCount, TestDashboardService::emptySnapshot);
    }

    public TestDashboardService(
            int expectedRequestCount,
            Function<AuthenticatedSession, DashboardSnapshot> snapshotProvider) {
        super(
                unusedProductService(),
                unusedCategoryService(),
                unusedSaleService(),
                unusedReportService(),
                unusedStockMovementService());
        if (expectedRequestCount < 1) {
            throw new IllegalArgumentException("Expected request count must be positive.");
        }
        this.expectedRequests = new CountDownLatch(expectedRequestCount);
        this.snapshotProvider = Objects.requireNonNull(snapshotProvider);
    }

    @Override
    public DashboardSnapshot getSnapshot(AuthenticatedSession session)
            throws SQLException {
        requestCount.incrementAndGet();
        expectedRequests.countDown();
        return snapshotProvider.apply(session);
    }

    public int requestCount() {
        return requestCount.get();
    }

    public boolean awaitRequests(long timeout, TimeUnit unit)
            throws InterruptedException {
        return expectedRequests.await(timeout, unit);
    }

    private static DashboardSnapshot emptySnapshot(AuthenticatedSession session) {
        return new DashboardSnapshot(
                session.isAdmin(),
                0,
                0,
                0,
                BigDecimal.ZERO.setScale(2),
                0,
                0,
                List.of(),
                List.of());
    }

    private static ProductService unusedProductService() {
        return new ProductService(
                new ProductDao(), new CategoryDao(), new StockMovementDao()) {
            @Override
            public List<Product> getAllProducts() {
                throw new AssertionError("Test Dashboard must not call ProductService.");
            }
        };
    }

    private static CategoryService unusedCategoryService() {
        return new CategoryService(new CategoryDao()) {
            @Override
            public List<Category> getAllCategories() {
                throw new AssertionError("Test Dashboard must not call CategoryService.");
            }
        };
    }

    private static SaleService unusedSaleService() {
        return new SaleService(
                new ProductDao(),
                new SaleDao(),
                new SaleItemDao(),
                new StockMovementDao()) {
            @Override
            public List<Sale> getSales(AuthenticatedSession session) {
                throw new AssertionError("Test Dashboard must not call SaleService.");
            }
        };
    }

    private static ReportService unusedReportService() {
        return new ReportService(new ReportDao()) {
            @Override
            public List<InventoryReportRow> getLowStockReport(
                    AuthenticatedSession session) {
                throw new AssertionError("Test Dashboard must not call ReportService.");
            }
        };
    }

    private static StockMovementService unusedStockMovementService() {
        return new StockMovementService(new ProductDao(), new StockMovementDao()) {
            @Override
            public List<StockMovement> getAllMovements(AuthenticatedSession session) {
                throw new AssertionError(
                        "Test Dashboard must not call StockMovementService.");
            }
        };
    }
}
