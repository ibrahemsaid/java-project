package com.inventory.dao;

import com.inventory.model.StockMovement;
import com.inventory.model.StockMovementReportRow;
import com.inventory.model.StockMovementType;
import com.inventory.service.StockMovementService;
import com.inventory.service.StockMovementService.HistoryReadPermit;
import com.inventory.util.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class StockMovementDao {
    private static final String SELECT_COLUMNS = """
            SELECT id, product_id, user_id, movement_type, quantity_change,
                   quantity_before, quantity_after, reason, reference_sale_id, created_at
            FROM stock_movements
            """;

    private static final String REPORT_SELECT_COLUMNS = """
            SELECT sm.id, sm.product_id, p.name AS product_name,
                   sm.movement_type, sm.quantity_change,
                   sm.quantity_before, sm.quantity_after,
                   sm.user_id, u.username, sm.reason,
                   sm.reference_sale_id, sm.created_at
            FROM stock_movements sm
            LEFT JOIN products p ON p.id = sm.product_id
            LEFT JOIN users u ON u.id = sm.user_id
            WHERE sm.created_at >= ? AND sm.created_at < ?
            ORDER BY sm.created_at DESC, sm.id DESC
            """;

    private final ConnectionProvider connectionProvider;

    public StockMovementDao() {
        this(DatabaseConnection::getConnection);
    }

    StockMovementDao(ConnectionProvider connectionProvider) {
        this.connectionProvider = Objects.requireNonNull(connectionProvider);
    }

    public StockMovement save(
            StockMovement movement,
            Connection connection,
            StockMovementService.WritePermit permit) throws SQLException {
        if (permit == null) {
            throw new SecurityException(
                    "Stock movements must be written through StockMovementService.");
        }
        Objects.requireNonNull(movement, "Stock movement must not be null.");
        Objects.requireNonNull(connection, "Connection must not be null.");
        String sql = """
                INSERT INTO stock_movements (
                    product_id, user_id, movement_type, quantity_change,
                    quantity_before, quantity_after, reason, reference_sale_id
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """;

        try (PreparedStatement statement = connection.prepareStatement(
                sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, movement.getProductId());
            statement.setLong(2, movement.getUserId());
            statement.setString(3, movement.getMovementType().name());
            statement.setInt(4, movement.getQuantityChange());
            statement.setInt(5, movement.getQuantityBefore());
            statement.setInt(6, movement.getQuantityAfter());
            statement.setString(7, movement.getReason());

            if (movement.getReferenceSaleId() == null) {
                statement.setNull(8, Types.BIGINT);
            } else {
                statement.setLong(8, movement.getReferenceSaleId());
            }

            statement.executeUpdate();

            try (ResultSet generatedKeys = statement.getGeneratedKeys()) {
                if (generatedKeys.next()) {
                    movement.setId(generatedKeys.getLong(1));
                    return movement;
                }
            }
        }

        throw new SQLException("Inserting the stock movement did not return a generated ID.");
    }

    public List<StockMovement> findAll(HistoryReadPermit permit) throws SQLException {
        requireHistoryReadPermit(permit);
        String sql = SELECT_COLUMNS
                + " ORDER BY created_at DESC, id DESC";
        List<StockMovement> movements = new ArrayList<>();

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                movements.add(mapStockMovement(resultSet));
            }
        }

        return movements;
    }

    public List<StockMovement> findByProductId(
            long productId, HistoryReadPermit permit) throws SQLException {
        requireHistoryReadPermit(permit);
        String sql = SELECT_COLUMNS
                + " WHERE product_id = ?"
                + " ORDER BY created_at DESC, id DESC";
        List<StockMovement> movements = new ArrayList<>();

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, productId);

            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    movements.add(mapStockMovement(resultSet));
                }
            }
        }

        return movements;
    }

    public List<StockMovement> findBySaleId(
            long saleId, HistoryReadPermit permit) throws SQLException {
        requireHistoryReadPermit(permit);
        String sql = SELECT_COLUMNS
                + " WHERE reference_sale_id = ?"
                + " ORDER BY created_at DESC, id DESC";
        List<StockMovement> movements = new ArrayList<>();

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, saleId);

            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    movements.add(mapStockMovement(resultSet));
                }
            }
        }

        return movements;
    }

    public List<StockMovementReportRow> findReportRows(
            HistoryReadPermit permit,
            LocalDateTime startInclusive,
            LocalDateTime endExclusive) throws SQLException {
        requireHistoryReadPermit(permit);
        Objects.requireNonNull(startInclusive, "Start date must not be null.");
        Objects.requireNonNull(endExclusive, "End date must not be null.");
        if (!startInclusive.isBefore(endExclusive)) {
            throw new IllegalArgumentException(
                    "Start date must be before the exclusive end date.");
        }

        List<StockMovementReportRow> rows = new ArrayList<>();
        try (Connection connection = connectionProvider.getConnection();
             PreparedStatement statement =
                     connection.prepareStatement(REPORT_SELECT_COLUMNS)) {
            statement.setTimestamp(1, Timestamp.valueOf(startInclusive));
            statement.setTimestamp(2, Timestamp.valueOf(endExclusive));
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    Timestamp createdAt = resultSet.getTimestamp("created_at");
                    rows.add(new StockMovementReportRow(
                            resultSet.getLong("id"),
                            resultSet.getLong("product_id"),
                            resultSet.getString("product_name"),
                            StockMovementType.valueOf(
                                    resultSet.getString("movement_type")),
                            resultSet.getInt("quantity_change"),
                            resultSet.getInt("quantity_before"),
                            resultSet.getInt("quantity_after"),
                            resultSet.getLong("user_id"),
                            resultSet.getString("username"),
                            resultSet.getString("reason"),
                            resultSet.getObject("reference_sale_id", Long.class),
                            createdAt == null ? null : createdAt.toLocalDateTime()));
                }
            }
        }
        return rows;
    }

    private void requireHistoryReadPermit(HistoryReadPermit permit) {
        Objects.requireNonNull(
                permit, "Stock movement history must be read through StockMovementService.");
    }

    @FunctionalInterface
    interface ConnectionProvider {
        Connection getConnection() throws SQLException;
    }

    private StockMovement mapStockMovement(ResultSet resultSet) throws SQLException {
        Long referenceSaleId = resultSet.getObject("reference_sale_id", Long.class);
        Timestamp createdAt = resultSet.getTimestamp("created_at");

        return new StockMovement(
                resultSet.getLong("id"),
                resultSet.getLong("product_id"),
                resultSet.getLong("user_id"),
                StockMovementType.valueOf(resultSet.getString("movement_type")),
                resultSet.getInt("quantity_change"),
                resultSet.getInt("quantity_before"),
                resultSet.getInt("quantity_after"),
                resultSet.getString("reason"),
                referenceSaleId,
                createdAt == null ? null : createdAt.toLocalDateTime());
    }
}
