package com.inventory.dao;

import com.inventory.controller.AuthenticatedSession;
import com.inventory.model.Sale;
import com.inventory.util.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class SaleDao {
    private static final String SELECT_COLUMNS =
            "SELECT sales.id, sales.user_id, sales.sale_date, sales.total_amount FROM sales";
    private final ConnectionProvider connectionProvider;

    public SaleDao() {
        this(DatabaseConnection::getConnection);
    }

    SaleDao(ConnectionProvider connectionProvider) {
        this.connectionProvider = java.util.Objects.requireNonNull(connectionProvider);
    }

    public Sale save(Sale sale, Connection connection) throws SQLException {
        String sql;
        boolean useSuppliedSaleDate = sale.getSaleDate() != null;
        if (useSuppliedSaleDate) {
            sql = """
                    INSERT INTO sales (user_id, sale_date, total_amount)
                    VALUES (?, ?, ?)
                    """;
        } else {
            sql = """
                    INSERT INTO sales (user_id, total_amount)
                    VALUES (?, ?)
                    """;
        }

        try (PreparedStatement statement = connection.prepareStatement(
                sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, sale.getUserId());
            if (useSuppliedSaleDate) {
                statement.setTimestamp(2, Timestamp.valueOf(sale.getSaleDate()));
                statement.setBigDecimal(3, sale.getTotalAmount());
            } else {
                statement.setBigDecimal(2, sale.getTotalAmount());
            }
            statement.executeUpdate();

            try (ResultSet generatedKeys = statement.getGeneratedKeys()) {
                if (generatedKeys.next()) {
                    sale.setId(generatedKeys.getLong(1));
                } else {
                    throw new SQLException("Inserting the sale did not return a generated ID.");
                }
            }
        }

        try (PreparedStatement statement =
                     connection.prepareStatement(
                             "SELECT sale_date FROM sales WHERE id = ?")) {
            statement.setLong(1, sale.getId());
            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    Timestamp saleDate = resultSet.getTimestamp("sale_date");
                    sale.setSaleDate(
                            saleDate == null ? null : saleDate.toLocalDateTime());
                }
            }
        }

        return sale;
    }

    public List<Sale> findVisibleTo(AuthenticatedSession session) throws SQLException {
        long userId = requireValidSession(session);
        boolean admin = session.isAdmin();
        String sql = SELECT_COLUMNS
                + (admin ? "" : " WHERE sales.user_id = ?")
                + " ORDER BY sales.sale_date DESC, sales.id DESC";
        List<Sale> sales = new ArrayList<>();

        try (Connection connection = connectionProvider.open();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            if (!admin) {
                statement.setLong(1, userId);
            }
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    sales.add(mapSale(resultSet));
                }
            }
        }

        return sales;
    }

    public Optional<Sale> findById(long id, AuthenticatedSession session) throws SQLException {
        long userId = requireValidSession(session);
        if (id <= 0) {
            throw new IllegalArgumentException("Sale ID must be positive.");
        }
        String sql = SELECT_COLUMNS + " WHERE sales.id = ?"
                + (session.isAdmin() ? "" : " AND sales.user_id = ?");

        try (Connection connection = connectionProvider.open();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);
            if (!session.isAdmin()) {
                statement.setLong(2, userId);
            }

            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    return Optional.of(mapSale(resultSet));
                }
            }
        }

        return Optional.empty();
    }

    static long requireValidSession(AuthenticatedSession session) {
        if (session == null) {
            throw new SecurityException("An authenticated session is required.");
        }
        long userId = session.getUserId();
        String role = session.getRole();
        if (userId <= 0 || (!"USER".equals(role) && !"ADMIN".equals(role))) {
            throw new SecurityException("The authenticated session is invalid.");
        }
        return userId;
    }

    @FunctionalInterface
    interface ConnectionProvider {
        Connection open() throws SQLException;
    }

    private Sale mapSale(ResultSet resultSet) throws SQLException {
        Timestamp saleDate = resultSet.getTimestamp("sale_date");
        return new Sale(
                resultSet.getLong("id"),
                resultSet.getLong("user_id"),
                saleDate == null ? null : saleDate.toLocalDateTime(),
                resultSet.getBigDecimal("total_amount"));
    }
}
