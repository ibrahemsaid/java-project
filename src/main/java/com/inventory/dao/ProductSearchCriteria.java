package com.inventory.dao;

import com.inventory.model.StockStatus;

public record ProductSearchCriteria(
        String searchText,
        Long categoryId,
        StockStatus stockStatus) {
    public ProductSearchCriteria {
        searchText = searchText == null ? "" : searchText.trim();
    }
}
