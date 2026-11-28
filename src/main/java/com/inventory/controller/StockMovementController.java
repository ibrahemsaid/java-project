package com.inventory.controller;

import com.inventory.model.Product;
import com.inventory.model.StockMovement;
import com.inventory.model.StockMovementReportRow;
import com.inventory.model.StockMovementType;
import com.inventory.service.ProductService;
import com.inventory.service.StockMovementService;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;

public class StockMovementController implements DisposableController {
    private static final Logger LOGGER =
            Logger.getLogger(StockMovementController.class.getName());
    private static final DateTimeFormatter CREATED_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final String ALL_PRODUCTS = "ALL PRODUCTS";
    private static final String ALL_TYPES = "ALL";

    private final StockMovementService stockMovementService;
    private final ProductService productService;
    private final AuthenticatedSession authenticatedSession;
    private final LatestTaskRunner<List<StockMovementReportRow>> historyTasks;
    private final LatestTaskRunner<List<Product>> productTasks;
    private final LatestTaskRunner<StockMovement> adjustmentTasks;

    @FXML private DatePicker startDate;
    @FXML private DatePicker endDate;
    @FXML private ComboBox<Object> productFilter;
    @FXML private ComboBox<String> movementTypeFilter;
    @FXML private TextField searchField;
    @FXML private Button refreshButton;
    @FXML private Button refreshProductsButton;
    @FXML private Button adjustButton;
    @FXML private Label statusLabel;
    @FXML private Label productStatusLabel;
    @FXML private TableView<StockMovementReportRow> movementTable;
    @FXML private TableColumn<StockMovementReportRow, Number> idColumn;
    @FXML private TableColumn<StockMovementReportRow, String> productColumn;
    @FXML private TableColumn<StockMovementReportRow, String> typeColumn;
    @FXML private TableColumn<StockMovementReportRow, Number> changeColumn;
    @FXML private TableColumn<StockMovementReportRow, Number> beforeColumn;
    @FXML private TableColumn<StockMovementReportRow, Number> afterColumn;
    @FXML private TableColumn<StockMovementReportRow, String> actorColumn;
    @FXML private TableColumn<StockMovementReportRow, String> reasonColumn;
    @FXML private TableColumn<StockMovementReportRow, String> saleColumn;
    @FXML private TableColumn<StockMovementReportRow, String> createdColumn;

    private List<StockMovementReportRow> loadedRows = List.of();
    private List<Product> availableProducts = List.of();
    private ProductLoadState productLoadState = ProductLoadState.LOADING;
    private boolean operationInProgress;
    private boolean adjustmentInProgress;

    public StockMovementController(
            StockMovementService stockMovementService,
            ProductService productService,
            AuthenticatedSession authenticatedSession) {
        this(
                stockMovementService,
                productService,
                authenticatedSession,
                BackgroundTaskExecutor.shared());
    }

    StockMovementController(
            StockMovementService stockMovementService,
            ProductService productService,
            AuthenticatedSession authenticatedSession,
            Executor taskExecutor) {
        this.stockMovementService = Objects.requireNonNull(stockMovementService);
        this.productService = Objects.requireNonNull(productService);
        if (authenticatedSession == null
                || !authenticatedSession.isAdmin()
                || authenticatedSession.getUserId() <= 0
                || authenticatedSession.getUsername() == null
                || authenticatedSession.getUsername().isBlank()) {
            throw new SecurityException(
                    "Only a valid Admin session can access Stock Movements.");
        }
        this.authenticatedSession = authenticatedSession;
        Objects.requireNonNull(taskExecutor);
        this.historyTasks =
                new LatestTaskRunner<>(taskExecutor);
        this.productTasks =
                new LatestTaskRunner<>(taskExecutor);
        this.adjustmentTasks =
                new LatestTaskRunner<>(taskExecutor);
    }

    @FXML
    private void initialize() {
        configureTable();
        LocalDate today = LocalDate.now();
        startDate.setValue(today.minusDays(29));
        endDate.setValue(today);
        movementTypeFilter.getItems().setAll(
                ALL_TYPES,
                StockMovementType.RECEIPT.name(),
                StockMovementType.SALE.name(),
                StockMovementType.ADJUSTMENT.name());
        movementTypeFilter.getSelectionModel().select(ALL_TYPES);
        productFilter.setCellFactory(column -> productCell());
        productFilter.setButtonCell(productCell());
        productFilter.getItems().setAll(ALL_PRODUCTS);
        productFilter.getSelectionModel().select(ALL_PRODUCTS);
        productFilter.valueProperty().addListener(
                (observable, oldValue, newValue) -> applyLocalFilters());
        movementTypeFilter.valueProperty().addListener(
                (observable, oldValue, newValue) -> applyLocalFilters());
        searchField.textProperty().addListener(
                (observable, oldValue, newValue) -> applyLocalFilters());
        refreshProducts();
        refreshHistory();
    }

    private void configureTable() {
        idColumn.setCellValueFactory(cell ->
                new ReadOnlyObjectWrapper<>(cell.getValue().movementId()));
        productColumn.setCellValueFactory(cell -> {
            String name = cell.getValue().productName();
            return new ReadOnlyStringWrapper(
                    name == null || name.isBlank()
                            ? "Unavailable"
                            : name);
        });
        typeColumn.setCellValueFactory(cell ->
                new ReadOnlyStringWrapper(cell.getValue().movementType().name()));
        changeColumn.setCellValueFactory(cell ->
                new ReadOnlyObjectWrapper<>(cell.getValue().quantityChange()));
        beforeColumn.setCellValueFactory(cell ->
                new ReadOnlyObjectWrapper<>(cell.getValue().quantityBefore()));
        afterColumn.setCellValueFactory(cell ->
                new ReadOnlyObjectWrapper<>(cell.getValue().quantityAfter()));
        actorColumn.setCellValueFactory(cell -> {
            String username = cell.getValue().responsibleUsername();
            return new ReadOnlyStringWrapper(
                    username == null || username.isBlank()
                            ? "Unavailable"
                            : username);
        });
        reasonColumn.setCellValueFactory(cell -> {
            String reason = cell.getValue().reason();
            return new ReadOnlyStringWrapper(
                    reason == null || reason.isBlank()
                            ? "Unavailable"
                            : reason);
        });
        saleColumn.setCellValueFactory(cell -> {
            Long saleId = cell.getValue().relatedSaleId();
            return new ReadOnlyStringWrapper(
                    saleId == null ? "—" : Long.toString(saleId));
        });
        createdColumn.setCellValueFactory(cell -> {
            LocalDateTime createdAt = cell.getValue().createdAt();
            return new ReadOnlyStringWrapper(
                    createdAt == null ? "Unavailable" : CREATED_FORMAT.format(createdAt));
        });
        changeColumn.setCellFactory(column -> signedNumberCell());
    }

    @FXML
    private void refreshHistory() {
        if (adjustmentInProgress) {
            return;
        }
        LocalDate start = startDate.getValue();
        LocalDate end = endDate.getValue();
        if (start == null || end == null) {
            historyTasks.invalidate();
            loadedRows = List.of();
            movementTable.getItems().clear();
            setOperationInProgress(false);
            statusLabel.setText("Choose both start and end dates.");
            return;
        }
        if (start.isAfter(end)) {
            historyTasks.invalidate();
            loadedRows = List.of();
            movementTable.getItems().clear();
            setOperationInProgress(false);
            statusLabel.setText("Start date must not be after end date.");
            return;
        }
        setOperationInProgress(true);
        statusLabel.setText("Loading movements...");
        historyTasks.submitSafely(
                () -> stockMovementService.getStockMovementReport(
                        authenticatedSession, start, end),
                rows -> {
                    loadedRows = List.copyOf(rows);
                    setOperationInProgress(false);
                    applyLocalFilters();
                },
                failure -> {
                    setOperationInProgress(false);
                    LOGGER.log(Level.WARNING, "Unable to load stock movements.", failure);
                    loadedRows = List.of();
                    movementTable.getItems().clear();
                    statusLabel.setText("Unable to load stock movements.");
                });
    }

    @FXML
    private void openAdjustmentDialog() {
        if (operationInProgress || !authenticatedSession.isAdmin()) {
            return;
        }
        if (productLoadState == ProductLoadState.LOADING) {
            productStatusLabel.setText("Loading products...");
            return;
        }
        if (productLoadState == ProductLoadState.FAILED) {
            productStatusLabel.setText("Unable to load products. Refresh to try again.");
            return;
        }
        if (availableProducts.isEmpty()) {
            productStatusLabel.setText("No products are available for adjustment.");
            return;
        }

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Adjust stock");
        dialog.setHeaderText("Create a manual stock adjustment");
        dialog.getDialogPane().getButtonTypes().setAll(
                ButtonType.OK, ButtonType.CANCEL);

        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(10);
        grid.setPadding(new Insets(20, 150, 10, 10));
        ComboBox<Product> product = new ComboBox<>();
        product.setPrefWidth(220);
        product.setItems(
                javafx.collections.FXCollections.observableArrayList(availableProducts));
        product.setCellFactory(column -> productChoiceCell());
        product.setButtonCell(productChoiceCell());
        TextField quantityChange = new TextField();
        TextArea reason = new TextArea();
        reason.setPrefRowCount(3);
        reason.setWrapText(true);
        grid.addRow(0, new Label("Product:"), product);
        grid.addRow(1, new Label("Quantity change:"), quantityChange);
        grid.addRow(2, new Label("Reason:"), reason);
        dialog.getDialogPane().setContent(grid);

        Optional<ButtonType> answer = dialog.showAndWait();
        if (answer.isEmpty() || answer.get() != ButtonType.OK) {
            return;
        }

        try {
            Product selectedProduct = product.getValue();
            if (selectedProduct == null) {
                throw new IllegalArgumentException("Select a product.");
            }
            int quantity;
            try {
                quantity = Integer.parseInt(quantityChange.getText().trim());
            } catch (RuntimeException exception) {
                throw new IllegalArgumentException(
                        "Enter a valid whole-number quantity change.");
            }
            if (quantity == 0) {
                throw new IllegalArgumentException(
                        "Quantity change must not be zero.");
            }
            if (reason.getText() == null || reason.getText().isBlank()) {
                throw new IllegalArgumentException("Reason must not be blank.");
            }
            submitAdjustment(
                    selectedProduct.getId(),
                    quantity,
                    reason.getText());
        } catch (RuntimeException exception) {
            showFailure(exception);
        }
    }

    void submitAdjustment(
            long productId, int quantityChange, String reason) {
        if (operationInProgress) {
            return;
        }
        if (productId <= 0) {
            throw new IllegalArgumentException("Select a valid product.");
        }
        if (quantityChange == 0) {
            throw new IllegalArgumentException("Quantity change must not be zero.");
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Reason must not be blank.");
        }
        if (reason.trim().length() > 255) {
            throw new IllegalArgumentException("Reason must not exceed 255 characters.");
        }
        adjustmentInProgress = true;
        setOperationInProgress(true);
        statusLabel.setText("Saving adjustment...");
        adjustmentTasks.submitSafely(
                () -> stockMovementService.adjustStock(
                        authenticatedSession,
                        productId,
                        quantityChange,
                        reason),
                movement -> {
                    adjustmentInProgress = false;
                    setOperationInProgress(false);
                    statusLabel.setText(
                            "Stock adjusted. Movement #" + movement.getId() + " recorded.");
                    refreshProducts();
                    refreshHistory();
                },
                failure -> {
                    adjustmentInProgress = false;
                    setOperationInProgress(false);
                    showFailure(failure);
                });
    }

    private void refreshProducts() {
        if (operationInProgress) {
            return;
        }
        productLoadState = ProductLoadState.LOADING;
        productStatusLabel.setText("Loading products...");
        updateProductControls();
        productTasks.submitSafely(
                productService::getAllProducts,
                products -> {
                    availableProducts = List.copyOf(products);
                    productLoadState = ProductLoadState.LOADED;
                    Product selected = getSelectedProduct();
                    productFilter.getItems().setAll();
                    productFilter.getItems().add(ALL_PRODUCTS);
                    productFilter.getItems().addAll(availableProducts);
                    if (selected != null) {
                        availableProducts.stream()
                                .filter(item -> item.getId() == selected.getId())
                                .findFirst()
                                .ifPresent(item ->
                                        productFilter.getSelectionModel().select(item));
                    } else {
                        productFilter.getSelectionModel().select(ALL_PRODUCTS);
                    }
                    productStatusLabel.setText(availableProducts.isEmpty()
                            ? "No products are available for adjustment."
                            : availableProducts.size() == 1
                                    ? "1 product available for adjustment."
                                    : availableProducts.size()
                                            + " products available for adjustment.");
                    updateProductControls();
                },
                failure -> {
                    LOGGER.log(Level.WARNING, "Unable to load products.", failure);
                    availableProducts = List.of();
                    productLoadState = ProductLoadState.FAILED;
                    productFilter.getItems().setAll(ALL_PRODUCTS);
                    productFilter.getSelectionModel().select(ALL_PRODUCTS);
                    productStatusLabel.setText(
                            "Unable to load products. Refresh to try again.");
                    updateProductControls();
                });
    }

    @FXML
    private void refreshProductsAction() {
        refreshProducts();
    }

    private Product getSelectedProduct() {
        Object selected = productFilter.getValue();
        return selected instanceof Product product ? product : null;
    }

    private void applyLocalFilters() {
        String query = searchField == null || searchField.getText() == null
                ? ""
                : searchField.getText().strip().toLowerCase(Locale.ROOT);
        String type = movementTypeFilter == null
                ? ALL_TYPES
                : movementTypeFilter.getValue();
        Product product = getSelectedProduct();
        List<StockMovementReportRow> filtered = new ArrayList<>();
        for (StockMovementReportRow row : loadedRows) {
            if (product != null && row.productId() != product.getId()) {
                continue;
            }
            if (type != null
                    && !ALL_TYPES.equals(type)
                    && !row.movementType().name().equals(type)) {
                continue;
            }
            if (!query.isEmpty()) {
                String searchable = String.join(" ",
                                row.productName() == null ? "" : row.productName(),
                                row.reason() == null ? "" : row.reason(),
                                row.responsibleUsername() == null
                                        ? "" : row.responsibleUsername(),
                                row.movementType().name())
                        .toLowerCase(Locale.ROOT);
                if (!searchable.contains(query)) {
                    continue;
                }
            }
            filtered.add(row);
        }
        movementTable.getItems().setAll(filtered);
        statusLabel.setText(filtered.isEmpty()
                ? "No movements match the selected filters."
                : filtered.size() == 1
                        ? "1 movement"
                        : filtered.size() + " movements");
    }

    private void setOperationInProgress(boolean inProgress) {
        operationInProgress = inProgress;
        updateProductControls();
        refreshButton.setDisable(inProgress);
        startDate.setDisable(inProgress);
        endDate.setDisable(inProgress);
        movementTypeFilter.setDisable(inProgress);
        searchField.setDisable(inProgress);
    }

    private void updateProductControls() {
        if (adjustButton != null) {
            adjustButton.setDisable(
                    operationInProgress
                            || productLoadState != ProductLoadState.LOADED
                            || availableProducts.isEmpty());
        }
        if (refreshProductsButton != null) {
            refreshProductsButton.setDisable(
                    operationInProgress
                            || productLoadState == ProductLoadState.LOADING);
        }
        if (productFilter != null) {
            productFilter.setDisable(
                    operationInProgress
                            || productLoadState == ProductLoadState.LOADING);
        }
    }

    private void showFailure(Throwable failure) {
        LOGGER.log(Level.WARNING, "Stock movement operation failed.", failure);
        if (failure instanceof IllegalArgumentException
                || failure instanceof SecurityException) {
            statusLabel.setText(failure.getMessage());
        } else {
            statusLabel.setText("Unable to complete the stock movement operation.");
        }
    }

    private ListCell<Product> productChoiceCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(Product item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null
                        ? ""
                        : item.getName() + " (" + item.getCode() + ")");
            }
        };
    }

    @Override
    public void dispose() {
        historyTasks.invalidate();
        productTasks.invalidate();
        adjustmentTasks.invalidate();
        setOperationInProgress(false);
        loadedRows = List.of();
        movementTable.getItems().clear();
    }

    private enum ProductLoadState {
        LOADING,
        LOADED,
        FAILED
    }

    private ListCell<Object> productCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(Object item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText("");
                } else if (item instanceof Product product) {
                    setText(product.getName() + " (" + product.getCode() + ")");
                } else {
                    setText(item.toString());
                }
            }
        };
    }

    private TableCell<StockMovementReportRow, Number> signedNumberCell() {
        return new TableCell<>() {
            @Override
            protected void updateItem(Number value, boolean empty) {
                super.updateItem(value, empty);
                setText(empty || value == null
                        ? ""
                        : Integer.toString(value.intValue()));
            }
        };
    }
}
