package com.inventory.service;

import com.inventory.controller.AuthenticatedSession;
import com.inventory.dao.ProductDao;
import com.inventory.dao.StockMovementDao;
import com.inventory.service.StockMovementService.HistoryReadPermit;
import com.inventory.model.Product;
import com.inventory.model.StockMovement;
import com.inventory.model.StockMovementReportRow;
import com.inventory.model.StockMovementType;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.lang.reflect.Field;
import java.lang.reflect.Constructor;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class StockMovementServiceTest {
    private static final AuthenticatedSession ADMIN =
            authenticatedSession(20, "admin", "ADMIN");
    private static final AuthenticatedSession USER =
            authenticatedSession(21, "cashier", "USER");

    @Test
    void adjustmentAndReadAuthorizationIsEnforcedBeforeDatabaseAccess() {
        AtomicInteger openCalls = new AtomicInteger();
        AtomicInteger productDaoCalls = new AtomicInteger();
        AtomicInteger movementDaoCalls = new AtomicInteger();

        ProductDao productDao = new ProductDao() {
            @Override
            public Optional<Product> findByIdForUpdate(long id, Connection connection) {
                productDaoCalls.incrementAndGet();
                return Optional.empty();
            }

            @Override
            public int changeStockQuantity(
                    long productId, int quantityChange, Connection connection) {
                productDaoCalls.incrementAndGet();
                return 0;
            }
        };
        StockMovementDao movementDao = new StockMovementDao() {
            @Override
            public List<StockMovement> findAll(HistoryReadPermit permit) {
                movementDaoCalls.incrementAndGet();
                return List.of();
            }

            @Override
            public List<StockMovement> findByProductId(
                    long productId, HistoryReadPermit permit) {
                movementDaoCalls.incrementAndGet();
                return List.of();
            }

            @Override
            public StockMovement save(
                    StockMovement movement,
                    Connection connection,
                    StockMovementService.WritePermit permit) {
                movementDaoCalls.incrementAndGet();
                return movement;
            }
        };
        StockMovementService service = new StockMovementService(
                productDao,
                movementDao,
                () -> {
                    openCalls.incrementAndGet();
                    throw new AssertionError("Authorization must run before connection access.");
                });

        assertThrows(
                NullPointerException.class,
                () -> service.adjustStock(null, 10, 2, "Inventory correction"));
        assertThrows(
                SecurityException.class,
                () -> service.adjustStock(USER, 10, 2, "Inventory correction"));
        assertThrows(
                SecurityException.class,
                () -> service.adjustStock(invalidSession(), 10, 2,
                        "Inventory correction"));

        assertThrows(
                NullPointerException.class,
                () -> service.getAllMovements(null));
        assertThrows(
                SecurityException.class,
                () -> service.getAllMovements(USER));
        assertThrows(
                SecurityException.class,
                () -> service.getAllMovements(invalidSession()));

        assertThrows(
                NullPointerException.class,
                () -> service.getMovementsByProductId(null, 10));
        assertThrows(
                SecurityException.class,
                () -> service.getMovementsByProductId(USER, 10));
        assertThrows(
                SecurityException.class,
                () -> service.getMovementsByProductId(invalidSession(), 10));

        assertEquals(0, openCalls.get());
        assertEquals(0, productDaoCalls.get());
        assertEquals(0, movementDaoCalls.get());
    }

    @Test
    void adminCanReadAllMovementsAndMovementsByProduct() throws SQLException {
        AtomicInteger findAllCalls = new AtomicInteger();
        AtomicInteger findByProductCalls = new AtomicInteger();
        StockMovement movement = new StockMovement(
                10, 20, StockMovementType.ADJUSTMENT,
                2, 5, 7, "Inventory correction", null);

        StockMovementService service = new StockMovementService(
                new ProductDao(),
                new StockMovementDao() {
                    @Override
                    public List<StockMovement> findAll(HistoryReadPermit permit) {
                        findAllCalls.incrementAndGet();
                        return List.of(movement);
                    }

                    @Override
                    public List<StockMovement> findByProductId(
                            long productId, HistoryReadPermit permit) {
                        assertEquals(10, productId);
                        findByProductCalls.incrementAndGet();
                        return List.of(movement);
                    }
                });

        assertEquals(List.of(movement), service.getAllMovements(ADMIN));
        assertEquals(List.of(movement), service.getMovementsByProductId(ADMIN, 10));
        assertEquals(1, findAllCalls.get());
        assertEquals(1, findByProductCalls.get());
    }

    @Test
    void stockMovementReportRequiresAdminAndUsesInclusiveEndDateBoundary()
            throws SQLException {
        LocalDate start = LocalDate.of(2026, 11, 1);
        LocalDate end = LocalDate.of(2026, 11, 28);
        AtomicInteger reportCalls = new AtomicInteger();
        StockMovementReportRow row = new StockMovementReportRow(
                55, 1, "Mouse", StockMovementType.SALE,
                -1, 2, 1, 20, "admin", "Sale 10", 10L,
                LocalDateTime.of(2026, 11, 28, 10, 0));
        StockMovementService service = new StockMovementService(
                new ProductDao(),
                new StockMovementDao() {
                    @Override
                    public List<StockMovementReportRow> findReportRows(
                            HistoryReadPermit permit,
                            LocalDateTime startInclusive,
                            LocalDateTime endExclusive) {
                        assertEquals(start.atStartOfDay(), startInclusive);
                        assertEquals(
                                LocalDate.of(2026, 11, 29).atStartOfDay(),
                                endExclusive);
                        reportCalls.incrementAndGet();
                        return List.of(row);
                    }
                });

        assertEquals(List.of(row), service.getStockMovementReport(ADMIN, start, end));
        assertThrows(NullPointerException.class,
                () -> service.getStockMovementReport(null, start, end));
        assertThrows(SecurityException.class,
                () -> service.getStockMovementReport(USER, start, end));
        assertThrows(SecurityException.class,
                () -> service.getStockMovementReport(invalidSession(), start, end));
        assertThrows(IllegalArgumentException.class,
                () -> service.getStockMovementReport(ADMIN, end, start));
        assertThrows(IllegalArgumentException.class,
                () -> service.getStockMovementReport(ADMIN, null, end));
        assertThrows(IllegalArgumentException.class,
                () -> service.getStockMovementReport(ADMIN, start, null));
        assertThrows(IllegalArgumentException.class,
                () -> service.getStockMovementReport(
                        ADMIN, LocalDate.MAX, LocalDate.MAX));
        assertEquals(1, reportCalls.get());
    }

    @Test
    void invalidProductIdIsRejectedBeforeMovementDaoAccess() {
        AtomicInteger movementDaoCalls = new AtomicInteger();
        StockMovementService service = new StockMovementService(
                new ProductDao(),
                new StockMovementDao() {
                    @Override
                    public List<StockMovement> findByProductId(
                            long productId, HistoryReadPermit permit) {
                        movementDaoCalls.incrementAndGet();
                        return List.of();
                    }
                });

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getMovementsByProductId(ADMIN, 0));
        assertEquals(0, movementDaoCalls.get());
    }

    @Test
    void adminAdjustmentUsesSessionUserId() throws SQLException {
        ConnectionFixture fixture = new ConnectionFixture(false, false);
        AtomicInteger savedUserId = new AtomicInteger();
        StockMovementService service = service(
                fixture,
                new StockMovementDao() {
                    @Override
                    public StockMovement save(
                            StockMovement movement,
                            Connection connection,
                            StockMovementService.WritePermit permit) {
                        savedUserId.set((int) movement.getUserId());
                        movement.setId(99);
                        return movement;
                    }
                });

        StockMovement movement = service.adjustStock(
                ADMIN, 10, 2, "Inventory correction");

        assertEquals(20, savedUserId.get());
        assertEquals(20, movement.getUserId());
        assertEquals(1, fixture.commitCalls.get());
    }

    @Test
    void receiptAndSaleWritesUseAuthenticatedActorAndSharedTransaction() throws SQLException {
        ConnectionFixture fixture = new ConnectionFixture(false, false);
        AtomicReference<StockMovement> receipt = new AtomicReference<>();
        AtomicReference<StockMovement> saleMovement = new AtomicReference<>();
        AtomicInteger saveCalls = new AtomicInteger();
        StockMovementService service = new StockMovementService(
                new ProductDao(),
                new StockMovementDao() {
                    @Override
                    public StockMovement save(
                            StockMovement movement,
                            Connection connection,
                            StockMovementService.WritePermit permit) {
                        assertSame(fixture.connection, connection);
                        assertTrue(permit != null);
                        saveCalls.incrementAndGet();
                        if (movement.getMovementType() == StockMovementType.RECEIPT) {
                            receipt.set(movement);
                        } else {
                            saleMovement.set(movement);
                        }
                        return movement;
                    }
                });

        assertThrows(SecurityException.class,
                () -> service.recordInitialReceipt(USER, 10, 5, fixture.connection));
        assertThrows(NullPointerException.class,
                () -> service.recordSaleMovement(
                        null, 30, 10, 2, 5, 3, fixture.connection));
        assertThrows(IllegalArgumentException.class,
                () -> service.recordSaleMovement(
                        USER, 30, 10, 2, 1, -1, fixture.connection));
        assertEquals(0, saveCalls.get());

        service.recordInitialReceipt(ADMIN, 10, 5, fixture.connection);
        service.recordSaleMovement(USER, 30, 10, 2, 5, 3, fixture.connection);

        assertEquals(2, saveCalls.get());
        assertEquals(20, receipt.get().getUserId());
        assertEquals(StockMovementType.RECEIPT, receipt.get().getMovementType());
        assertEquals(5, receipt.get().getQuantityChange());
        assertEquals(0, receipt.get().getQuantityBefore());
        assertEquals(5, receipt.get().getQuantityAfter());
        assertEquals(21, saleMovement.get().getUserId());
        assertEquals(StockMovementType.SALE, saleMovement.get().getMovementType());
        assertEquals(-2, saleMovement.get().getQuantityChange());
        assertEquals(5, saleMovement.get().getQuantityBefore());
        assertEquals(3, saleMovement.get().getQuantityAfter());
        assertEquals(Long.valueOf(30), saleMovement.get().getReferenceSaleId());
    }

    @Test
    void postCommitCleanupFailuresDoNotReportAdjustmentAsFailed() throws SQLException {
        verifyPostCommitCleanupFailure(true, false, "auto-commit restoration failed");
        verifyPostCommitCleanupFailure(false, true, "connection close failed");
    }

    @Test
    void failedMovementInsertRollsBackAndPreservesOriginalFailure() {
        ConnectionFixture fixture = new ConnectionFixture(false, false);
        SQLException failure = new SQLException("movement insert failed");
        StockMovementService service = service(
                fixture,
                new StockMovementDao() {
                    @Override
                    public StockMovement save(
                            StockMovement movement,
                            Connection connection,
                            StockMovementService.WritePermit permit) throws SQLException {
                        throw failure;
                    }
                });

        SQLException thrown = assertThrows(
                SQLException.class,
                () -> service.adjustStock(ADMIN, 10, 2, "Inventory correction"));

        assertSame(failure, thrown);
        assertEquals(1, fixture.rollbackCalls.get());
        assertEquals(0, fixture.commitCalls.get());
        assertEquals(1, fixture.restoreCalls.get());
        assertEquals(1, fixture.closeCalls.get());
    }

    private static void verifyPostCommitCleanupFailure(
            boolean failRestore, boolean failClose, String expectedFailure) throws SQLException {
        ConnectionFixture fixture = new ConnectionFixture(failRestore, failClose);
        CapturingHandler handler = new CapturingHandler();
        Logger logger = Logger.getLogger(StockMovementService.class.getName());
        logger.addHandler(handler);
        try {
            StockMovement movement = service(fixture, new RecordingMovementDao())
                    .adjustStock(ADMIN, 10, 2, "Inventory correction");

            assertEquals(1, fixture.commitCalls.get());
            assertEquals(0, fixture.rollbackCalls.get());
            assertEquals(1, fixture.closeCalls.get());
            assertEquals(1, handler.records.size());
            assertTrue(handler.records.get(0).getThrown().getMessage().contains(expectedFailure));
            assertEquals(10, movement.getProductId());
            assertEquals(20, movement.getUserId());
            assertEquals(StockMovementType.ADJUSTMENT, movement.getMovementType());
        } finally {
            logger.removeHandler(handler);
        }
    }

    private static StockMovementService service(
            ConnectionFixture fixture, StockMovementDao movementDao) {
        ProductDao productDao = new ProductDao() {
            @Override
            public Optional<Product> findByIdForUpdate(long id, Connection connection) {
                assertEquals(10, id);
                assertSame(fixture.connection, connection);
                return Optional.of(new Product(
                        "Test product",
                        "TEST-10",
                        1,
                        BigDecimal.ONE,
                        BigDecimal.TEN,
                        5,
                        0));
            }

            @Override
            public int changeStockQuantity(
                    long productId, int quantityChange, Connection connection) {
                assertEquals(10, productId);
                assertEquals(2, quantityChange);
                assertSame(fixture.connection, connection);
                return 1;
            }
        };
        return new StockMovementService(productDao, movementDao, () -> fixture.connection);
    }

    private static AuthenticatedSession authenticatedSession(
            long userId, String username, String role) {
        try {
            Constructor<AuthenticatedSession> constructor =
                    AuthenticatedSession.class.getDeclaredConstructor(
                            long.class, String.class, String.class);
            constructor.setAccessible(true);
            return constructor.newInstance(userId, username, role);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(
                    "Could not create an authenticated test session.",
                    exception);
        }
    }

    private static AuthenticatedSession invalidSession() {
        AuthenticatedSession session =
                authenticatedSession(20, "invalid-admin", "ADMIN");
        try {
            Field userId = AuthenticatedSession.class.getDeclaredField("userId");
            userId.setAccessible(true);
            userId.setLong(session, 0);
            return session;
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(
                    "Could not create an invalid test session.",
                    exception);
        }
    }

    private static final class RecordingMovementDao extends StockMovementDao {
        @Override
        public StockMovement save(
                StockMovement movement,
                Connection connection,
                StockMovementService.WritePermit permit) {
            movement.setId(99);
            return movement;
        }
    }

    private static final class ConnectionFixture {
        private final AtomicInteger commitCalls = new AtomicInteger();
        private final AtomicInteger rollbackCalls = new AtomicInteger();
        private final AtomicInteger restoreCalls = new AtomicInteger();
        private final AtomicInteger closeCalls = new AtomicInteger();
        private final Connection connection;

        private ConnectionFixture(boolean failRestore, boolean failClose) {
            connection = (Connection) Proxy.newProxyInstance(
                    Connection.class.getClassLoader(),
                    new Class<?>[] {Connection.class},
                    (proxy, method, arguments) -> {
                        switch (method.getName()) {
                            case "getAutoCommit":
                                return true;
                            case "setAutoCommit":
                                if (Boolean.TRUE.equals(arguments[0])) {
                                    restoreCalls.incrementAndGet();
                                    if (failRestore) {
                                        throw new SQLException(
                                                "auto-commit restoration failed");
                                    }
                                }
                                return null;
                            case "commit":
                                commitCalls.incrementAndGet();
                                return null;
                            case "rollback":
                                rollbackCalls.incrementAndGet();
                                return null;
                            case "close":
                                closeCalls.incrementAndGet();
                                if (failClose) {
                                    throw new SQLException("connection close failed");
                                }
                                return null;
                            default:
                                throw new UnsupportedOperationException(method.getName());
                        }
                    });
        }
    }

    private static final class CapturingHandler extends Handler {
        private final List<LogRecord> records = new java.util.ArrayList<>();

        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }
}
