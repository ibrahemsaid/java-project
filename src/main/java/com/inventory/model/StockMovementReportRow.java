package com.inventory.model;

import java.time.LocalDateTime;

public record StockMovementReportRow(
        long movementId,
        long productId,
        String productName,
        StockMovementType movementType,
        int quantityChange,
        int quantityBefore,
        int quantityAfter,
        long responsibleUserId,
        String responsibleUsername,
        String reason,
        Long relatedSaleId,
        LocalDateTime createdAt) {
}
