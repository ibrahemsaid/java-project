package com.inventory.service;

import com.inventory.controller.AuthenticatedSession;
import com.inventory.dao.ProductDao;
import com.inventory.dao.ReportDao;
import com.inventory.dao.StockMovementDao;
import com.inventory.model.InventoryReportRow;
import com.inventory.model.SalesSummary;
import com.inventory.model.StockMovementReportRow;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

public class ReportService {
    private final ReportDao reportDao;
    private final StockMovementService stockMovementService;

    public ReportService(ReportDao reportDao) {
        this(reportDao, new StockMovementService(
                new ProductDao(), new StockMovementDao()));
    }

    public ReportService(
            ReportDao reportDao,
            StockMovementService stockMovementService) {
        this.reportDao = Objects.requireNonNull(reportDao);
        this.stockMovementService = Objects.requireNonNull(stockMovementService);
    }

    public SalesSummary getSalesSummary(
            AuthenticatedSession session,
            LocalDate start,
            LocalDate end) throws SQLException {
        requireAdmin(session);
        validateDateRange(start, end);
        return reportDao.findSalesSummary(start, end);
    }

    public List<InventoryReportRow> getInventoryReport(
            AuthenticatedSession session) throws SQLException {
        requireAdmin(session);
        return reportDao.findInventoryReport();
    }

    public List<StockMovementReportRow> getStockMovementReport(
            AuthenticatedSession session,
            LocalDate start,
            LocalDate end) throws SQLException {
        return stockMovementService.getStockMovementReport(session, start, end);
    }

    public List<InventoryReportRow> getLowStockReport(
            AuthenticatedSession session) throws SQLException {
        requireAdmin(session);
        return reportDao.findLowStockReport();
    }

    private void requireAdmin(AuthenticatedSession session) {
        if (session == null) {
            throw new SecurityException("An authenticated session is required.");
        }
        if (session.getUserId() <= 0
                || session.getUsername() == null
                || session.getUsername().isBlank()) {
            throw new SecurityException("The authenticated session is invalid.");
        }
        if (!session.isAdmin()) {
            throw new SecurityException("Only Admin users can access reports.");
        }
    }

    private void validateDateRange(LocalDate start, LocalDate end) {
        if (start == null || end == null) {
            throw new IllegalArgumentException("Start and end dates are required.");
        }
        if (start.isAfter(end)) {
            throw new IllegalArgumentException(
                    "Start date must not be after end date.");
        }
        try {
            end.plusDays(1);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException(
                    "End date is outside the supported range.", exception);
        }
    }
}
