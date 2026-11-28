package com.inventory.service;

import com.inventory.controller.AuthenticatedSession;
import com.inventory.dao.ProductDao;
import com.inventory.dao.ReportDao;
import com.inventory.dao.StockMovementDao;
import com.inventory.service.StockMovementService.HistoryReadPermit;
import com.inventory.model.InventoryReportRow;
import com.inventory.model.SalesSummary;
import com.inventory.model.StockMovementReportRow;
import com.inventory.model.StockMovementType;
import com.inventory.model.StockStatus;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class ReportServiceTest {
    private static final AuthenticatedSession ADMIN =
            authenticatedSession(1, "admin", "ADMIN");
    private static final AuthenticatedSession USER =
            authenticatedSession(2, "cashier", "USER");

    @Test
    void adminCanAccessAllReportOperations() throws SQLException {
        LocalDate start = LocalDate.of(2026, 11, 1);
        LocalDate end = LocalDate.of(2026, 11, 28);
        AtomicInteger reportDaoCalls = new AtomicInteger();
        AtomicInteger movementDaoCalls = new AtomicInteger();
        ReportDao dao = new ReportDao() {
            @Override
            public SalesSummary findSalesSummary(LocalDate s, LocalDate e) {
                reportDaoCalls.incrementAndGet();
                assertEquals(start, s);
                assertEquals(end, e);
                return new SalesSummary(
                        new BigDecimal("125.50"), 5, new BigDecimal("25.10"));
            }

            @Override
            public List<InventoryReportRow> findInventoryReport() {
                reportDaoCalls.incrementAndGet();
                return List.of(new InventoryReportRow(
                        1, "Mouse", "M-1", "Accessories",
                        0, 2, StockStatus.OUT_OF_STOCK));
            }

            @Override
            public List<InventoryReportRow> findLowStockReport() {
                reportDaoCalls.incrementAndGet();
                return List.of();
            }
        };
        StockMovementDao movementDao = new StockMovementDao() {
            @Override
            public List<StockMovementReportRow> findReportRows(
                    HistoryReadPermit permit,
                    LocalDateTime startInclusive,
                    LocalDateTime endExclusive) {
                movementDaoCalls.incrementAndGet();
                assertEquals(start.atStartOfDay(), startInclusive);
                assertEquals(end.plusDays(1).atStartOfDay(), endExclusive);
                return List.of(new StockMovementReportRow(
                        1, 1, "Mouse", StockMovementType.SALE,
                        -1, 2, 1, 2, "cashier",
                        "Sale 10", 10L,
                        LocalDateTime.of(2026, 11, 28, 10, 0)));
            }
        };
        ReportService service = new ReportService(
                dao, new StockMovementService(new ProductDao(), movementDao));

        assertEquals(125.50,
                service.getSalesSummary(ADMIN, start, end).totalSales().doubleValue());
        assertEquals(1, service.getInventoryReport(ADMIN).size());
        assertEquals(1,
                service.getStockMovementReport(ADMIN, start, end).size());
        assertEquals(0, service.getLowStockReport(ADMIN).size());
        assertEquals(3, reportDaoCalls.get());
        assertEquals(1, movementDaoCalls.get());
    }

    @Test
    void nullAndUserSessionsAreRejectedBeforeDaoAccess() {
        AtomicInteger daoCalls = new AtomicInteger();
        StockMovementDao movementDao = new StockMovementDao() {
            @Override
            public List<StockMovementReportRow> findReportRows(
                    HistoryReadPermit permit,
                    LocalDateTime startInclusive,
                    LocalDateTime endExclusive) {
                daoCalls.incrementAndGet();
                return List.of();
            }
        };
        ReportService service = new ReportService(new ReportDao() {
            @Override
            public SalesSummary findSalesSummary(LocalDate start, LocalDate end) {
                daoCalls.incrementAndGet();
                return new SalesSummary(BigDecimal.ZERO, 0, BigDecimal.ZERO);
            }

            @Override
            public List<InventoryReportRow> findInventoryReport() {
                daoCalls.incrementAndGet();
                return List.of();
            }

            @Override
            public List<InventoryReportRow> findLowStockReport() {
                daoCalls.incrementAndGet();
                return List.of();
            }
        }, new StockMovementService(new ProductDao(), movementDao));
        LocalDate today = LocalDate.of(2026, 11, 28);

        assertThrows(NullPointerException.class,
                () -> service.getStockMovementReport(null, today, today));
        assertThrows(SecurityException.class,
                () -> service.getSalesSummary(null, today, today));
        assertThrows(SecurityException.class,
                () -> service.getSalesSummary(USER, today, today));
        assertThrows(SecurityException.class,
                () -> service.getInventoryReport(USER));
        assertThrows(SecurityException.class,
                () -> service.getStockMovementReport(USER, today, today));
        assertThrows(SecurityException.class,
                () -> service.getStockMovementReport(invalidSession(), today, today));
        assertThrows(SecurityException.class,
                () -> service.getLowStockReport(USER));
        assertEquals(0, daoCalls.get());
    }

    @Test
    void invalidDateRangesAreRejectedBeforeDaoAccess() {
        AtomicInteger daoCalls = new AtomicInteger();
        AtomicInteger movementDaoCalls = new AtomicInteger();
        StockMovementDao movementDao = new StockMovementDao() {
            @Override
            public List<StockMovementReportRow> findReportRows(
                    HistoryReadPermit permit,
                    LocalDateTime startInclusive,
                    LocalDateTime endExclusive) {
                movementDaoCalls.incrementAndGet();
                return List.of();
            }
        };
        ReportService service = new ReportService(new ReportDao() {
            @Override
            public SalesSummary findSalesSummary(LocalDate start, LocalDate end) {
                daoCalls.incrementAndGet();
                return new SalesSummary(BigDecimal.ZERO, 0, BigDecimal.ZERO);
            }

        }, new StockMovementService(new ProductDao(), movementDao));
        LocalDate start = LocalDate.of(2026, 11, 10);
        LocalDate end = LocalDate.of(2026, 11, 1);

        assertThrows(IllegalArgumentException.class,
                () -> service.getSalesSummary(ADMIN, start, end));
        assertThrows(IllegalArgumentException.class,
                () -> service.getStockMovementReport(ADMIN, start, end));
        assertThrows(IllegalArgumentException.class,
                () -> service.getSalesSummary(ADMIN, null, end));
        assertThrows(IllegalArgumentException.class,
                () -> service.getStockMovementReport(ADMIN, start, null));
        assertThrows(IllegalArgumentException.class,
                () -> service.getStockMovementReport(ADMIN, start, end));
        assertEquals(0, daoCalls.get());
        assertEquals(0, movementDaoCalls.get());
    }

    @Test
    void invalidAdminSessionIsRejectedBeforeDaoAccess() throws SQLException {
        AuthenticatedSession invalid = authenticatedSession(1, "invalid", "ADMIN");
        try {
            Field userId = AuthenticatedSession.class.getDeclaredField("userId");
            userId.setAccessible(true);
            userId.setLong(invalid, 0);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
        AtomicInteger daoCalls = new AtomicInteger();
        ReportService service = new ReportService(new ReportDao() {
            @Override
            public List<InventoryReportRow> findInventoryReport() {
                daoCalls.incrementAndGet();
                return List.of();
            }
        });

        assertThrows(SecurityException.class,
                () -> service.getInventoryReport(invalid));
        assertEquals(0, daoCalls.get());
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
            throw new AssertionError(exception);
        }
    }

    private static AuthenticatedSession invalidSession() {
        AuthenticatedSession session =
                authenticatedSession(1, "invalid", "ADMIN");
        try {
            Field userId = AuthenticatedSession.class.getDeclaredField("userId");
            userId.setAccessible(true);
            userId.setLong(session, 0);
            return session;
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
    }
}
