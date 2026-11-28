package com.inventory.util;

import com.inventory.model.Category;
import com.inventory.model.StockStatus;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;

import java.util.List;

public class ProductFilterComponent extends HBox {
    private final TextField searchField = new TextField();
    private final ComboBox<Category> categoryFilter = new ComboBox<>();
    private final ComboBox<StockStatus> stockFilter = new ComboBox<>();
    private Runnable changeListener = () -> {};

    public ProductFilterComponent() {
        setSpacing(10);
        getStyleClass().add("product-filters");
        searchField.setPromptText("Search name or code");
        searchField.setPrefWidth(220);
        Category allCategories = new Category(0, "All categories");
        categoryFilter.getItems().setAll(allCategories);
        categoryFilter.getSelectionModel().selectFirst();
        categoryFilter.setPrefWidth(180);
        stockFilter.getItems().setAll(
                null,
                StockStatus.IN_STOCK,
                StockStatus.LOW_STOCK,
                StockStatus.OUT_OF_STOCK);
        stockFilter.setButtonCell(new javafx.scene.control.ListCell<>() {
            @Override
            protected void updateItem(StockStatus item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? "All stock status" : item.getLabel());
            }
        });
        stockFilter.setPrefWidth(170);
        stockFilter.getSelectionModel().selectFirst();

        categoryFilter.setButtonCell(categoryCell());
        categoryFilter.setCellFactory(list -> categoryCell());

        searchField.textProperty().addListener((observable, oldValue, newValue) ->
                changeListener.run());
        categoryFilter.valueProperty().addListener((observable, oldValue, newValue) ->
                changeListener.run());
        stockFilter.valueProperty().addListener((observable, oldValue, newValue) ->
                changeListener.run());

        getChildren().setAll(
                new Label("Search"),
                searchField,
                categoryFilter,
                stockFilter);
    }

    public void setCategories(List<Category> categories) {
        Category all = new Category(0, "All categories");
        categoryFilter.getItems().setAll(all);
        categoryFilter.getItems().addAll(categories);
        categoryFilter.getSelectionModel().selectFirst();
    }

    public void setChangeListener(Runnable listener) {
        changeListener = listener == null ? () -> {} : listener;
    }

    public String getSearchText() {
        return searchField.getText();
    }

    public Long getCategoryId() {
        Category selected = categoryFilter.getValue();
        return selected == null || selected.getId() == 0 ? null : selected.getId();
    }

    public StockStatus getStockStatus() {
        return stockFilter.getValue();
    }

    private javafx.scene.control.ListCell<Category> categoryCell() {
        return new javafx.scene.control.ListCell<>() {
            @Override
            protected void updateItem(Category item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? "" : item.getName());
            }
        };
    }
}
