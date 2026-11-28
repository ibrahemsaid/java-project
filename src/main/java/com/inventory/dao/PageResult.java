package com.inventory.dao;

import com.inventory.model.Product;
import java.util.List;

public record PageResult(List<Product> products, long totalItems) {
}
