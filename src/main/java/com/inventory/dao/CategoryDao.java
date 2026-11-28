package com.inventory.dao;

import com.inventory.model.Category;
import com.inventory.util.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public class CategoryDao {
    private static final String SELECT_COLUMNS = "SELECT id, name FROM categories";
    private final ConnectionProvider connectionProvider;

    public CategoryDao() {
        this(DatabaseConnection::getConnection);
    }

    CategoryDao(ConnectionProvider connectionProvider) {
        this.connectionProvider = Objects.requireNonNull(connectionProvider);
    }

    public List<Category> findAll() throws SQLException {
        String sql = SELECT_COLUMNS + " ORDER BY id";
        List<Category> categories = new ArrayList<>();

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                categories.add(mapCategory(resultSet));
            }
        }

        return categories;
    }

    public CategoryPageResult findPage(String query, int page, int pageSize)
            throws SQLException {
        return findPage(query, page, pageSize, null, null);
    }

    public CategoryPageResult findPage(
            String query,
            int page,
            int pageSize,
            SortField sortField,
            SortDirection sortDirection) throws SQLException {
        if (page < 1) {
            throw new IllegalArgumentException("Page number must be at least 1.");
        }
        if (pageSize <= 0) {
            throw new IllegalArgumentException("Page size must be positive.");
        }
        if ((sortField == null) != (sortDirection == null)) {
            throw new IllegalArgumentException(
                    "Sort field and sort direction must be provided together.");
        }

        Search search = Search.from(query);
        if (search.unrepresentableId()) {
            return new CategoryPageResult(List.of(), 0);
        }

        try (Connection connection = connectionProvider.getConnection()) {
            String where = search.whereClause();
            long totalItems;
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT COUNT(*) FROM categories" + where)) {
                search.bind(statement, 1);
                try (ResultSet resultSet = statement.executeQuery()) {
                    totalItems = resultSet.next() ? resultSet.getLong(1) : 0;
                }
            }

            if (totalItems == 0) {
                return new CategoryPageResult(List.of(), 0);
            }

            long offset;
            try {
                offset = Math.multiplyExact((long) page - 1L, (long) pageSize);
            } catch (ArithmeticException exception) {
                throw new IllegalArgumentException(
                        "Pagination offset exceeds the supported range.", exception);
            }

            String sql = SELECT_COLUMNS + where + orderBy(sortField, sortDirection)
                    + " LIMIT ? OFFSET ?";
            List<Category> categories = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                int index = search.bind(statement, 1);
                statement.setLong(index++, pageSize);
                statement.setLong(index, offset);
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        categories.add(mapCategory(resultSet));
                    }
                }
            }
            return new CategoryPageResult(categories, totalItems);
        }
    }

    public Optional<Category> findById(long id) throws SQLException {
        String sql = SELECT_COLUMNS + " WHERE id = ?";

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);

            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    return Optional.of(mapCategory(resultSet));
                }
            }
        }

        return Optional.empty();
    }

    public Optional<Category> findByName(String name) throws SQLException {
        String sql = SELECT_COLUMNS + " WHERE name = ?";

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, name);

            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    return Optional.of(mapCategory(resultSet));
                }
            }
        }

        return Optional.empty();
    }

    public Category save(Category category) throws SQLException {
        String sql = "INSERT INTO categories (name) VALUES (?)";

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, category.getName());
            statement.executeUpdate();

            try (ResultSet generatedKeys = statement.getGeneratedKeys()) {
                if (generatedKeys.next()) {
                    category.setId(generatedKeys.getLong(1));
                    return category;
                }
            }
        }

        throw new SQLException("Inserting the category did not return a generated ID.");
    }

    public boolean update(Category category) throws SQLException {
        String sql = "UPDATE categories SET name = ? WHERE id = ?";

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, category.getName());
            statement.setLong(2, category.getId());
            return statement.executeUpdate() > 0;
        }
    }

    public boolean deleteById(long id) throws SQLException {
        String sql = "DELETE FROM categories WHERE id = ?";

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);
            return statement.executeUpdate() > 0;
        }
    }

    private Category mapCategory(ResultSet resultSet) throws SQLException {
        return new Category(resultSet.getLong("id"), resultSet.getString("name"));
    }

    private String orderBy(SortField sortField, SortDirection sortDirection) {
        if (sortField == null) {
            return " ORDER BY id";
        }
        String column = switch (sortField) {
            case ID -> "id";
            case NAME -> "name";
        };
        String direction = switch (sortDirection) {
            case ASC -> "ASC";
            case DESC -> "DESC";
        };
        return " ORDER BY " + column + " " + direction
                + (sortField == SortField.NAME ? ", id ASC" : "");
    }

    public enum SortField {
        ID,
        NAME
    }

    public enum SortDirection {
        ASC,
        DESC
    }

    @FunctionalInterface
    interface ConnectionProvider {
        Connection getConnection() throws SQLException;
    }

    private record Search(Long categoryId, String namePattern, boolean unrepresentableId) {
        private static Search from(String query) {
            String value = query == null ? "" : query.strip();
            if (value.isEmpty()) {
                return new Search(null, null, false);
            }
            if (value.chars().allMatch(character -> character >= '0' && character <= '9')) {
                try {
                    return new Search(Long.parseLong(value), null, false);
                } catch (NumberFormatException exception) {
                    return new Search(null, null, true);
                }
            }
            String escaped = value.replace("!", "!!")
                    .replace("%", "!%")
                    .replace("_", "!_");
            return new Search(null, "%" + escaped + "%", false);
        }

        private String whereClause() {
            if (categoryId != null) {
                return " WHERE id = ?";
            }
            if (namePattern != null) {
                return " WHERE name COLLATE utf8mb4_0900_ai_ci LIKE ? ESCAPE '!'";
            }
            return "";
        }

        private int bind(PreparedStatement statement, int index) throws SQLException {
            if (categoryId != null) {
                statement.setLong(index++, categoryId);
            } else if (namePattern != null) {
                statement.setString(index++, namePattern);
            }
            return index;
        }
    }
}
