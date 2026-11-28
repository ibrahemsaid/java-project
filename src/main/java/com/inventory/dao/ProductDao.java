package com.inventory.dao;

import com.inventory.model.Product;
import com.inventory.model.StockStatus;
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

public class ProductDao {
    private static final String SELECT_COLUMNS = """
            SELECT p.id, p.name, p.code, p.category_id, p.purchase_price,
                   p.selling_price, p.quantity, p.minimum_stock, c.name AS category_name
            FROM products p
            LEFT JOIN categories c ON c.id = p.category_id
            """;

    public List<Product> findAll() throws SQLException {
        String sql = SELECT_COLUMNS + " ORDER BY p.id";
        List<Product> products = new ArrayList<>();

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                products.add(mapProduct(resultSet));
            }
        }

        return products;
    }

    public Optional<Product> findById(long id) throws SQLException {
        String sql = SELECT_COLUMNS + " WHERE p.id = ?";

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);

            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    return Optional.of(mapProduct(resultSet));
                }
            }
        }

        return Optional.empty();
    }

    public Optional<Product> findByIdForUpdate(long id, Connection connection)
            throws SQLException {
        if (id <= 0) {
            throw new IllegalArgumentException("Product ID must be positive.");
        }
        Objects.requireNonNull(connection, "Connection must not be null.");
        String sql = SELECT_COLUMNS + " WHERE p.id = ? FOR UPDATE";

        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);

            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    return Optional.of(mapProduct(resultSet));
                }
            }
        }

        return Optional.empty();
    }

    public Optional<Product> findById(long id, Connection connection) throws SQLException {
        if (id <= 0) {
            throw new IllegalArgumentException("Product ID must be positive.");
        }
        Objects.requireNonNull(connection, "Connection must not be null.");
        String sql = SELECT_COLUMNS + " WHERE p.id = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next()
                        ? Optional.of(mapProduct(resultSet))
                        : Optional.empty();
            }
        }
    }

    public Optional<Product> findByCode(String code) throws SQLException {
        String sql = SELECT_COLUMNS + " WHERE p.code = ?";

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, code);

            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    return Optional.of(mapProduct(resultSet));
                }
            }
        }

        return Optional.empty();
    }

    public List<Product> findByCategoryId(long categoryId) throws SQLException {
        String sql = SELECT_COLUMNS + " WHERE p.category_id = ? ORDER BY p.id";
        List<Product> products = new ArrayList<>();

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, categoryId);

            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    products.add(mapProduct(resultSet));
                }
            }
        }

        return products;
    }

    public Product save(Product product) throws SQLException {
        try (Connection connection = DatabaseConnection.getConnection()) {
            return save(product, connection);
        }
    }

    public Product save(Product product, Connection connection) throws SQLException {
        Objects.requireNonNull(product, "Product must not be null.");
        Objects.requireNonNull(connection, "Connection must not be null.");
        String sql = """
                INSERT INTO products (
                    name, code, category_id, purchase_price, selling_price, quantity, minimum_stock
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """;

        try (PreparedStatement statement = connection.prepareStatement(
                sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, product.getName());
            statement.setString(2, product.getCode());
            statement.setLong(3, product.getCategoryId());
            statement.setBigDecimal(4, product.getPurchasePrice());
            statement.setBigDecimal(5, product.getSellingPrice());
            statement.setInt(6, product.getQuantity());
            statement.setInt(7, product.getMinimumStock());
            statement.executeUpdate();

            try (ResultSet generatedKeys = statement.getGeneratedKeys()) {
                if (generatedKeys.next()) {
                    product.setId(generatedKeys.getLong(1));
                    return product;
                }
            }
        }

        throw new SQLException("Inserting the product did not return a generated ID.");
    }

    public int changeStockQuantity(
            long productId,
            int quantityChange,
            Connection connection) throws SQLException {
        if (productId <= 0) {
            throw new IllegalArgumentException("Product ID must be positive.");
        }
        if (quantityChange == 0) {
            throw new IllegalArgumentException("Quantity change must not be zero.");
        }
        Objects.requireNonNull(connection, "Connection must not be null.");

        String sql = """
                UPDATE products
                SET quantity = quantity + ?
                WHERE id = ? AND quantity + ? >= 0
                """;

        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, quantityChange);
            statement.setLong(2, productId);
            statement.setInt(3, quantityChange);
            return statement.executeUpdate();
        }
    }

    public boolean update(Product product) throws SQLException {
        try (Connection connection = DatabaseConnection.getConnection()) {
            return update(product, connection);
        }
    }

    public boolean update(Product product, Connection connection) throws SQLException {
        Objects.requireNonNull(product, "Product must not be null.");
        Objects.requireNonNull(connection, "Connection must not be null.");
        String sql = """
                UPDATE products
                SET name = ?, code = ?, category_id = ?, purchase_price = ?,
                    selling_price = ?, minimum_stock = ?
                WHERE id = ?
                """;

        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, product.getName());
            statement.setString(2, product.getCode());
            statement.setLong(3, product.getCategoryId());
            statement.setBigDecimal(4, product.getPurchasePrice());
            statement.setBigDecimal(5, product.getSellingPrice());
            statement.setInt(6, product.getMinimumStock());
            statement.setLong(7, product.getId());
            return statement.executeUpdate() > 0;
        }
    }

    public boolean decreaseStock(long productId, int quantity, Connection connection)
            throws SQLException {
        if (productId <= 0) {
            throw new IllegalArgumentException("Product ID must be positive.");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("Stock deduction quantity must be positive.");
        }
        Objects.requireNonNull(connection, "Connection must not be null.");
        String sql = """
                UPDATE products
                SET quantity = quantity - ?
                WHERE id = ? AND quantity >= ?
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, quantity);
            statement.setLong(2, productId);
            statement.setInt(3, quantity);
            return statement.executeUpdate() > 0;
        }
    }

    public PageResult findPage(
            ProductSearchCriteria criteria, int page, int pageSize) throws SQLException {
        Objects.requireNonNull(criteria, "Product search criteria must not be null.");
        if (page < 1) {
            throw new IllegalArgumentException("Page number must be at least 1.");
        }
        if (pageSize <= 0) {
            throw new IllegalArgumentException("Page size must be positive.");
        }
        try (Connection connection = DatabaseConnection.getConnection()) {
            long totalItems = count(criteria, connection);
            if (totalItems == 0) {
                return new PageResult(List.of(), 0);
            }
            long offset;
            try {
                offset = Math.multiplyExact((long) page - 1L, (long) pageSize);
            } catch (ArithmeticException exception) {
                throw new IllegalArgumentException(
                        "Pagination offset exceeds the supported range.", exception);
            }
            String sql = SELECT_COLUMNS + " " + filterWhere(criteria)
                    + " ORDER BY p.name, p.id LIMIT ? OFFSET ?";
            List<Product> products = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                int index = bindFilters(statement, criteria, 1);
                statement.setLong(index++, pageSize);
                statement.setLong(index, offset);
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        products.add(mapProduct(resultSet));
                    }
                }
            }
            return new PageResult(products, totalItems);
        }
    }

    public long count(ProductSearchCriteria criteria) throws SQLException {
        try (Connection connection = DatabaseConnection.getConnection()) {
            return count(criteria, connection);
        }
    }

    private long count(ProductSearchCriteria criteria, Connection connection)
            throws SQLException {
        String sql = "SELECT COUNT(*) FROM products p "
                + filterWhere(criteria);
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bindFilters(statement, criteria, 1);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getLong(1) : 0;
            }
        }
    }

    private String filterWhere(ProductSearchCriteria criteria) {
        StringBuilder where = new StringBuilder("WHERE 1 = 1");
        if (criteria.searchText() != null && !criteria.searchText().isBlank()) {
            where.append(" AND (p.name LIKE ? ESCAPE '\\\\' OR p.code LIKE ? ESCAPE '\\\\')");
        }
        if (criteria.categoryId() != null && criteria.categoryId() > 0) {
            where.append(" AND p.category_id = ?");
        }
        if (criteria.stockStatus() == StockStatus.OUT_OF_STOCK) {
            where.append(" AND p.quantity = 0");
        } else if (criteria.stockStatus() == StockStatus.LOW_STOCK) {
            where.append(" AND p.quantity > 0 AND p.quantity <= p.minimum_stock");
        } else if (criteria.stockStatus() == StockStatus.IN_STOCK) {
            where.append(" AND p.quantity > p.minimum_stock");
        }
        return where.toString();
    }

    private int bindFilters(
            PreparedStatement statement,
            ProductSearchCriteria criteria,
            int firstIndex) throws SQLException {
        int index = firstIndex;
        if (criteria.searchText() != null && !criteria.searchText().isBlank()) {
            String pattern = "%" + escapeLike(criteria.searchText()) + "%";
            statement.setString(index++, pattern);
            statement.setString(index++, pattern);
        }
        if (criteria.categoryId() != null && criteria.categoryId() > 0) {
            statement.setLong(index++, criteria.categoryId());
        }
        return index;
    }

    private String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    public boolean deleteById(long id) throws SQLException {
        String sql = "DELETE FROM products WHERE id = ?";

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);
            return statement.executeUpdate() > 0;
        }
    }

    private Product mapProduct(ResultSet resultSet) throws SQLException {
        Product product = new Product(
                resultSet.getLong("id"),
                resultSet.getString("name"),
                resultSet.getString("code"),
                resultSet.getLong("category_id"),
                resultSet.getBigDecimal("purchase_price"),
                resultSet.getBigDecimal("selling_price"),
                resultSet.getInt("quantity"),
                resultSet.getInt("minimum_stock"));
        product.setCategoryName(resultSet.getString("category_name"));
        return product;
    }
}
