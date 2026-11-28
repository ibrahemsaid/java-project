package com.inventory.controller;

import com.inventory.model.DashboardSnapshot;
import com.inventory.model.Sale;
import com.inventory.model.StockMovement;
import com.inventory.service.DashboardService;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;

public class DashboardController implements DisposableController {
    private static final Logger LOGGER =
            Logger.getLogger(DashboardController.class.getName());
    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final DashboardService dashboardService;
    private final AuthenticatedSession authenticatedSession;
    private final LatestTaskRunner<DashboardSnapshot> dashboardTasks;

    @FXML private Button refreshButton;
    @FXML private Label statusLabel;
    @FXML private Label productsValue;
    @FXML private Label categoriesValue;
    @FXML private Label salesCountValue;
    @FXML private Label salesAmountValue;
    @FXML private Label lowStockValue;
    @FXML private Label outOfStockValue;
    @FXML private HBox adminStockCards;
    @FXML private VBox recentMovementsSection;

    @FXML private TableView<Sale> recentSalesTable;
    @FXML private TableColumn<Sale, Number> saleIdColumn;
    @FXML private TableColumn<Sale, String> saleDateColumn;
    @FXML private TableColumn<Sale, String> saleAmountColumn;
    @FXML private TableView<StockMovement> recentMovementsTable;
    @FXML private TableColumn<StockMovement, Number> movementIdColumn;
    @FXML private TableColumn<StockMovement, Number> movementProductColumn;
    @FXML private TableColumn<StockMovement, String> movementTypeColumn;
    @FXML private TableColumn<StockMovement, Number> movementChangeColumn;
    @FXML private TableColumn<StockMovement, String> movementReasonColumn;
    @FXML private TableColumn<StockMovement, String> movementCreatedColumn;

    private boolean refreshInProgress;

    public DashboardController(
            DashboardService dashboardService,
            AuthenticatedSession authenticatedSession) {
        this(
                dashboardService,
                authenticatedSession,
                BackgroundTaskExecutor.shared());
    }

    DashboardController(
            DashboardService dashboardService,
            AuthenticatedSession authenticatedSession,
            Executor taskExecutor) {
        this.dashboardService = Objects.requireNonNull(dashboardService);
        if (authenticatedSession == null
                || authenticatedSession.getUserId() <= 0
                || authenticatedSession.getUsername() == null
                || authenticatedSession.getUsername().isBlank()
                || (!authenticatedSession.isAdmin()
                        && !"USER".equals(authenticatedSession.getRole()))) {
            throw new SecurityException(
                    "A valid authenticated session is required for Dashboard.");
        }
        this.authenticatedSession = authenticatedSession;
        this.dashboardTasks =
                new LatestTaskRunner<>(Objects.requireNonNull(taskExecutor));
    }

    @FXML
    private void initialize() {
        configureTables();
        applySessionRestrictions();
        refreshDashboard();
    }

    private void configureTables() {
        saleIdColumn.setCellValueFactory(cell ->
                new ReadOnlyObjectWrapper<>(cell.getValue().getId()));
        saleDateColumn.setCellValueFactory(cell -> {
            LocalDateTime date = cell.getValue().getSaleDate();
            return new ReadOnlyStringWrapper(
                    date == null ? "Unavailable" : DATE_FORMAT.format(date));
        });
        saleAmountColumn.setCellValueFactory(cell ->
                new ReadOnlyStringWrapper(
                        formatMoney(cell.getValue().getTotalAmount())));

        movementIdColumn.setCellValueFactory(cell ->
                new ReadOnlyObjectWrapper<>(cell.getValue().getId()));
        movementProductColumn.setCellValueFactory(cell ->
                new ReadOnlyObjectWrapper<>(cell.getValue().getProductId()));
        movementTypeColumn.setCellValueFactory(cell ->
                new ReadOnlyStringWrapper(
                        cell.getValue().getMovementType().name()));
        movementChangeColumn.setCellValueFactory(cell ->
                new ReadOnlyObjectWrapper<>(cell.getValue().getQuantityChange()));
        movementReasonColumn.setCellValueFactory(cell -> {
            String reason = cell.getValue().getReason();
            return new ReadOnlyStringWrapper(
                    reason == null || reason.isBlank()
                            ? "Unavailable"
                            : reason);
        });
        movementCreatedColumn.setCellValueFactory(cell -> {
            LocalDateTime date = cell.getValue().getCreatedAt();
            return new ReadOnlyStringWrapper(
                    date == null ? "Unavailable" : DATE_FORMAT.format(date));
        });
    }

    @FXML
    void refreshDashboard() {
        applySessionRestrictions();
        setRefreshInProgress(true);
        statusLabel.setText("Loading dashboard...");
        dashboardTasks.submitSafely(
                () -> dashboardService.getSnapshot(authenticatedSession),
                snapshot -> {
                    setRefreshInProgress(false);
                    applySnapshot(snapshot);
                },
                failure -> {
                    setRefreshInProgress(false);
                    LOGGER.log(Level.WARNING, "Unable to load dashboard.", failure);
                    productsValue.setText("Unavailable");
                    categoriesValue.setText("Unavailable");
                    salesCountValue.setText("Unavailable");
                    salesAmountValue.setText("Unavailable");
                    lowStockValue.setText("Unavailable");
                    outOfStockValue.setText("Unavailable");
                    recentSalesTable.getItems().clear();
                    recentMovementsTable.getItems().clear();
                    applySessionRestrictions();
                    statusLabel.setText(
                            "Unable to load dashboard data. Refresh to try again.");
                });
    }

    private void applySnapshot(DashboardSnapshot snapshot) {
        boolean admin = authenticatedSession.isAdmin() && snapshot.admin();
        productsValue.setText(Long.toString(snapshot.totalProducts()));
        categoriesValue.setText(Long.toString(snapshot.totalCategories()));
        salesCountValue.setText(Long.toString(snapshot.visibleSalesCount()));
        salesAmountValue.setText(formatMoney(snapshot.visibleSalesAmount()));
        lowStockValue.setText(
                admin ? Long.toString(snapshot.lowStockCount()) : "Hidden");
        outOfStockValue.setText(
                admin ? Long.toString(snapshot.outOfStockCount()) : "Hidden");
        recentSalesTable.getItems().setAll(snapshot.recentSales());

        setAdminSectionsVisible(admin);
        recentMovementsTable.getItems().setAll(
                admin ? snapshot.recentStockMovements() : java.util.List.of());

        if (snapshot.recentSales().isEmpty()) {
            statusLabel.setText(
                    admin
                            ? "Dashboard loaded. No sales are available."
                            : "Dashboard loaded. No invoices are available.");
        } else {
            statusLabel.setText(
                    admin
                            ? "Dashboard loaded. Administrative inventory and sales data."
                            : "Dashboard loaded. Showing only your invoice information.");
        }
    }

    @Override
    public void dispose() {
        dashboardTasks.invalidate();
        setRefreshInProgress(false);
        setAdminSectionsVisible(false);
        lowStockValue.setText("Hidden");
        outOfStockValue.setText("Hidden");
        clearAdminOnlyData();
    }

    private void applySessionRestrictions() {
        boolean admin = authenticatedSession.isAdmin();
        setAdminSectionsVisible(admin);
        if (!admin) {
            lowStockValue.setText("Hidden");
            outOfStockValue.setText("Hidden");
            clearAdminOnlyData();
        }
    }

    private void setAdminSectionsVisible(boolean visible) {
        adminStockCards.setVisible(visible);
        adminStockCards.setManaged(visible);
        recentMovementsSection.setVisible(visible);
        recentMovementsSection.setManaged(visible);
    }

    private void clearAdminOnlyData() {
        recentMovementsTable.getItems().clear();
    }

    private void setRefreshInProgress(boolean inProgress) {
        refreshInProgress = inProgress;
        refreshButton.setDisable(inProgress);
    }

    private String formatMoney(java.math.BigDecimal amount) {
        if (amount == null) {
            return "Unavailable";
        }
        return amount.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }
}
