package com.inventory.util;

import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;

import java.util.function.IntConsumer;

public class PaginationComponent extends HBox {
    private final Button firstButton = new Button("First");
    private final Button previousButton = new Button("Previous");
    private final Label pageLabel = new Label();
    private final Button nextButton = new Button("Next");
    private final Button lastButton = new Button("Last");
    private int currentPage = 1;
    private int pageSize = 20;
    private long totalItems;
    private IntConsumer pageChangeListener = page -> {};

    public PaginationComponent() {
        this(20);
    }

    public PaginationComponent(int pageSize) {
        if (pageSize <= 0) {
            throw new IllegalArgumentException("Page size must be positive.");
        }
        this.pageSize = pageSize;
        setSpacing(8);
        setAlignment(Pos.CENTER_RIGHT);
        getStyleClass().add("pagination");
        firstButton.setOnAction(event -> firstPage());
        previousButton.setOnAction(event -> previousPage());
        nextButton.setOnAction(event -> nextPage());
        lastButton.setOnAction(event -> lastPage());
        getChildren().setAll(firstButton, previousButton, pageLabel, nextButton, lastButton);
        refresh();
    }

    public int getCurrentPage() {
        return currentPage;
    }

    public int getPageSize() {
        return pageSize;
    }

    public void setPageSize(int pageSize) {
        if (pageSize <= 0) {
            throw new IllegalArgumentException("Page size must be positive.");
        }
        this.pageSize = pageSize;
        reset();
    }

    public long getTotalItems() {
        return totalItems;
    }

    public void setTotalItems(long totalItems) {
        this.totalItems = Math.max(0, totalItems);
        int totalPages = getTotalPages();
        int validPage = this.totalItems == 0
                ? 1
                : Math.max(1, Math.min(currentPage, totalPages));
        boolean pageChanged = validPage != currentPage;
        currentPage = validPage;
        refresh();
        if (pageChanged) {
            pageChangeListener.accept(currentPage);
        }
    }

    public void reset() {
        currentPage = 1;
        refresh();
        pageChangeListener.accept(currentPage);
    }

    public int getTotalPages() {
        if (totalItems == 0) {
            return 1;
        }
        long pages = 1L + ((totalItems - 1L) / (long) pageSize);
        return pages >= Integer.MAX_VALUE
                ? Integer.MAX_VALUE
                : (int) pages;
    }

    public void setPageChangeListener(IntConsumer listener) {
        pageChangeListener = listener == null ? page -> {} : listener;
    }

    public void setOperationInProgress(boolean inProgress) {
        boolean disabled = inProgress
                || currentPage <= 1
                || totalItems == 0;
        firstButton.setDisable(disabled);
        previousButton.setDisable(disabled);
        int totalPages = getTotalPages();
        nextButton.setDisable(inProgress || totalItems == 0 || currentPage >= totalPages);
        lastButton.setDisable(inProgress || totalItems == 0 || currentPage >= totalPages);
    }

    private void firstPage() {
        changePage(1);
    }

    private void previousPage() {
        changePage(currentPage - 1);
    }

    private void nextPage() {
        changePage(currentPage + 1);
    }

    private void lastPage() {
        changePage(getTotalPages());
    }

    private void changePage(int page) {
        int target = Math.max(1, Math.min(page, getTotalPages()));
        if (target != currentPage) {
            currentPage = target;
            refresh();
            pageChangeListener.accept(currentPage);
        }
    }

    private void refresh() {
        int totalPages = getTotalPages();
        pageLabel.setText(totalItems == 0
                ? "Page 0 of 0"
                : "Page " + currentPage + " of " + totalPages);
        setOperationInProgress(false);
    }
}
