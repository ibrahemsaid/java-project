package com.inventory.service;

import com.inventory.controller.AuthenticatedSession;
import com.inventory.dao.ProductDao;
import com.inventory.dao.StockMovementDao;
import com.inventory.model.Product;
import com.inventory.model.StockMovement;
import com.inventory.model.StockMovementReportRow;
import com.inventory.model.StockMovementType;
import com.inventory.util.DatabaseConnection;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

public class StockMovementService {
    private static final Logger LOGGER =
            Logger.getLogger(StockMovementService.class.getName());
    private static final HistoryReadPermit HISTORY_READ_PERMIT =
            new HistoryReadPermit();
    private static final WritePermit WRITE_PERMIT = new WritePermit();

    private final ProductDao productDao;
    private final StockMovementDao stockMovementDao;
    private final ConnectionProvider connectionProvider;

    public StockMovementService(ProductDao productDao, StockMovementDao stockMovementDao) {
        this(productDao, stockMovementDao, DatabaseConnection::getConnection);
    }

    StockMovementService(
            ProductDao productDao,
            StockMovementDao stockMovementDao,
            ConnectionProvider connectionProvider) {
        this.productDao = Objects.requireNonNull(productDao);
        this.stockMovementDao = Objects.requireNonNull(stockMovementDao);
        this.connectionProvider = Objects.requireNonNull(connectionProvider);
    }

    public List<StockMovement> getAllMovements(AuthenticatedSession session)
            throws SQLException {
        requireAdmin(session);
        return stockMovementDao.findAll(HISTORY_READ_PERMIT);
    }

    public List<StockMovement> getMovementsByProductId(
            AuthenticatedSession session,
            long productId)
            throws SQLException {
        requireAdmin(session);
        if (productId <= 0) {
            throw new IllegalArgumentException("Product ID must be positive.");
        }
        return stockMovementDao.findByProductId(productId, HISTORY_READ_PERMIT);
    }

    public List<StockMovement> getMovementsBySaleId(
            AuthenticatedSession session,
            long saleId) throws SQLException {
        requireAdmin(session);
        if (saleId <= 0) {
            throw new IllegalArgumentException("Sale ID must be positive.");
        }
        return stockMovementDao.findBySaleId(saleId, HISTORY_READ_PERMIT);
    }

    public List<StockMovementReportRow> getStockMovementReport(
            AuthenticatedSession session,
            LocalDate startDate,
            LocalDate endDate) throws SQLException {
        requireAdmin(session);
        if (startDate == null || endDate == null) {
            throw new IllegalArgumentException("Start and end dates are required.");
        }
        if (startDate.isAfter(endDate)) {
            throw new IllegalArgumentException(
                    "Start date must not be after end date.");
        }

        LocalDateTime startInclusive = startDate.atStartOfDay();
        LocalDateTime endExclusive;
        try {
            endExclusive = endDate.plusDays(1).atStartOfDay();
        } catch (DateTimeException exception) {
            throw new IllegalArgumentException(
                    "End date is outside the supported range.", exception);
        }
        return stockMovementDao.findReportRows(
                HISTORY_READ_PERMIT, startInclusive, endExclusive);
    }

    StockMovement recordInitialReceipt(
            AuthenticatedSession session,
            long productId,
            int quantity,
            Connection connection) throws SQLException {
        requireAdmin(session);
        if (productId <= 0) {
            throw new IllegalArgumentException("Product ID must be positive.");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("Initial stock quantity must be positive.");
        }
        Objects.requireNonNull(connection, "Connection must not be null.");

        StockMovement movement = new StockMovement(
                productId,
                session.getUserId(),
                StockMovementType.RECEIPT,
                quantity,
                0,
                quantity,
                "Opening stock on product creation",
                null);
        return stockMovementDao.save(movement, connection, WRITE_PERMIT);
    }

    StockMovement recordSaleMovement(
            AuthenticatedSession session,
            long saleId,
            long productId,
            int quantity,
            int quantityBefore,
            int quantityAfter,
            Connection connection) throws SQLException {
        long userId = requireValidSession(session);
        if (saleId <= 0) {
            throw new IllegalArgumentException("Sale ID must be positive.");
        }
        if (productId <= 0) {
            throw new IllegalArgumentException("Product ID must be positive.");
        }
        if (quantity <= 0
                || quantityBefore < quantity
                || quantityAfter != quantityBefore - quantity) {
            throw new IllegalArgumentException("Sale stock quantities are inconsistent.");
        }
        Objects.requireNonNull(connection, "Connection must not be null.");

        StockMovement movement = new StockMovement(
                productId,
                userId,
                StockMovementType.SALE,
                -quantity,
                quantityBefore,
                quantityAfter,
                "Sale " + saleId,
                saleId);
        return stockMovementDao.save(movement, connection, WRITE_PERMIT);
    }

    public StockMovement adjustStock(
            AuthenticatedSession session,
            long productId,
            int quantityChange,
            String reason) throws SQLException {
        requireAdmin(session);
        if (productId <= 0) {
            throw new IllegalArgumentException("Product ID must be positive.");
        }
        if (quantityChange == 0) {
            throw new IllegalArgumentException("Quantity change must not be zero.");
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Reason must not be blank.");
        }

        String normalizedReason = reason.trim();
        if (normalizedReason.length() > 255) {
            throw new IllegalArgumentException("Reason must not exceed 255 characters.");
        }

        boolean committed = false;
        StockMovement committedMovement = null;
        try {
            try (Connection connection = connectionProvider.open()) {
                boolean originalAutoCommit = connection.getAutoCommit();
                boolean restoreAutoCommit = true;
                Throwable transactionFailure = null;

                try {
                    connection.setAutoCommit(false);

                    Optional<Product> lockedProduct =
                            productDao.findByIdForUpdate(productId, connection);
                    if (lockedProduct.isEmpty()) {
                        throw new IllegalArgumentException(
                                "Product with ID " + productId + " does not exist.");
                    }

                    int quantityBefore = lockedProduct.get().getQuantity();
                    long quantityAfterLong = (long) quantityBefore + quantityChange;
                    if (quantityAfterLong < 0 || quantityAfterLong > Integer.MAX_VALUE) {
                        throw new IllegalArgumentException(
                                "Stock quantity after adjustment is outside the supported range.");
                    }
                    int quantityAfter = (int) quantityAfterLong;

                    int updatedRows =
                            productDao.changeStockQuantity(productId, quantityChange, connection);
                    if (updatedRows != 1) {
                        throw new IllegalStateException(
                                "The product stock quantity could not be updated.");
                    }

                    StockMovement movement = new StockMovement(
                            productId,
                            session.getUserId(),
                            StockMovementType.ADJUSTMENT,
                            quantityChange,
                            quantityBefore,
                            quantityAfter,
                            normalizedReason,
                            null);
                    StockMovement savedMovement =
                            stockMovementDao.save(movement, connection, WRITE_PERMIT);
                    connection.commit();
                    committedMovement = savedMovement;
                    committed = true;
                    return savedMovement;
                } catch (SQLException | RuntimeException | Error exception) {
                    transactionFailure = exception;
                    try {
                        connection.rollback();
                    } catch (SQLException | RuntimeException | Error rollbackException) {
                        restoreAutoCommit = false;
                        if (rollbackException != exception) {
                            exception.addSuppressed(rollbackException);
                        }
                    }
                    throw exception;
                } finally {
                    if (restoreAutoCommit) {
                        try {
                            connection.setAutoCommit(originalAutoCommit);
                        } catch (SQLException | RuntimeException | Error restoreException) {
                            if (transactionFailure != null) {
                                if (restoreException != transactionFailure) {
                                    transactionFailure.addSuppressed(restoreException);
                                }
                            } else {
                                throw restoreException;
                            }
                        }
                    }
                }
            }
        } catch (SQLException | RuntimeException | Error cleanupException) {
            if (committed) {
                LOGGER.log(
                        Level.SEVERE,
                        "Stock adjustment for product " + productId
                                + " was committed, but connection cleanup failed.",
                        cleanupException);
                return committedMovement;
            }
            throw cleanupException;
        }
    }

    private void requireAdmin(AuthenticatedSession session) {
        requireValidSession(session);
        if (!session.isAdmin()) {
            throw new SecurityException(
                    "Only Admin users can view or adjust stock movements.");
        }
    }

    private long requireValidSession(AuthenticatedSession session) {
        Objects.requireNonNull(session, "Authenticated session must not be null.");
        if (session.getUserId() <= 0
                || session.getUsername() == null
                || session.getUsername().isBlank()
                || (!"ADMIN".equals(session.getRole())
                        && !"USER".equals(session.getRole()))) {
            throw new SecurityException("The authenticated session is invalid.");
        }
        return session.getUserId();
    }

    @FunctionalInterface
    interface ConnectionProvider {
        Connection open() throws SQLException;
    }

    public static final class HistoryReadPermit {
        private HistoryReadPermit() {
        }
    }

    public static final class WritePermit {
        private WritePermit() {
        }
    }
}
