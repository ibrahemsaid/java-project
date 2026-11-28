package com.inventory.dao;

import com.inventory.model.Category;

import java.util.List;

public record CategoryPageResult(List<Category> categories, long totalItems) {
}
