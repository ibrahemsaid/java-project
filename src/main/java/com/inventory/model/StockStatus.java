package com.inventory.model;

public enum StockStatus {
    IN_STOCK("IN STOCK"),
    LOW_STOCK("LOW STOCK"),
    OUT_OF_STOCK("OUT OF STOCK");

    private final String label;

    StockStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    public static StockStatus forProduct(Product product) {
        if (product.getQuantity() == 0) {
            return OUT_OF_STOCK;
        }
        if (product.getQuantity() <= product.getMinimumStock()) {
            return LOW_STOCK;
        }
        return IN_STOCK;
    }
}
