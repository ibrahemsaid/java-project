package com.inventory.service;

import com.inventory.dao.CategoryDao;
import com.inventory.dao.PageResult;
import com.inventory.dao.ProductDao;
import com.inventory.dao.ProductSearchCriteria;
import com.inventory.dao.StockMovementDao;
import com.inventory.controller.AuthenticatedSession;
import com.inventory.model.Product;
import com.inventory.util.DatabaseConnection;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

public class ProductService {
    private static final Logger LOGGER = Logger.getLogger(ProductService.class.getName());
    private static final int DUPLICATE_KEY_ERROR_CODE = 1062;
    private static final int REFERENCED_ROW_ERROR_CODE = 1451;

    private final ProductDao productDao;
    private final CategoryDao categoryDao;
    private final StockMovementService stockMovementService;
    private final ConnectionProvider connectionProvider;

    public ProductService(ProductDao productDao, CategoryDao categoryDao) {
        this(productDao, categoryDao, new StockMovementDao());
    }

    public ProductService(
            ProductDao productDao,
            CategoryDao categoryDao,
            StockMovementDao stockMovementDao) {
        this(productDao, categoryDao, stockMovementDao,
                DatabaseConnection::getConnection);
    }

    public ProductService(
            ProductDao productDao,
            CategoryDao categoryDao,
            StockMovementDao stockMovementDao,
            ConnectionProvider connectionProvider) {
        this.productDao = Objects.requireNonNull(productDao);
        this.categoryDao = Objects.requireNonNull(categoryDao);
        this.stockMovementService = new StockMovementService(
                this.productDao, Objects.requireNonNull(stockMovementDao));
        this.connectionProvider = Objects.requireNonNull(connectionProvider);
    }

    public List<Product> getAllProducts() throws SQLException {
        return productDao.findAll();
    }

    public Optional<Product> getProductById(long id) throws SQLException {
        return productDao.findById(id);
    }

    public Optional<Product> getProductByCode(String code) throws SQLException {
        return productDao.findByCode(code);
    }

    public List<Product> getProductsByCategoryId(long categoryId) throws SQLException {
        return productDao.findByCategoryId(categoryId);
    }

    public PageResult getProductsPage(
            ProductSearchCriteria criteria, int page, int pageSize) throws SQLException {
        if (page < 1) {
            throw new IllegalArgumentException("Page number must be at least 1.");
        }
        if (pageSize < 1) {
            throw new IllegalArgumentException("Page size must be positive.");
        }
        return productDao.findPage(criteria, page, pageSize);
    }

    public Product createProduct(Product product) throws SQLException {
        throw new SecurityException(
                "Authenticated product creation is required.");
    }

    public Product createProduct(
            AuthenticatedSession session,
            Product product) throws SQLException {
        requireAdmin(session);
        if (product == null) {
            throw new IllegalArgumentException("Product must not be null.");
        }
        validateProductFields(product);
        normalizeProductFields(product);
        ensureCategoryExists(product.getCategoryId());
        ensureCodeIsAvailable(product.getCode(), 0);
        Connection connection = null;
        boolean originalAutoCommit = true;
        boolean autoCommitRead = false;
        boolean rollbackSucceeded = true;
        boolean transactionCommitted = false;
        Throwable transactionFailure = null;
        long originalProductId = product.getId();
        try {
            connection = connectionProvider.getConnection();
            originalAutoCommit = connection.getAutoCommit();
            autoCommitRead = true;
            connection.setAutoCommit(false);
            Product saved = productDao.save(product, connection);
            if (saved.getQuantity() > 0) {
                stockMovementService.recordInitialReceipt(
                        session, saved.getId(), saved.getQuantity(), connection);
            }
            connection.commit();
            transactionCommitted = true;
            return saved;
        } catch (SQLException exception) {
            rollbackSucceeded = rollback(connection, exception);
            product.setId(originalProductId);
            if (hasErrorCode(exception, DUPLICATE_KEY_ERROR_CODE)) {
                IllegalArgumentException duplicate =
                        duplicateCodeException(product.getCode(), exception);
                transactionFailure = duplicate;
                throw duplicate;
            }
            transactionFailure = exception;
            throw exception;
        } catch (RuntimeException | Error exception) {
            rollbackSucceeded = rollback(connection, exception);
            product.setId(originalProductId);
            transactionFailure = exception;
            throw exception;
        } finally {
            if (connection != null) {
                Throwable cleanupFailure = null;
                if (autoCommitRead && rollbackSucceeded) {
                    try {
                        connection.setAutoCommit(originalAutoCommit);
                    } catch (SQLException | RuntimeException | Error restoreException) {
                        if (transactionFailure != null) {
                            if (restoreException != transactionFailure) {
                                transactionFailure.addSuppressed(restoreException);
                            }
                        } else {
                            cleanupFailure = restoreException;
                        }
                    }
                }
                try {
                    connection.close();
                } catch (SQLException | RuntimeException | Error closeException) {
                    if (transactionFailure != null) {
                        if (closeException != transactionFailure) {
                            transactionFailure.addSuppressed(closeException);
                        }
                    } else if (cleanupFailure != null) {
                        if (closeException != cleanupFailure) {
                            cleanupFailure.addSuppressed(closeException);
                        }
                    } else {
                        cleanupFailure = closeException;
                    }
                }
                if (transactionFailure == null && cleanupFailure != null) {
                    if (transactionCommitted) {
                        LOGGER.log(
                                Level.SEVERE,
                                "Product creation was committed, but connection cleanup failed.",
                                cleanupFailure);
                    } else if (cleanupFailure instanceof SQLException sqlException) {
                        throw sqlException;
                    } else if (cleanupFailure instanceof RuntimeException runtimeException) {
                        throw runtimeException;
                    } else {
                        throw (Error) cleanupFailure;
                    }
                }
            }
        }
    }

    private boolean rollback(Connection connection, Throwable failure) {
        if (connection == null) {
            return true;
        }
        try {
            connection.rollback();
        } catch (SQLException | RuntimeException | Error rollbackException) {
            if (rollbackException != failure) {
                failure.addSuppressed(rollbackException);
            }
            return false;
        }
        return true;
    }

    public boolean updateProduct(Product product) throws SQLException {
        throw new SecurityException(
                "Authenticated product update is required.");
    }

    public boolean updateProduct(AuthenticatedSession session, Product product)
            throws SQLException {
        requireAdmin(session);
        if (product == null) {
            throw new IllegalArgumentException("Product must not be null.");
        }
        if (product.getId() <= 0) {
            throw new IllegalArgumentException("Product ID must be positive.");
        }
        Optional<Product> existing = productDao.findById(product.getId());
        if (existing.isEmpty()) {
            throw new IllegalStateException(
                    "Product with ID " + product.getId() + " does not exist.");
        }
        if (product.getQuantity() != existing.get().getQuantity()) {
            throw new IllegalArgumentException(
                    "Product quantity cannot be changed through product updates. "
                            + "Use the stock movement workflow "
                            + "(StockMovementService.adjustStock) instead.");
        }

        validateProductFields(product);
        ensureCategoryExists(product.getCategoryId());
        ensureCodeIsAvailable(product.getCode(), product.getId());
        normalizeProductFields(product);

        // Quantity is stock-owned state and cannot be changed in the product edit screen.
        product.setQuantity(existing.get().getQuantity());
        return productDao.update(product);
    }

    public boolean deleteProduct(long id) throws SQLException {
        throw new SecurityException(
                "Authenticated product deletion is required.");
    }

    public boolean deleteProduct(AuthenticatedSession session, long id) throws SQLException {
        requireAdmin(session);
        if (id <= 0) {
            throw new IllegalArgumentException("Product ID must be positive.");
        }
        if (productDao.findById(id).isEmpty()) {
            throw new IllegalStateException("Product with ID " + id + " does not exist.");
        }
        try {
            if (!productDao.deleteById(id)) {
                throw new IllegalStateException("Product with ID " + id + " does not exist.");
            }
            return true;
        } catch (SQLException exception) {
            if (hasErrorCode(exception, REFERENCED_ROW_ERROR_CODE)) {
                throw new ProductInUseException(
                        "This product has sales or stock movement history and cannot be deleted.",
                        exception);
            }
            throw exception;
        }
    }

    private void validateProductFields(Product product) {
        if (product.getName() == null || product.getName().isBlank()) {
            throw new IllegalArgumentException("Product name must not be blank.");
        }
        if (product.getCode() == null || product.getCode().isBlank()) {
            throw new IllegalArgumentException("Product code must not be blank.");
        }
        if (product.getCategoryId() <= 0) {
            throw new IllegalArgumentException("Category ID must be positive.");
        }
        validatePrice(product.getPurchasePrice(), "Purchase price");
        validatePrice(product.getSellingPrice(), "Selling price");
        if (product.getQuantity() < 0) {
            throw new IllegalArgumentException("Product quantity must not be negative.");
        }
        if (product.getMinimumStock() < 0) {
            throw new IllegalArgumentException("Minimum stock must not be negative.");
        }
    }

    private void validatePrice(BigDecimal price, String fieldName) {
        if (price == null || price.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException(fieldName + " must not be null or negative.");
        }
    }

    private void ensureCategoryExists(long categoryId) throws SQLException {
        if (categoryDao.findById(categoryId).isEmpty()) {
            throw new IllegalArgumentException(
                    "Category with ID " + categoryId + " does not exist.");
        }
    }

    private void ensureCodeIsAvailable(String code, long currentProductId)
            throws SQLException {
        Optional<Product> existingProduct = productDao.findByCode(code);
        if (existingProduct.isPresent()
                && existingProduct.get().getId() != currentProductId) {
            throw duplicateCodeException(code, null);
        }
    }

    private void normalizeProductFields(Product product) {
        product.setName(product.getName().trim());
        product.setCode(product.getCode().trim());
    }

    private void requireAdmin(AuthenticatedSession session) {
        Objects.requireNonNull(session, "Authenticated session must not be null.");
        if (!session.isAdmin()) {
            throw new SecurityException("Only Admin users can manage products.");
        }
    }

    private IllegalArgumentException duplicateCodeException(String code, SQLException cause) {
        return new IllegalArgumentException(
                "A product with code '" + code + "' already exists.", cause);
    }

    private boolean hasErrorCode(SQLException exception, int errorCode) {
        for (SQLException current = exception;
             current != null;
             current = current.getNextException()) {
            if (current.getErrorCode() == errorCode) {
                return true;
            }
        }
        return false;
    }

    @FunctionalInterface
    public interface ConnectionProvider {
        Connection getConnection() throws SQLException;
    }

    public static final class ProductInUseException extends IllegalStateException {
        public ProductInUseException(String message, SQLException cause) {
            super(message, cause);
        }
    }
}
