package com.inventory.dao;

import com.inventory.model.User;
import com.inventory.util.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import com.inventory.model.UserSummary;

public class UserDao {
    private static final String SELECT_COLUMNS =
            "SELECT id, username, password_hash, role, created_at FROM users";
    private final ConnectionProvider connectionProvider;

    public UserDao() {
        this(DatabaseConnection::getConnection);
    }

    UserDao(ConnectionProvider connectionProvider) {
        this.connectionProvider = Objects.requireNonNull(connectionProvider);
    }

    public Optional<User> findById(long id) throws SQLException {
        String sql = SELECT_COLUMNS + " WHERE id = ?";

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);

            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    return Optional.of(mapUser(resultSet));
                }
            }
        }

        return Optional.empty();
    }

    public Optional<User> findByUsername(String username) throws SQLException {
        String sql = SELECT_COLUMNS + " WHERE username = ?";

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, username);

            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    return Optional.of(mapUser(resultSet));
                }
            }
        }

        return Optional.empty();
    }

    public User saveRegisteredUser(String username, String passwordHash) throws SQLException {
        if (username == null || passwordHash == null) {
            throw new IllegalArgumentException("Username and password hash are required.");
        }
        User user = new User(username, passwordHash, "USER");
        try (Connection connection = connectionProvider.getConnection()) {
            return insertUser(connection, user);
        }
    }

    public UserPageResult findPage(
            String query,
            RoleFilter roleFilter,
            int page,
            int pageSize) throws SQLException {
        if (page < 1) {
            throw new IllegalArgumentException("Page number must be at least 1.");
        }
        if (pageSize <= 0) {
            throw new IllegalArgumentException("Page size must be positive.");
        }
        Objects.requireNonNull(roleFilter, "Role filter must not be null.");

        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        if (query != null && !query.isBlank()) {
            where.append(" AND LOWER(username) LIKE ? ESCAPE '\\\\'");
        }
        if (roleFilter != RoleFilter.ALL) {
            where.append(" AND role = ?");
        }

        try (Connection connection = connectionProvider.getConnection()) {
            long totalItems;
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT COUNT(*) FROM users" + where)) {
                bindSearchFilters(statement, query, roleFilter, 1);
                try (ResultSet resultSet = statement.executeQuery()) {
                    totalItems = resultSet.next() ? resultSet.getLong(1) : 0;
                }
            }

            if (totalItems == 0) {
                return new UserPageResult(List.of(), 0);
            }

            long offset;
            try {
                offset = Math.multiplyExact((long) page - 1L, (long) pageSize);
            } catch (ArithmeticException exception) {
                throw new IllegalArgumentException(
                        "Pagination offset exceeds the supported range.", exception);
            }

            String sql = "SELECT id, username, role, created_at FROM users"
                    + where + " ORDER BY id ASC LIMIT ? OFFSET ?";
            List<UserSummary> users = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                int index = bindSearchFilters(statement, query, roleFilter, 1);
                statement.setLong(index++, pageSize);
                statement.setLong(index, offset);
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        users.add(mapUserSummary(resultSet));
                    }
                }
            }
            return new UserPageResult(users, totalItems);
        }
    }

    public Optional<UserSummary> findSummaryById(long id) throws SQLException {
        if (id <= 0) {
            throw new IllegalArgumentException("User ID must be positive.");
        }
        String sql = "SELECT id, username, role, created_at FROM users WHERE id = ?";
        try (Connection connection = connectionProvider.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    return Optional.of(mapUserSummary(resultSet));
                }
            }
        }
        return Optional.empty();
    }

    private int bindSearchFilters(
            PreparedStatement statement,
            String query,
            RoleFilter roleFilter,
            int firstIndex) throws SQLException {
        int index = firstIndex;
        if (query != null && !query.isBlank()) {
            statement.setString(index++, "%" + escapeLike(query.trim().toLowerCase()) + "%");
        }
        if (roleFilter != RoleFilter.ALL) {
            statement.setString(index++, roleFilter.name());
        }
        return index;
    }

    private String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private UserSummary mapUserSummary(ResultSet resultSet) throws SQLException {
        Timestamp createdAt = resultSet.getTimestamp("created_at");
        return new UserSummary(
                resultSet.getLong("id"),
                resultSet.getString("username"),
                resultSet.getString("role"),
                createdAt == null ? null : createdAt.toLocalDateTime());
    }

    private User insertUser(Connection connection, User user) throws SQLException {
        String sql = "INSERT INTO users (username, password_hash, role) VALUES (?, ?, ?)";

        try (PreparedStatement statement = connection.prepareStatement(
                sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, user.getUsername());
            statement.setString(2, user.getPasswordHash());
            statement.setString(3, user.getRole());
            statement.executeUpdate();

            try (ResultSet generatedKeys = statement.getGeneratedKeys()) {
                if (generatedKeys.next()) {
                    user.setId(generatedKeys.getLong(1));
                } else {
                    throw new SQLException("Inserting the user did not return a generated ID.");
                }
            }
        }

        try (PreparedStatement createdAtStatement =
                     connection.prepareStatement("SELECT created_at FROM users WHERE id = ?")) {
            createdAtStatement.setLong(1, user.getId());
            try (ResultSet resultSet = createdAtStatement.executeQuery()) {
                if (resultSet.next()) {
                    user.setCreatedAt(resultSet.getTimestamp("created_at"));
                }
            }
        }

        return user;
    }

    private User mapUser(ResultSet resultSet) throws SQLException {
        return new User(
                resultSet.getLong("id"),
                resultSet.getString("username"),
                resultSet.getString("password_hash"),
                resultSet.getString("role"),
                resultSet.getTimestamp("created_at"));
    }

    @FunctionalInterface
    interface ConnectionProvider {
        Connection getConnection() throws SQLException;
    }

    public enum RoleFilter {
        ALL,
        ADMIN,
        USER
    }

    public record UserPageResult(List<UserSummary> users, long totalItems) {
    }
}
