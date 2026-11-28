package com.inventory.dao;

import com.inventory.model.InventoryReportRow;
import com.inventory.model.SalesSummary;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ReportDaoTest {
    @Test
    void salesSummaryUsesPreparedParametersAndAggregation() throws Exception {
        Capture capture = new Capture();
        capture.sales = true;
        ReportDao dao = new ReportDao(() -> connection(capture));

        SalesSummary summary = dao.findSalesSummary(
                LocalDate.of(2026, 11, 1),
                LocalDate.of(2026, 11, 28));

        assertEquals(0, new BigDecimal("125.50").compareTo(summary.totalSales()));
        assertEquals(5, summary.invoiceCount());
        assertEquals(0, new BigDecimal("25.10").compareTo(
                summary.averageInvoiceValue()));
        assertTrue(capture.sqlCalls.get(0).contains("SUM(total_amount)"));
        assertTrue(capture.sqlCalls.get(0).contains("COUNT(*)"));
        assertTrue(capture.sqlCalls.get(0).contains("sale_date >= ?"));
        assertEquals(Timestamp.valueOf("2026-11-01 00:00:00"),
                capture.parameters.get(1));
        assertEquals(Timestamp.valueOf("2026-11-29 00:00:00"),
                capture.parameters.get(2));
    }

    @Test
    void inventoryAndLowStockResultsUseStockStatusBoundaries() throws Exception {
        Capture capture = new Capture();
        capture.inventoryRows = true;
        ReportDao dao = new ReportDao(() -> connection(capture));

        List<InventoryReportRow> inventory = dao.findInventoryReport();
        assertEquals(3, inventory.size());
        assertEquals("OUT OF STOCK", inventory.get(0).stockStatus().getLabel());
        assertEquals("LOW STOCK", inventory.get(1).stockStatus().getLabel());
        assertEquals("IN STOCK", inventory.get(2).stockStatus().getLabel());

        capture.inventoryRows = false;
        capture.lowStockRows = true;
        List<InventoryReportRow> low = dao.findLowStockReport();
        assertEquals(2, low.size());
        assertTrue(capture.sqlCalls.get(capture.sqlCalls.size() - 1)
                .contains("p.quantity <= p.minimum_stock"));
    }

    private static Connection connection(Capture capture) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, arguments) -> {
                    if ("prepareStatement".equals(method.getName())) {
                        String sql = (String) arguments[0];
                        capture.sqlCalls.add(sql);
                        return preparedStatement(capture, sql);
                    }
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static PreparedStatement preparedStatement(Capture capture, String sql) {
        return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, arguments) -> {
                    if (method.getName().startsWith("set")) {
                        capture.parameters.put((Integer) arguments[0], arguments[1]);
                        return null;
                    }
                    if ("executeQuery".equals(method.getName())) {
                        if (capture.sales) {
                            return salesResult();
                        }
                        if (capture.inventoryRows) {
                            return inventoryResult(false);
                        }
                        if (capture.lowStockRows) {
                            return inventoryResult(true);
                        }
                    }
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static ResultSet salesResult() {
        int[] index = {-1};
        Map<String, Object> row = new HashMap<>();
        row.put("1", new BigDecimal("125.50"));
        row.put("2", 5L);
        row.put("3", new BigDecimal("25.10"));
        return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, arguments) -> {
                    if ("next".equals(method.getName())) {
                        index[0]++;
                        return index[0] == 0;
                    }
                    if ("getBigDecimal".equals(method.getName())) {
                        Object column = arguments[0];
                        if (column instanceof Integer integer) {
                            return row.get(integer.toString());
                        }
                        return row.get(column.toString());
                    }
                    if ("getLong".equals(method.getName())) {
                        Object column = arguments[0];
                        if (column instanceof Integer integer) {
                            return 5L;
                        }
                        return 5L;
                    }
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static ResultSet inventoryResult(boolean lowOnly) {
        List<Map<String, Object>> rows = new ArrayList<>();
        addInventoryRow(rows, 1, "Zero", "Z-1", "General", 0, 2);
        addInventoryRow(rows, 2, "Equal", "E-1", "General", 2, 2);
        addInventoryRow(rows, 3, "Above", "A-1", "General", 5, 2);
        if (lowOnly) {
            rows.remove(2);
        }
        int[] index = {-1};
        return resultSet(rows, index);
    }

    private static void addInventoryRow(
            List<Map<String, Object>> rows,
            long id,
            String name,
            String code,
            String category,
            int quantity,
            int minimumStock) {
        Map<String, Object> row = new HashMap<>();
        row.put("id", id);
        row.put("product_name", name);
        row.put("code", code);
        row.put("category_name", category);
        row.put("quantity", quantity);
        row.put("minimum_stock", minimumStock);
        rows.add(row);
    }

    private static ResultSet resultSet(List<Map<String, Object>> rows, int[] index) {
        return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, arguments) -> {
                    if ("next".equals(method.getName())) {
                        index[0]++;
                        return index[0] < rows.size();
                    }
                    if ("getLong".equals(method.getName())) {
                        return ((Number) rows.get(index[0]).get(
                                arguments[0].toString().toLowerCase())).longValue();
                    }
                    if ("getInt".equals(method.getName())) {
                        return ((Number) rows.get(index[0]).get(
                                arguments[0].toString().toLowerCase())).intValue();
                    }
                    if ("getString".equals(method.getName())) {
                        Object value = rows.get(index[0]).get(
                                arguments[0].toString().toLowerCase());
                        return value == null ? null : value.toString();
                    }
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static final class Capture {
        private final List<String> sqlCalls = new ArrayList<>();
        private final Map<Integer, Object> parameters = new HashMap<>();
        private boolean sales;
        private boolean inventoryRows;
        private boolean lowStockRows;
    }
}
