package com.inventory.controller;

import com.inventory.model.InventoryReportRow;
import com.inventory.model.SalesSummary;
import com.inventory.model.StockMovementReportRow;
import com.inventory.service.ReportService;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;

public class ReportController {
    private static final Logger LOGGER =
            Logger.getLogger(ReportController.class.getName());

    private final ReportService reportService;
    private final AuthenticatedSession authenticatedSession;
    private final LatestTaskRunner<SalesSummary> salesTasks;
    private final LatestTaskRunner<List<InventoryReportRow>> inventoryTasks;
    private final LatestTaskRunner<List<StockMovementReportRow>> movementTasks;
    private final LatestTaskRunner<List<InventoryReportRow>> lowStockTasks;

    @FXML private DatePicker salesStartDate;
    @FXML private DatePicker salesEndDate;
    @FXML private Label salesTotalLabel;
    @FXML private Label salesCountLabel;
    @FXML private Label salesAverageLabel;
    @FXML private Label salesStatusLabel;

    @FXML private TableView<InventoryReportRow> inventoryTable;
    @FXML private TableColumn<InventoryReportRow, Number> inventoryIdColumn;
    @FXML private TableColumn<InventoryReportRow, String> inventoryNameColumn;
    @FXML private TableColumn<InventoryReportRow, String> inventoryCodeColumn;
    @FXML private TableColumn<InventoryReportRow, String> inventoryCategoryColumn;
    @FXML private TableColumn<InventoryReportRow, Number> inventoryQuantityColumn;
    @FXML private TableColumn<InventoryReportRow, Number> inventoryMinimumColumn;
    @FXML private TableColumn<InventoryReportRow, String> inventoryStatusColumn;
    @FXML private Label inventoryStatusLabel;

    @FXML private DatePicker movementStartDate;
    @FXML private DatePicker movementEndDate;
    @FXML private TableView<StockMovementReportRow> movementTable;
    @FXML private TableColumn<StockMovementReportRow, Number> movementIdColumn;
    @FXML private TableColumn<StockMovementReportRow, String> movementProductColumn;
    @FXML private TableColumn<StockMovementReportRow, String> movementTypeColumn;
    @FXML private TableColumn<StockMovementReportRow, Number> movementChangeColumn;
    @FXML private TableColumn<StockMovementReportRow, Number> movementBeforeColumn;
    @FXML private TableColumn<StockMovementReportRow, Number> movementAfterColumn;
    @FXML private TableColumn<StockMovementReportRow, String> movementUserColumn;
    @FXML private TableColumn<StockMovementReportRow, String> movementReasonColumn;
    @FXML private TableColumn<StockMovementReportRow, String> movementSaleColumn;
    @FXML private TableColumn<StockMovementReportRow, String> movementCreatedColumn;
    @FXML private Label movementStatusLabel;

    @FXML private TableView<InventoryReportRow> lowStockTable;
    @FXML private TableColumn<InventoryReportRow, Number> lowIdColumn;
    @FXML private TableColumn<InventoryReportRow, String> lowNameColumn;
    @FXML private TableColumn<InventoryReportRow, String> lowCodeColumn;
    @FXML private TableColumn<InventoryReportRow, String> lowCategoryColumn;
    @FXML private TableColumn<InventoryReportRow, Number> lowQuantityColumn;
    @FXML private TableColumn<InventoryReportRow, Number> lowMinimumColumn;
    @FXML private TableColumn<InventoryReportRow, String> lowStatusColumn;
    @FXML private Label lowStatusLabel;

    public ReportController(
            ReportService reportService,
            AuthenticatedSession authenticatedSession) {
        this(
                reportService,
                authenticatedSession,
                BackgroundTaskExecutor.daemonThreads("report-task"));
    }

    ReportController(
            ReportService reportService,
            AuthenticatedSession authenticatedSession,
            Executor taskExecutor) {
        this.reportService = Objects.requireNonNull(reportService);
        if (authenticatedSession == null
                || !authenticatedSession.isAdmin()
                || authenticatedSession.getUserId() <= 0
                || authenticatedSession.getUsername() == null
                || authenticatedSession.getUsername().isBlank()) {
            throw new SecurityException("Only a valid Admin session can access Reports.");
        }
        this.authenticatedSession = authenticatedSession;
        Objects.requireNonNull(taskExecutor);
        this.salesTasks = new LatestTaskRunner<>(taskExecutor);
        this.inventoryTasks = new LatestTaskRunner<>(taskExecutor);
        this.movementTasks = new LatestTaskRunner<>(taskExecutor);
        this.lowStockTasks = new LatestTaskRunner<>(taskExecutor);
    }

    @FXML
    private void initialize() {
        configureInventoryTable();
        configureMovementTable();
        configureLowStockTable();

        LocalDate today = LocalDate.now();
        salesStartDate.setValue(today.minusDays(29));
        salesEndDate.setValue(today);
        movementStartDate.setValue(today.minusDays(29));
        movementEndDate.setValue(today);

        refreshSales();
        refreshInventory();
        refreshMovements();
        refreshLowStock();
    }

    @FXML
    private void refreshSales() {
        LocalDate start = salesStartDate.getValue();
        LocalDate end = salesEndDate.getValue();
        if (start == null || end == null) {
            salesTasks.invalidate();
            salesStatusLabel.setText("Choose both start and end dates.");
            return;
        }
        if (start.isAfter(end)) {
            salesTasks.invalidate();
            salesStatusLabel.setText("Start date must not be after end date.");
            return;
        }
        salesStatusLabel.setText("Loading...");
        salesTasks.submit(
                () -> reportService.getSalesSummary(authenticatedSession, start, end),
                summary -> {
                    salesTotalLabel.setText(summary.totalSales().toPlainString());
                    salesCountLabel.setText(Long.toString(summary.invoiceCount()));
                    salesAverageLabel.setText(
                            summary.averageInvoiceValue().toPlainString());
                    salesStatusLabel.setText(
                            "Inclusive start date through end of selected end date.");
                },
                failure -> {
                    LOGGER.log(Level.WARNING, "Unable to load sales summary.", failure);
                    salesStatusLabel.setText("Unable to load sales summary.");
                });
    }

    @FXML
    private void refreshInventory() {
        inventoryStatusLabel.setText("Loading...");
        inventoryTasks.submit(
                () -> reportService.getInventoryReport(authenticatedSession),
                rows -> {
                    inventoryTable.getItems().setAll(rows);
                    inventoryStatusLabel.setText(rows.size()
                            + (rows.size() == 1 ? " product" : " products"));
                },
                failure -> {
                    LOGGER.log(Level.WARNING, "Unable to load inventory.", failure);
                    inventoryStatusLabel.setText("Unable to load inventory.");
                });
    }

    @FXML
    private void refreshMovements() {
        LocalDate start = movementStartDate.getValue();
        LocalDate end = movementEndDate.getValue();
        if (start == null || end == null) {
            movementTasks.invalidate();
            movementStatusLabel.setText("Choose both start and end dates.");
            return;
        }
        if (start.isAfter(end)) {
            movementTasks.invalidate();
            movementStatusLabel.setText("Start date must not be after end date.");
            return;
        }
        movementStatusLabel.setText("Loading...");
        movementTasks.submit(
                () -> reportService.getStockMovementReport(
                        authenticatedSession, start, end),
                rows -> {
                    movementTable.getItems().setAll(rows);
                    movementStatusLabel.setText(rows.size()
                            + (rows.size() == 1 ? " movement" : " movements"));
                },
                failure -> {
                    LOGGER.log(Level.WARNING, "Unable to load movements.", failure);
                    movementStatusLabel.setText("Unable to load movements.");
                });
    }

    @FXML
    private void refreshLowStock() {
        lowStatusLabel.setText("Loading...");
        lowStockTasks.submit(
                () -> reportService.getLowStockReport(authenticatedSession),
                rows -> {
                    lowStockTable.getItems().setAll(rows);
                    lowStatusLabel.setText(rows.size()
                            + (rows.size() == 1 ? " product" : " products"));
                },
                failure -> {
                    LOGGER.log(Level.WARNING, "Unable to load low stock.", failure);
                    lowStatusLabel.setText("Unable to load low stock.");
                });
    }

    private void configureInventoryTable() {
        inventoryIdColumn.setCellValueFactory(
                cell -> new ReadOnlyObjectWrapper<>(cell.getValue().productId()));
        inventoryNameColumn.setCellValueFactory(
                cell -> new ReadOnlyStringWrapper(cell.getValue().productName()));
        inventoryCodeColumn.setCellValueFactory(
                cell -> new ReadOnlyStringWrapper(cell.getValue().productCode()));
        inventoryCategoryColumn.setCellValueFactory(
                cell -> new ReadOnlyStringWrapper(cell.getValue().categoryName()));
        inventoryQuantityColumn.setCellValueFactory(
                cell -> new ReadOnlyObjectWrapper<>(cell.getValue().quantity()));
        inventoryMinimumColumn.setCellValueFactory(
                cell -> new ReadOnlyObjectWrapper<>(cell.getValue().minimumStock()));
        inventoryStatusColumn.setCellValueFactory(
                cell -> new ReadOnlyStringWrapper(
                        cell.getValue().stockStatus().getLabel()));
    }

    private void configureMovementTable() {
        movementIdColumn.setCellValueFactory(
                cell -> new ReadOnlyObjectWrapper<>(cell.getValue().movementId()));
        movementProductColumn.setCellValueFactory(
                cell -> new ReadOnlyStringWrapper(cell.getValue().productName()));
        movementTypeColumn.setCellValueFactory(
                cell -> new ReadOnlyStringWrapper(
                        cell.getValue().movementType().name()));
        movementChangeColumn.setCellValueFactory(
                cell -> new ReadOnlyObjectWrapper<>(cell.getValue().quantityChange()));
        movementBeforeColumn.setCellValueFactory(
                cell -> new ReadOnlyObjectWrapper<>(cell.getValue().quantityBefore()));
        movementAfterColumn.setCellValueFactory(
                cell -> new ReadOnlyObjectWrapper<>(cell.getValue().quantityAfter()));
        movementUserColumn.setCellValueFactory(
                cell -> new ReadOnlyStringWrapper(
                        cell.getValue().responsibleUsername()));
        movementReasonColumn.setCellValueFactory(
                cell -> new ReadOnlyStringWrapper(cell.getValue().reason()));
        movementSaleColumn.setCellValueFactory(
                cell -> new ReadOnlyStringWrapper(
                        cell.getValue().relatedSaleId() == null
                                ? "—"
                                : Long.toString(cell.getValue().relatedSaleId())));
        movementCreatedColumn.setCellValueFactory(
                cell -> new ReadOnlyStringWrapper(
                        cell.getValue().createdAt() == null
                                ? "—"
                                : cell.getValue().createdAt().toString()));
    }

    private void configureLowStockTable() {
        lowIdColumn.setCellValueFactory(
                cell -> new ReadOnlyObjectWrapper<>(cell.getValue().productId()));
        lowNameColumn.setCellValueFactory(
                cell -> new ReadOnlyStringWrapper(cell.getValue().productName()));
        lowCodeColumn.setCellValueFactory(
                cell -> new ReadOnlyStringWrapper(cell.getValue().productCode()));
        lowCategoryColumn.setCellValueFactory(
                cell -> new ReadOnlyStringWrapper(cell.getValue().categoryName()));
        lowQuantityColumn.setCellValueFactory(
                cell -> new ReadOnlyObjectWrapper<>(cell.getValue().quantity()));
        lowMinimumColumn.setCellValueFactory(
                cell -> new ReadOnlyObjectWrapper<>(cell.getValue().minimumStock()));
        lowStatusColumn.setCellValueFactory(
                cell -> new ReadOnlyStringWrapper(
                        cell.getValue().stockStatus().getLabel()));
    }

}
