package com.inventory.model;

public record InventoryReportRow(
        long productId,
        String productName,
        String productCode,
        String categoryName,
        int quantity,
        int minimumStock,
        StockStatus stockStatus) {
}
