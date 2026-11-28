package com.inventory.model;

import java.math.BigDecimal;

public record SalesSummary(
        BigDecimal totalSales,
        long invoiceCount,
        BigDecimal averageInvoiceValue) {
}
