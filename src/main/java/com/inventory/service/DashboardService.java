package com.inventory.service;

import com.inventory.controller.AuthenticatedSession;
import com.inventory.model.DashboardSnapshot;
import com.inventory.model.InventoryReportRow;
import com.inventory.model.Sale;
import com.inventory.model.StockMovement;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public class DashboardService {
    private final ProductService productService;
    private final CategoryService categoryService;
    private final SaleService saleService;
    private final ReportService reportService;
    private final StockMovementService stockMovementService;

    public DashboardService(
            ProductService productService,
            CategoryService categoryService,
            SaleService saleService,
            ReportService reportService,
            StockMovementService stockMovementService) {
        this.productService = Objects.requireNonNull(productService);
        this.categoryService = Objects.requireNonNull(categoryService);
        this.saleService = Objects.requireNonNull(saleService);
        this.reportService = Objects.requireNonNull(reportService);
        this.stockMovementService = Objects.requireNonNull(stockMovementService);
    }

    public DashboardSnapshot getSnapshot(AuthenticatedSession session)
            throws SQLException {
        requireValidSession(session);

        long totalProducts = productService.getAllProducts().size();
        long totalCategories = categoryService.getAllCategories().size();
        List<Sale> visibleSales = saleService.getSales(session);
        BigDecimal visibleSalesAmount = visibleSales.stream()
                .map(sale -> sale.getTotalAmount())
                .map(amount -> amount == null
                        ? null
                        : amount.setScale(2, RoundingMode.HALF_UP))
                .peek(amount -> {
                    if (amount == null) {
                        throw new IllegalStateException(
                                "A visible invoice has no total amount.");
                    }
                })
                .reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        List<Sale> recentSales = visibleSales.stream()
                .sorted(Comparator
                        .comparing(
                                Sale::getSaleDate,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .reversed()
                        .thenComparing(Sale::getId, Comparator.reverseOrder()))
                .limit(5)
                .toList();

        if (!session.isAdmin()) {
            return new DashboardSnapshot(
                    false,
                    totalProducts,
                    totalCategories,
                    visibleSales.size(),
                    visibleSalesAmount,
                    0,
                    0,
                    recentSales,
                    List.of());
        }

        List<InventoryReportRow> lowStock =
                reportService.getLowStockReport(session);
        long lowStockCount = lowStock.size();
        long outOfStockCount = lowStock.stream()
                .filter(row -> row.quantity() == 0)
                .count();
        List<StockMovement> recentMovements =
                stockMovementService.getAllMovements(session).stream()
                        .sorted(Comparator
                                .comparing(
                                        StockMovement::getCreatedAt,
                                        Comparator.nullsLast(Comparator.naturalOrder()))
                                .reversed()
                                .thenComparing(
                                        StockMovement::getId,
                                        Comparator.reverseOrder()))
                        .limit(5)
                        .toList();

        return new DashboardSnapshot(
                true,
                totalProducts,
                totalCategories,
                visibleSales.size(),
                visibleSalesAmount,
                lowStockCount,
                outOfStockCount,
                recentSales,
                recentMovements);
    }

    private void requireValidSession(AuthenticatedSession session) {
        if (session == null) {
            throw new SecurityException("An authenticated session is required.");
        }
        if (session.getUserId() <= 0
                || session.getUsername() == null
                || session.getUsername().isBlank()
                || (!session.isAdmin()
                        && !"USER".equals(session.getRole()))) {
            throw new SecurityException("The authenticated session is invalid.");
        }
    }
}
