package com.inventory.model;

import java.math.BigDecimal;
import java.util.List;

public record DashboardSnapshot(
        boolean admin,
        long totalProducts,
        long totalCategories,
        long visibleSalesCount,
        BigDecimal visibleSalesAmount,
        long lowStockCount,
        long outOfStockCount,
        List<Sale> recentSales,
        List<StockMovement> recentStockMovements) {
}
