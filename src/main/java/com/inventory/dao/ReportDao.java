package com.inventory.dao;

import com.inventory.model.InventoryReportRow;
import com.inventory.model.SalesSummary;
import com.inventory.model.StockStatus;
import com.inventory.util.DatabaseConnection;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class ReportDao {
    private final ConnectionProvider connectionProvider;

    public ReportDao() {
        this(DatabaseConnection::getConnection);
    }

    ReportDao(ConnectionProvider connectionProvider) {
        this.connectionProvider = Objects.requireNonNull(connectionProvider);
    }

    public SalesSummary findSalesSummary(LocalDate start, LocalDate end)
            throws SQLException {
        String sql = """
                SELECT COALESCE(SUM(total_amount), 0),
                       COUNT(*),
                       COALESCE(AVG(total_amount), 0)
                FROM sales
                WHERE sale_date >= ? AND sale_date < ?
                """;
        try (Connection connection = connectionProvider.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setTimestamp(1, Timestamp.valueOf(start.atStartOfDay()));
            statement.setTimestamp(2, Timestamp.valueOf(end.plusDays(1).atStartOfDay()));
            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    return new SalesSummary(
                            scaleMoney(resultSet.getBigDecimal(1)),
                            resultSet.getLong(2),
                            scaleMoney(resultSet.getBigDecimal(3)));
                }
            }
        }
        return new SalesSummary(BigDecimal.ZERO.setScale(2), 0,
                BigDecimal.ZERO.setScale(2));
    }

    public List<InventoryReportRow> findInventoryReport() throws SQLException {
        String sql = """
                SELECT p.id, p.name AS product_name, p.code, c.name AS category_name,
                       p.quantity, p.minimum_stock
                FROM products p
                LEFT JOIN categories c ON c.id = p.category_id
                ORDER BY p.id
                """;
        List<InventoryReportRow> rows = new ArrayList<>();
        try (Connection connection = connectionProvider.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                int quantity = resultSet.getInt("quantity");
                int minimumStock = resultSet.getInt("minimum_stock");
                rows.add(new InventoryReportRow(
                        resultSet.getLong("id"),
                        resultSet.getString("product_name"),
                        resultSet.getString("code"),
                        resultSet.getString("category_name"),
                        quantity,
                        minimumStock,
                        stockStatus(quantity, minimumStock)));
            }
        }
        return rows;
    }

    public List<InventoryReportRow> findLowStockReport() throws SQLException {
        String sql = """
                SELECT p.id, p.name AS product_name, p.code, c.name AS category_name,
                       p.quantity, p.minimum_stock
                FROM products p
                LEFT JOIN categories c ON c.id = p.category_id
                WHERE p.quantity = 0
                   OR (p.quantity > 0 AND p.quantity <= p.minimum_stock)
                ORDER BY p.quantity ASC, p.name ASC, p.id ASC
                """;
        List<InventoryReportRow> rows = new ArrayList<>();
        try (Connection connection = connectionProvider.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                int quantity = resultSet.getInt("quantity");
                int minimumStock = resultSet.getInt("minimum_stock");
                rows.add(new InventoryReportRow(
                        resultSet.getLong("id"),
                        resultSet.getString("product_name"),
                        resultSet.getString("code"),
                        resultSet.getString("category_name"),
                        quantity,
                        minimumStock,
                        stockStatus(quantity, minimumStock)));
            }
        }
        return rows;
    }

    private StockStatus stockStatus(int quantity, int minimumStock) {
        if (quantity == 0) {
            return StockStatus.OUT_OF_STOCK;
        }
        if (quantity <= minimumStock) {
            return StockStatus.LOW_STOCK;
        }
        return StockStatus.IN_STOCK;
    }

    private BigDecimal scaleMoney(BigDecimal value) {
        return value == null
                ? BigDecimal.ZERO.setScale(2)
                : value.setScale(2, java.math.RoundingMode.HALF_UP);
    }

    @FunctionalInterface
    interface ConnectionProvider {
        Connection getConnection() throws SQLException;
    }
}
