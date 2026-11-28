package com.inventory.controller;

import com.inventory.dao.CategoryPageResult;
import com.inventory.dao.CategoryDao;
import com.inventory.model.Category;
import com.inventory.service.CategoryService;
import com.inventory.util.PaginationComponent;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.animation.PauseTransition;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.util.Duration;

import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

public class CategoryController {
    private static final Logger LOGGER =
            Logger.getLogger(CategoryController.class.getName());
    private static final Duration SEARCH_DEBOUNCE = Duration.millis(250);

    private final CategoryService categoryService;
    private final AuthenticatedSession authenticatedSession;

    @FXML
    private TableView<Category> categoryTable;

    @FXML
    private TableColumn<Category, Number> idColumn;

    @FXML
    private TableColumn<Category, String> nameColumn;

    @FXML
    private Button addButton;

    @FXML
    private Button editButton;

    @FXML
    private Button deleteButton;

    @FXML
    private Button refreshButton;

    @FXML
    private TextField categorySearchField;

    @FXML
    private Label emptyStateLabel;

    @FXML
    private PaginationComponent pagination;

    @FXML
    private Label statusLabel;

    private boolean operationInProgress;
    private boolean suppressPageChange;
    private boolean refreshRequested;
    private boolean applyingPageResult;
    private boolean sortingInitialized;
    private long searchGeneration;
    private Task<CategoryPageResult> activeSearchTask;
    private PauseTransition searchDebounce;
    private CategoryDao.SortField sortField;
    private CategoryDao.SortDirection sortDirection;

    public CategoryController(
            CategoryService categoryService, AuthenticatedSession authenticatedSession) {
        this.categoryService = Objects.requireNonNull(categoryService);
        if (authenticatedSession == null) {
            throw new SecurityException("An authenticated session is required.");
        }
        if (!isSupportedRole(authenticatedSession)) {
            throw new SecurityException("The authenticated role cannot access Categories.");
        }
        this.authenticatedSession = authenticatedSession;
    }

    @FXML
    private void initialize() {
        idColumn.setCellValueFactory(
                cell -> new ReadOnlyObjectWrapper<Number>(cell.getValue().getId()));
        nameColumn.setCellValueFactory(
                cell -> new ReadOnlyStringWrapper(cell.getValue().getName()));
        categoryTable.getSelectionModel().selectedItemProperty().addListener(
                (observable, previousCategory, selectedCategory) -> updateActionButtons());
        boolean admin = isAdmin();
        addButton.setVisible(admin);
        addButton.setManaged(admin);
        editButton.setVisible(admin);
        editButton.setManaged(admin);
        deleteButton.setVisible(admin);
        deleteButton.setManaged(admin);
        searchDebounce = new PauseTransition(SEARCH_DEBOUNCE);
        searchDebounce.setOnFinished(event -> {
            refreshRequested = true;
            startSearchIfReady();
        });
        categorySearchField.textProperty().addListener(
                (observable, oldValue, newValue) -> handleSearchChanged());
        pagination.setPageChangeListener(page -> handlePageChanged());
        pagination.setId("categoryPagination");
        updateActionButtons();
        categoryTable.setSortPolicy(this::handleSortChanged);
        sortingInitialized = true;
        refreshCategories();
    }

    @FXML
    private void handleAddCategory() {
        if (operationInProgress || !isAdmin()) {
            return;
        }

        TextInputDialog dialog = new TextInputDialog();
        dialog.setTitle("Add category");
        dialog.setHeaderText("Create a category");
        dialog.setContentText("Category name:");
        dialog.showAndWait().ifPresent(name -> {
            Category category = new Category(name);
            Task<Category> task = new Task<>() {
                @Override
                protected Category call() throws SQLException {
                    return categoryService.createCategory(authenticatedSession, category);
                }
            };
            runTask(task, createdCategory -> {
                showMessage(
                        Alert.AlertType.INFORMATION,
                        "Category created",
                        "Category '" + createdCategory.getName() + "' was created.");
                refreshCategories();
            });
        });
    }

    @FXML
    private void handleEditCategory() {
        if (operationInProgress || !isAdmin()) {
            return;
        }

        Category selectedCategory = categoryTable.getSelectionModel().getSelectedItem();
        if (selectedCategory == null) {
            return;
        }

        TextInputDialog dialog = new TextInputDialog(selectedCategory.getName());
        dialog.setTitle("Edit category");
        dialog.setHeaderText("Update category");
        dialog.setContentText("Category name:");
        dialog.showAndWait().ifPresent(name -> {
            Category updatedCategory = new Category(selectedCategory.getId(), name);
            Task<CategoryService.UpdateResult> task = new Task<>() {
                @Override
                protected CategoryService.UpdateResult call() throws SQLException {
                    return categoryService.updateCategory(
                            authenticatedSession, updatedCategory);
                }
            };
            runTask(task, result -> {
                switch (result) {
                    case UPDATED -> {
                        refreshCategories();
                        showMessage(
                                Alert.AlertType.INFORMATION,
                                "Category updated",
                                "Category was updated successfully.");
                    }
                    case UNCHANGED -> showMessage(
                            Alert.AlertType.INFORMATION,
                            "No changes",
                            "No changes were made.");
                }
            });
        });
    }

    @FXML
    private void handleDeleteCategory() {
        if (operationInProgress || !isAdmin()) {
            return;
        }

        Category selectedCategory = categoryTable.getSelectionModel().getSelectedItem();
        if (selectedCategory == null) {
            return;
        }

        Alert confirmation = new Alert(Alert.AlertType.CONFIRMATION);
        confirmation.setTitle("Delete category");
        confirmation.setHeaderText("Delete '" + selectedCategory.getName() + "'?");
        confirmation.setContentText(
                "A category assigned to products cannot be deleted.");
        confirmation.getButtonTypes().setAll(ButtonType.OK, ButtonType.CANCEL);
        Optional<ButtonType> answer = confirmation.showAndWait();
        if (answer.isEmpty() || answer.get() != ButtonType.OK) {
            return;
        }

        Task<Boolean> task = new Task<>() {
            @Override
            protected Boolean call() throws SQLException {
                return categoryService.deleteCategory(
                        authenticatedSession, selectedCategory.getId());
            }
        };
        runTask(task, deleted -> {
            if (!deleted) {
                throw new IllegalStateException(
                        "Category with ID " + selectedCategory.getId() + " does not exist.");
            }
            showMessage(
                    Alert.AlertType.INFORMATION,
                    "Category deleted",
                    "Category '" + selectedCategory.getName() + "' was deleted.");
            refreshCategories();
        });
    }

    @FXML
    private void handleRefreshCategories() {
        refreshCategories();
    }

    private void refreshCategories() {
        searchGeneration++;
        searchDebounce.stop();
        refreshRequested = true;
        startSearchIfReady();
    }

    private void handleSearchChanged() {
        searchGeneration++;
        refreshRequested = false;
        suppressPageChange = true;
        pagination.reset();
        suppressPageChange = false;
        pagination.setOperationInProgress(operationInProgress);
        searchDebounce.playFromStart();
    }

    private void handlePageChanged() {
        if (suppressPageChange) {
            return;
        }
        searchGeneration++;
        searchDebounce.stop();
        refreshRequested = true;
        startSearchIfReady();
    }

    private boolean handleSortChanged(TableView<Category> table) {
        if (!sortingInitialized || applyingPageResult) {
            return true;
        }
        if (table.getSortOrder().size() > 1) {
            return false;
        }
        if (table.getSortOrder().isEmpty()) {
            sortField = null;
            sortDirection = null;
        } else {
            TableColumn<Category, ?> column = table.getSortOrder().get(0);
            if (column == idColumn) {
                sortField = CategoryDao.SortField.ID;
            } else if (column == nameColumn) {
                sortField = CategoryDao.SortField.NAME;
            } else {
                return false;
            }
            sortDirection = column.getSortType() == TableColumn.SortType.DESCENDING
                    ? CategoryDao.SortDirection.DESC
                    : CategoryDao.SortDirection.ASC;
        }
        searchGeneration++;
        searchDebounce.stop();
        suppressPageChange = true;
        pagination.reset();
        suppressPageChange = false;
        pagination.setOperationInProgress(operationInProgress);
        refreshRequested = true;
        startSearchIfReady();
        return true;
    }

    private void startSearchIfReady() {
        if (!refreshRequested || operationInProgress || activeSearchTask != null) {
            return;
        }
        refreshRequested = false;
        long generation = searchGeneration;
        String query = categorySearchField.getText();
        int page = pagination.getCurrentPage();
        int pageSize = pagination.getPageSize();
        CategoryDao.SortField requestedSortField = sortField;
        CategoryDao.SortDirection requestedSortDirection = sortDirection;
        statusLabel.setText("Loading categories...");
        Task<CategoryPageResult> task = new Task<>() {
            @Override
            protected CategoryPageResult call() throws SQLException {
                return categoryService.getCategoriesPage(
                        query, page, pageSize, requestedSortField, requestedSortDirection);
            }
        };
        activeSearchTask = task;
        setOperationInProgress(true);
        task.setOnSucceeded(event -> {
            activeSearchTask = null;
            setOperationInProgress(false);
            if (generation == searchGeneration) {
                CategoryPageResult result = task.getValue();
                pagination.setTotalItems(result.totalItems());
                if (generation == searchGeneration) {
                    applyingPageResult = true;
                    try {
                        categoryTable.getItems().setAll(result.categories());
                    } finally {
                        applyingPageResult = false;
                    }
                    boolean hasQuery = query != null && !query.isBlank();
                    emptyStateLabel.setText(hasQuery
                            ? "No categories match your search."
                            : "No categories found.");
                    statusLabel.setText(result.totalItems() == 1
                            ? "1 category"
                            : result.totalItems() + " categories");
                }
            }
            startSearchIfReady();
        });
        task.setOnFailed(event -> {
            activeSearchTask = null;
            setOperationInProgress(false);
            if (generation == searchGeneration) {
                Throwable failure = task.getException();
                showFailure(failure == null
                        ? new IllegalStateException("The category search failed.")
                        : failure);
            }
            startSearchIfReady();
        });
        task.setOnCancelled(event -> {
            activeSearchTask = null;
            setOperationInProgress(false);
            if (generation == searchGeneration) {
                statusLabel.setText("Category search cancelled.");
            }
            startSearchIfReady();
        });
        try {
            Thread worker = new Thread(task, "category-search");
            worker.setDaemon(true);
            worker.start();
        } catch (RuntimeException exception) {
            activeSearchTask = null;
            setOperationInProgress(false);
            LOGGER.log(Level.SEVERE, "Unable to start a category search.", exception);
            String message = "Unable to search categories. Please try again.";
            statusLabel.setText(message);
            showMessage(Alert.AlertType.ERROR, "Category search unavailable", message);
        }
    }

    private <T> void runTask(Task<T> task, Consumer<T> onSuccess) {
        if (operationInProgress) {
            return;
        }

        setOperationInProgress(true);
        task.setOnSucceeded(event -> {
            setOperationInProgress(false);
            try {
                onSuccess.accept(task.getValue());
            } catch (RuntimeException exception) {
                LOGGER.log(
                        Level.SEVERE,
                        "Category operation completed, but the UI could not be updated.",
                        exception);
                String message =
                        "The operation completed, but the screen could not be updated.";
                statusLabel.setText(message);
                showMessage(Alert.AlertType.ERROR, "Display update failed", message);
            }
            startSearchIfReady();
        });
        task.setOnFailed(event -> {
            setOperationInProgress(false);
            Throwable failure = task.getException();
            if (failure == null) {
                failure = new IllegalStateException("The category operation failed.");
            }
            showFailure(failure);
            startSearchIfReady();
        });
        task.setOnCancelled(event -> {
            setOperationInProgress(false);
            statusLabel.setText("Category operation cancelled.");
            startSearchIfReady();
        });

        try {
            Thread worker = new Thread(task, "category-management");
            worker.setDaemon(true);
            worker.start();
        } catch (RuntimeException exception) {
            setOperationInProgress(false);
            LOGGER.log(Level.SEVERE, "Unable to start a category operation.", exception);
            String message = "Unable to start the category operation. Please try again.";
            statusLabel.setText(message);
            showMessage(Alert.AlertType.ERROR, "Category operation unavailable", message);
            startSearchIfReady();
        }
    }

    private void setOperationInProgress(boolean inProgress) {
        operationInProgress = inProgress;
        updateActionButtons();
    }

    private void updateActionButtons() {
        boolean hasSelection = categoryTable.getSelectionModel().getSelectedItem() != null;
        addButton.setDisable(operationInProgress || !isAdmin());
        editButton.setDisable(operationInProgress || !hasSelection || !isAdmin());
        deleteButton.setDisable(operationInProgress || !hasSelection || !isAdmin());
        refreshButton.setDisable(operationInProgress);
        pagination.setOperationInProgress(operationInProgress);
    }

    private boolean isAdmin() {
        return authenticatedSession.isAdmin();
    }

    private boolean isSupportedRole(AuthenticatedSession session) {
        return session != null
                && ("ADMIN".equals(session.getRole()) || "USER".equals(session.getRole()));
    }

    private void showFailure(Throwable failure) {
        String message;
        if (failure instanceof IllegalArgumentException
                || failure instanceof IllegalStateException
                || failure instanceof SecurityException) {
            message = failure.getMessage();
        } else {
            LOGGER.log(Level.SEVERE, "Category management operation failed.", failure);
            message = failure instanceof SQLException
                    ? "The database could not complete this operation. Please try again."
                    : "An unexpected error occurred. Please try again.";
        }

        statusLabel.setText(message);
        showMessage(Alert.AlertType.ERROR, "Category operation failed", message);
    }

    private void showMessage(Alert.AlertType type, String title, String message) {
        Alert alert = new Alert(type);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(message);
        alert.showAndWait();
    }
}
