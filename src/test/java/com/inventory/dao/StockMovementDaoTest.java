package com.inventory.dao;

import com.inventory.controller.AuthenticatedSession;
import com.inventory.model.StockMovement;
import com.inventory.model.StockMovementReportRow;
import com.inventory.model.StockMovementType;
import com.inventory.service.StockMovementService;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class StockMovementDaoTest {
    @Test
    void reportUsesDateParametersAndMapsAllUiFields() throws Exception {
        Capture capture = new Capture();
        StockMovementDao dao = new StockMovementDao(() -> connection(capture));
        StockMovementService service = new StockMovementService(new ProductDao(), dao);

        var rows = service.getStockMovementReport(
                adminSession(),
                LocalDate.of(2026, 11, 1),
                LocalDate.of(2026, 11, 28));

        assertEquals(1, rows.size());
        StockMovementReportRow row = rows.get(0);
        assertEquals(55, row.movementId());
        assertEquals(1, row.productId());
        assertEquals("Mouse", row.productName());
        assertEquals(StockMovementType.SALE, row.movementType());
        assertEquals(-1, row.quantityChange());
        assertEquals(2, row.quantityBefore());
        assertEquals(1, row.quantityAfter());
        assertEquals(9, row.responsibleUserId());
        assertEquals("admin", row.responsibleUsername());
        assertEquals("Sale 10", row.reason());
        assertEquals(Long.valueOf(10), row.relatedSaleId());
        assertEquals(LocalDateTime.of(2026, 11, 28, 10, 0), row.createdAt());

        assertTrue(capture.sql.contains("sm.created_at >= ?"));
        assertTrue(capture.sql.contains("sm.created_at < ?"));
        assertTrue(capture.sql.contains("LEFT JOIN users u"));
        assertFalse(capture.sql.toLowerCase().contains("password"));
        assertEquals(Timestamp.valueOf("2026-11-01 00:00:00"),
                capture.parameters.get(1));
        assertEquals(Timestamp.valueOf("2026-11-29 00:00:00"),
                capture.parameters.get(2));
    }

    @Test
    void invalidDateBoundariesAreRejectedBeforeOpeningConnection() {
        AtomicInteger connectionCalls = new AtomicInteger();
        StockMovementDao dao = new StockMovementDao(() -> {
            connectionCalls.incrementAndGet();
            throw new AssertionError("Invalid date boundaries must not access the database.");
        });
        StockMovementService service = new StockMovementService(new ProductDao(), dao);

        assertThrows(IllegalArgumentException.class,
                () -> service.getStockMovementReport(
                        adminSession(), null, LocalDate.now()));
        assertThrows(IllegalArgumentException.class,
                () -> service.getStockMovementReport(
                        adminSession(), LocalDate.now(), null));
        assertThrows(IllegalArgumentException.class,
                () -> service.getStockMovementReport(
                        adminSession(), LocalDate.MAX, LocalDate.MAX));
        assertEquals(0, connectionCalls.get());
    }

    @Test
    void movementWritesRequireTheServicePermit() {
        StockMovementDao dao = new StockMovementDao();
        StockMovement movement = new StockMovement(
                1, 9, StockMovementType.RECEIPT, 3, 0, 3, "Opening stock", null);

        assertThrows(SecurityException.class,
                () -> dao.save(movement, null, null));
    }

    private static AuthenticatedSession adminSession() {
        try {
            Constructor<AuthenticatedSession> constructor =
                    AuthenticatedSession.class.getDeclaredConstructor(
                            long.class, String.class, String.class);
            constructor.setAccessible(true);
            return constructor.newInstance(9L, "admin", "ADMIN");
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Could not create an Admin test session.", exception);
        }
    }

    private static Connection connection(Capture capture) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class},
                (proxy, method, arguments) -> {
                    if ("prepareStatement".equals(method.getName())) {
                        capture.sql = (String) arguments[0];
                        return preparedStatement(capture);
                    }
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static PreparedStatement preparedStatement(Capture capture) {
        return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[] {PreparedStatement.class},
                (proxy, method, arguments) -> {
                    if (method.getName().startsWith("set")) {
                        capture.parameters.put((Integer) arguments[0], arguments[1]);
                        return null;
                    }
                    if ("executeQuery".equals(method.getName())) {
                        return reportResult();
                    }
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static ResultSet reportResult() {
        int[] index = {-1};
        Map<String, Object> row = new HashMap<>();
        row.put("id", 55L);
        row.put("product_id", 1L);
        row.put("product_name", "Mouse");
        row.put("movement_type", "SALE");
        row.put("quantity_change", -1);
        row.put("quantity_before", 2);
        row.put("quantity_after", 1);
        row.put("user_id", 9L);
        row.put("username", "admin");
        row.put("reason", "Sale 10");
        row.put("reference_sale_id", 10L);
        row.put("created_at", Timestamp.valueOf("2026-11-28 10:00:00"));
        return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[] {ResultSet.class},
                (proxy, method, arguments) -> {
                    if ("next".equals(method.getName())) {
                        index[0]++;
                        return index[0] == 0;
                    }
                    if ("getLong".equals(method.getName())
                            || "getInt".equals(method.getName())) {
                        Number value = (Number) row.get(
                                arguments[0].toString().toLowerCase());
                        if ("getInt".equals(method.getName())) {
                            return value.intValue();
                        }
                        return value.longValue();
                    }
                    if ("getString".equals(method.getName())) {
                        Object value = row.get(arguments[0].toString().toLowerCase());
                        return value == null ? null : value.toString();
                    }
                    if ("getObject".equals(method.getName())) {
                        return row.get(arguments[0].toString().toLowerCase());
                    }
                    if ("getTimestamp".equals(method.getName())) {
                        return row.get(arguments[0].toString().toLowerCase());
                    }
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static final class Capture {
        private String sql;
        private final Map<Integer, Object> parameters = new HashMap<>();
    }
}
