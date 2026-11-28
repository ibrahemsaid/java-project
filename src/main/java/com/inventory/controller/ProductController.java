package com.inventory.controller;

import com.inventory.dao.PageResult;
import com.inventory.dao.ProductSearchCriteria;
import com.inventory.model.Category;
import com.inventory.model.Product;
import com.inventory.model.StockStatus;
import com.inventory.service.CategoryService;
import com.inventory.service.ProductService;
import com.inventory.util.PaginationComponent;
import com.inventory.util.ProductFilterComponent;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

public class ProductController implements DisposableController {
    private static final Logger LOGGER = Logger.getLogger(ProductController.class.getName());
    private static final String ADMIN_ROLE = "ADMIN";

    private final ProductService productService;
    private final CategoryService categoryService;
    private final String authenticatedRole;
    private final long authenticatedUserId;
    private final AuthenticatedSession authenticatedSession;
    private final LatestTaskRunner<Boolean> deleteTasks;
    private final LatestTaskRunner<List<Category>> categoryTasks;
    private final LatestTaskRunner<PageResult> pageTasks;
    private final LatestTaskRunner<Product> saveTasks;

    @FXML private TableView<Product> productTable;
    @FXML private TableColumn<Product, Number> idColumn;
    @FXML private TableColumn<Product, String> nameColumn;
    @FXML private TableColumn<Product, String> codeColumn;
    @FXML private TableColumn<Product, String> categoryColumn;
    @FXML private TableColumn<Product, BigDecimal> purchasePriceColumn;
    @FXML private TableColumn<Product, BigDecimal> sellingPriceColumn;
    @FXML private TableColumn<Product, Number> quantityColumn;
    @FXML private TableColumn<Product, Number> minimumStockColumn;
    @FXML private TableColumn<Product, String> stockStatusColumn;
    @FXML private TableColumn<Product, Void> actionsColumn;
    @FXML private Button addButton;
    @FXML private Label statusLabel;

    @FXML private ProductFilterComponent filters;
    @FXML private PaginationComponent pagination;
    private boolean operationInProgress;
    private long refreshGeneration;
    private boolean pendingRefresh;
    private List<Category> availableCategories = List.of();
    private boolean categoriesLoaded;

    public ProductController(
            ProductService productService,
            CategoryService categoryService,
            AuthenticatedSession authenticatedSession) {
        this(productService, categoryService, authenticatedSession,
                BackgroundTaskExecutor.shared());
    }

    ProductController(
            ProductService productService,
            CategoryService categoryService,
            AuthenticatedSession authenticatedSession,
            Executor backgroundExecutor) {
        this.productService = Objects.requireNonNull(productService);
        this.categoryService = Objects.requireNonNull(categoryService);
        this.authenticatedSession = Objects.requireNonNull(authenticatedSession);
        this.authenticatedUserId = authenticatedSession.getUserId();
        this.authenticatedRole = authenticatedSession.getRole();
        Executor executor = Objects.requireNonNull(backgroundExecutor);
        deleteTasks = new LatestTaskRunner<>(executor);
        categoryTasks = new LatestTaskRunner<>(executor);
        pageTasks = new LatestTaskRunner<>(executor);
        saveTasks = new LatestTaskRunner<>(executor);
    }

    @FXML
    private void initialize() {
        configureTable();
        filters.setChangeListener(this::handleFilterChanged);
        pagination.setPageChangeListener(page -> refreshProducts());
        filters.setId("productFilterComponent");
        pagination.setId("productPagination");
        loadCategories();
    }

    private void configureTable() {
        idColumn.setCellValueFactory(cell ->
                new ReadOnlyObjectWrapper<>(cell.getValue().getId()));
        nameColumn.setCellValueFactory(cell ->
                new ReadOnlyStringWrapper(cell.getValue().getName()));
        codeColumn.setCellValueFactory(cell ->
                new ReadOnlyStringWrapper(cell.getValue().getCode()));
        categoryColumn.setCellValueFactory(cell ->
                new ReadOnlyStringWrapper(
                        cell.getValue().getCategoryName() == null
                                ? ""
                                : cell.getValue().getCategoryName()));
        purchasePriceColumn.setCellValueFactory(cell ->
                new ReadOnlyObjectWrapper<>(cell.getValue().getPurchasePrice()));
        purchasePriceColumn.setCellFactory(column -> new javafx.scene.control.TableCell<>() {
            @Override
            protected void updateItem(BigDecimal value, boolean empty) {
                super.updateItem(value, empty);
                setText(empty ? "" : formatPrice(value));
            }
        });
        sellingPriceColumn.setCellValueFactory(cell ->
                new ReadOnlyObjectWrapper<>(cell.getValue().getSellingPrice()));
        sellingPriceColumn.setCellFactory(column -> new javafx.scene.control.TableCell<>() {
            @Override
            protected void updateItem(BigDecimal value, boolean empty) {
                super.updateItem(value, empty);
                setText(empty ? "" : formatPrice(value));
            }
        });
        quantityColumn.setCellValueFactory(cell ->
                new ReadOnlyObjectWrapper<>(cell.getValue().getQuantity()));
        minimumStockColumn.setCellValueFactory(cell ->
                new ReadOnlyObjectWrapper<>(cell.getValue().getMinimumStock()));
        stockStatusColumn.setCellValueFactory(cell ->
                new ReadOnlyStringWrapper(
                        StockStatus.forProduct(cell.getValue()).getLabel()));
        stockStatusColumn.setCellFactory(column -> new javafx.scene.control.TableCell<>() {
            @Override
            protected void updateItem(String value, boolean empty) {
                super.updateItem(value, empty);
                getStyleClass().removeAll("stock-out", "stock-low", "stock-in");
                if (empty || value == null) {
                    setText("");
                    return;
                }
                setText(value);
                if ("OUT OF STOCK".equals(value)) {
                    getStyleClass().add("stock-out");
                } else if ("LOW STOCK".equals(value)) {
                    getStyleClass().add("stock-low");
                } else {
                    getStyleClass().add("stock-in");
                }
            }
        });
        if (!isAdmin()) {
            productTable.getColumns().remove(purchasePriceColumn);
        }
        actionsColumn.setCellFactory(column -> new javafx.scene.control.TableCell<>() {
            private final HBox actions = new HBox(6);
            private final Button edit = new Button("Edit");
            private final Button delete = new Button("Delete");
            {
                edit.getStyleClass().add("product-action-edit");
                delete.getStyleClass().add("product-action-delete");
                edit.setOnAction(event -> {
                    event.consume();
                    Product product = getTableView().getItems().get(getIndex());
                    handleEditProduct(product);
                });
                delete.setOnAction(event -> {
                    event.consume();
                    Product product = getTableView().getItems().get(getIndex());
                    handleDeleteProduct(product);
                });
                if (!isAdmin()) {
                    edit.setVisible(false);
                    edit.setManaged(false);
                    delete.setVisible(false);
                    delete.setManaged(false);
                }
                actions.getChildren().setAll(edit, delete);
            }
            @Override
            protected void updateItem(Void item, boolean empty) {
                super.updateItem(item, empty);
                setGraphic(empty ? null : actions);
                if (!empty) {
                    edit.setDisable(operationInProgress);
                    delete.setDisable(operationInProgress);
                }
            }
        });
        productTable.setRowFactory(table -> {
            javafx.scene.control.TableRow<Product> row =
                    new javafx.scene.control.TableRow<>();
            row.setOnMouseClicked(event -> {
                if (event.getClickCount() == 1
                        && !row.isEmpty()
                        && event.getTarget() instanceof javafx.scene.Node target
                        && !(target instanceof Button)) {
                    showDetails(row.getItem());
                }
            });
            return row;
        });
    }

    @FXML
    private void handleAddProduct() {
        if (operationInProgress || !isAdmin()) {
            return;
        }
        showProductDialog(null);
    }

    private void handleEditProduct(Product product) {
        if (operationInProgress || !isAdmin()) {
            return;
        }
        showProductDialog(product);
    }

    private void handleDeleteProduct(Product product) {
        if (operationInProgress || !isAdmin()) {
            return;
        }
        Alert confirmation = new Alert(Alert.AlertType.CONFIRMATION);
        confirmation.setTitle("Delete product");
        confirmation.setHeaderText("Delete '" + product.getName() + "'?");
        confirmation.setContentText(
                "Deletion may be rejected if this product has sales or stock movement history.");
        confirmation.getButtonTypes().setAll(ButtonType.OK, ButtonType.CANCEL);
        Optional<ButtonType> answer = confirmation.showAndWait();
        if (answer.isEmpty() || answer.get() != ButtonType.OK) {
            return;
        }
        runTask(deleteTasks, () ->
                productService.deleteProduct(authenticatedSession, product.getId()), deleted -> {
            showMessage(Alert.AlertType.INFORMATION, "Product deleted",
                    "Product '" + product.getName() + "' was deleted.");
            refreshProducts();
        });
    }

    private void handleFilterChanged() {
        refreshGeneration++;
        pendingRefresh = true;
        pagination.reset();
    }

    @FXML
    private void handleRefreshProducts() {
        refreshProducts();
    }

    private void loadCategories() {
        runTask(categoryTasks, categoryService::getAllCategories, categories -> {
            availableCategories = List.copyOf(categories);
            categoriesLoaded = true;
            filters.setCategories(availableCategories);
            filters.setChangeListener(this::handleFilterChanged);
            refreshProducts();
        });
    }

    private void refreshProducts() {
        if (operationInProgress) {
            pendingRefresh = true;
            return;
        }
        pendingRefresh = false;
        refreshGeneration++;
        long generation = refreshGeneration;
        statusLabel.setText("Loading products...");
        ProductSearchCriteria criteria = new ProductSearchCriteria(
                filters.getSearchText(),
                filters.getCategoryId(),
                filters.getStockStatus());
        int requestedPageNumber = pagination.getCurrentPage();
        int pageSize = pagination.getPageSize();
        runTask(pageTasks, () -> productService.getProductsPage(
                criteria, requestedPageNumber, pageSize), page -> {
            if (generation != refreshGeneration) {
                return;
            }
            productTable.getItems().setAll(page.products());
            pagination.setTotalItems(page.totalItems());
            statusLabel.setText(page.totalItems() == 1
                    ? "1 product"
                    : page.totalItems() + " products");
        });
    }

    private void showProductDialog(Product existing) {
        if (!categoriesLoaded) {
            statusLabel.setText("Loading categories. Please try again shortly.");
            loadCategories();
            return;
        }
        boolean editMode = existing != null;
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(editMode ? "Edit product" : "Add product");
        dialog.setHeaderText(editMode ? "Update product" : "Create product");
        dialog.getDialogPane().getButtonTypes().setAll(
                ButtonType.OK, ButtonType.CANCEL);

        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(10);
        grid.setPadding(new Insets(20, 150, 10, 10));
        TextField name = new TextField(editMode ? existing.getName() : "");
        TextField code = new TextField(editMode ? existing.getCode() : "");
        ComboBox<Category> category = new ComboBox<>();
        category.setPrefWidth(220);
        category.setButtonCell(categoryCell());
        category.setCellFactory(list -> categoryCell());
        category.getItems().setAll(availableCategories);
        if (editMode) {
            category.getSelectionModel().select(
                    category.getItems().stream()
                            .filter(item -> item.getId() == existing.getCategoryId())
                            .findFirst().orElse(null));
        }
        TextField purchasePrice = new TextField(
                editMode ? existing.getPurchasePrice().toPlainString() : "");
        TextField sellingPrice = new TextField(
                editMode ? existing.getSellingPrice().toPlainString() : "");
        TextField quantity = new TextField(
                editMode ? String.valueOf(existing.getQuantity()) : "0");
        if (editMode) {
            quantity.setDisable(true);
        }
        TextField minimumStock = new TextField(
                editMode ? String.valueOf(existing.getMinimumStock()) : "0");

        grid.addRow(0, new Label("Name:"), name);
        grid.addRow(1, new Label("Code:"), code);
        grid.addRow(2, new Label("Category:"), category);
        grid.addRow(3, new Label("Purchase price:"), purchasePrice);
        grid.addRow(4, new Label("Selling price:"), sellingPrice);
        grid.addRow(5, new Label(editMode ? "Current quantity:" : "Initial quantity:"), quantity);
        grid.addRow(6, new Label("Minimum stock:"), minimumStock);
        dialog.getDialogPane().setContent(grid);

        Optional<ButtonType> answer = dialog.showAndWait();
        if (answer.isEmpty() || answer.get() != ButtonType.OK) {
            return;
        }
        try {
            Category selectedCategory = category.getValue();
            Product product = editMode
                    ? new Product(existing.getId(), name.getText(), code.getText(),
                            selectedCategory == null ? 0 : selectedCategory.getId(),
                            parseDecimal(purchasePrice.getText()),
                            parseDecimal(sellingPrice.getText()),
                            editMode ? existing.getQuantity() : parseInt(quantity.getText()),
                            parseInt(minimumStock.getText()))
                    : new Product(name.getText(), code.getText(),
                            selectedCategory == null ? 0 : selectedCategory.getId(),
                            parseDecimal(purchasePrice.getText()),
                            parseDecimal(sellingPrice.getText()),
                            parseInt(quantity.getText()),
                            parseInt(minimumStock.getText()));
            runTask(saveTasks, () -> {
                if (editMode) {
                    productService.updateProduct(authenticatedSession, product);
                    return product;
                }
                return productService.createProduct(authenticatedSession, product);
            }, saved -> {
                showMessage(Alert.AlertType.INFORMATION,
                        editMode ? "Product updated" : "Product created",
                        editMode
                                ? "Product '" + saved.getName() + "' was updated."
                                : "Product '" + saved.getName() + "' was created.");
                refreshProducts();
            });
        } catch (RuntimeException exception) {
            showFailure(exception);
        }
    }

    private void showDetails(Product product) {
        Alert details = new Alert(Alert.AlertType.INFORMATION);
        details.setTitle("Product details");
        details.setHeaderText(product.getName());
        details.setContentText(formatProductDetails(product));
        details.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);
        details.showAndWait();
    }

    String formatProductDetails(Product product) {
        StringBuilder details = new StringBuilder()
                .append("ID: ").append(product.getId())
                .append("\nName: ").append(product.getName())
                .append("\nCode: ").append(product.getCode())
                .append("\nCategory: ")
                .append(product.getCategoryName() == null ? "" : product.getCategoryName());
        if (isAdmin()) {
            details.append("\nPurchase price: ")
                    .append(product.getPurchasePrice().toPlainString());
        }
        return details.append("\nSelling price: ")
                .append(product.getSellingPrice().toPlainString())
                .append("\nCurrent quantity: ").append(product.getQuantity())
                .append("\nMinimum stock: ").append(product.getMinimumStock())
                .append("\nStock status: ")
                .append(StockStatus.forProduct(product).getLabel())
                .toString();
    }

    private BigDecimal parseDecimal(String value) {
        try {
            return new BigDecimal(value.trim());
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Enter valid non-negative prices.");
        }
    }

    private int parseInt(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Enter valid non-negative quantities.");
        }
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

    private <T> void runTask(
            LatestTaskRunner<T> runner,
            Callable<T> work,
            Consumer<T> onSuccess) {
        if (operationInProgress) {
            return;
        }
        setOperationInProgress(true);
        runner.submitSafely(work, value -> {
            setOperationInProgress(false);
            try {
                onSuccess.accept(value);
            } catch (RuntimeException exception) {
                LOGGER.log(Level.SEVERE, "Product UI update failed.", exception);
                showFailure(exception);
            }
            if (pendingRefresh) {
                refreshProducts();
            }
        }, failure -> {
            setOperationInProgress(false);
            if (failure instanceof CancellationException) {
                statusLabel.setText("Product operation cancelled.");
            } else {
                showFailure(failure);
            }
            if (runner == pageTasks) {
                productTable.getItems().clear();
                pagination.setTotalItems(0);
            }
            if (pendingRefresh) {
                refreshProducts();
            }
        });
    }

    private void setOperationInProgress(boolean inProgress) {
        operationInProgress = inProgress;
        addButton.setDisable(inProgress || !isAdmin());
        pagination.setOperationInProgress(inProgress);
    }

    private boolean isAdmin() {
        return ADMIN_ROLE.equals(authenticatedRole);
    }

    static String formatPrice(BigDecimal value) {
        return value == null
                ? ""
                : value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    private void showFailure(Throwable failure) {
        String message;
        if (failure instanceof IllegalArgumentException
                || failure instanceof IllegalStateException
                || failure instanceof SecurityException) {
            message = failure.getMessage();
        } else {
            LOGGER.log(Level.SEVERE, "Product operation failed.", failure);
            message = failure instanceof SQLException
                    ? "The database could not complete this operation. Please try again."
                    : "An unexpected error occurred. Please try again.";
        }
        statusLabel.setText(message);
        showMessage(Alert.AlertType.ERROR, "Product operation failed", message);
    }

    private void showMessage(
            Alert.AlertType type, String title, String message) {
        Alert alert = new Alert(type);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(message);
        alert.showAndWait();
    }

    @Override
    public void dispose() {
        refreshGeneration++;
        pendingRefresh = false;
        deleteTasks.invalidate();
        categoryTasks.invalidate();
        pageTasks.invalidate();
        saveTasks.invalidate();
        setOperationInProgress(false);
        productTable.getItems().clear();
    }
}
