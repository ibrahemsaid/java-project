package com.inventory.dao;

import com.inventory.controller.AuthenticatedSession;
import com.inventory.model.Sale;
import com.inventory.model.SaleItem;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

public final class SaleVisibilityDaoTest {
    private static final AuthenticatedSession USER =
            authenticatedSession(41, "cashier", "USER");
    private static final AuthenticatedSession OTHER_USER =
            authenticatedSession(72, "other", "USER");
    private static final AuthenticatedSession ADMIN =
            authenticatedSession(1, "admin", "ADMIN");

    @Test
    void verifiesAllInvoiceVisibilityScenarios() throws Exception {
        testUserSaleListingUsesOwnerPredicate();
        testAdminSaleListingReturnsAll();
        testSaleByIdIsOwnerScoped();
        testAdminCanRetrieveAnySale();
        testInvoiceItemsAreOwnerScopedInJoin();
        testAdminCanRetrieveAnyInvoiceItems();
        testInvalidSessionsDoNotOpenConnections();
        System.out.println("SaleVisibilityDaoTest passed.");
    }

    private static void testUserSaleListingUsesOwnerPredicate() throws SQLException {
        ConnectionFixture fixture = new ConnectionFixture();
        List<Sale> sales = new SaleDao(fixture::open).findVisibleTo(USER);
        SqlCall call = fixture.lastCall();

        require(sales.size() == 1 && sales.get(0).getUserId() == USER.getUserId(),
                "USER listing returned another user's sale.");
        require(call.sql.contains("WHERE sales.user_id = ?"),
                "USER list SQL lacks the ownership predicate.");
        require(Long.valueOf(USER.getUserId()).equals(call.bindings.get(1)),
                "USER list SQL bound the wrong owner ID.");
        System.out.println("PASS: USER sale listing is filtered in SQL.");
    }

    private static void testAdminSaleListingReturnsAll() throws SQLException {
        ConnectionFixture fixture = new ConnectionFixture();
        List<Sale> sales = new SaleDao(fixture::open).findVisibleTo(ADMIN);
        SqlCall call = fixture.lastCall();

        require(sales.size() == 2, "ADMIN listing did not return sales from multiple users.");
        require(!call.sql.contains("sales.user_id = ?"),
                "ADMIN listing unexpectedly filters by one owner.");
        require(call.bindings.isEmpty(), "ADMIN listing unexpectedly bound an owner ID.");
        System.out.println("PASS: ADMIN sale listing can return all owners.");
    }

    private static void testSaleByIdIsOwnerScoped() throws SQLException {
        ConnectionFixture fixture = new ConnectionFixture();
        SaleDao dao = new SaleDao(fixture::open);

        Optional<Sale> ownSale = dao.findById(101, USER);
        SqlCall call = fixture.lastCall();
        require(ownSale.isPresent() && ownSale.get().getUserId() == USER.getUserId(),
                "USER could not retrieve their own sale.");
        require(call.sql.contains("WHERE sales.id = ? AND sales.user_id = ?"),
                "USER sale-by-ID SQL lacks ID and owner predicates.");
        require(Long.valueOf(101).equals(call.bindings.get(1))
                        && Long.valueOf(USER.getUserId()).equals(call.bindings.get(2)),
                "USER sale-by-ID parameters are incorrectly bound.");

        require(dao.findById(202, USER).isEmpty(),
                "USER retrieved another user's sale by ID.");
        call = fixture.lastCall();
        require(Long.valueOf(USER.getUserId()).equals(call.bindings.get(2)),
                "Cross-user sale lookup did not retain the owner predicate.");
        System.out.println("PASS: USER sale-by-ID retrieval is owner-scoped.");
    }

    private static void testAdminCanRetrieveAnySale() throws SQLException {
        ConnectionFixture fixture = new ConnectionFixture();
        Optional<Sale> sale = new SaleDao(fixture::open).findById(202, ADMIN);
        SqlCall call = fixture.lastCall();

        require(sale.isPresent() && sale.get().getUserId() == OTHER_USER.getUserId(),
                "ADMIN could not retrieve another user's sale.");
        require(call.sql.contains("WHERE sales.id = ?")
                        && !call.sql.contains("sales.user_id = ?"),
                "ADMIN sale-by-ID SQL is incorrectly owner-scoped.");
        require(Long.valueOf(202).equals(call.bindings.get(1))
                        && call.bindings.size() == 1,
                "ADMIN sale-by-ID parameters are incorrectly bound.");
        System.out.println("PASS: ADMIN can retrieve any sale by ID.");
    }

    private static void testInvoiceItemsAreOwnerScopedInJoin() throws SQLException {
        ConnectionFixture fixture = new ConnectionFixture();
        SaleItemDao dao = new SaleItemDao(fixture::open);

        List<SaleItem> ownItems = dao.findBySaleId(101, USER);
        SqlCall call = fixture.lastCall();
        require(ownItems.size() == 1
                        && "USER-ITEM".equals(ownItems.get(0).getProductCode()),
                "USER could not retrieve their own invoice lines.");
        require(call.sql.contains("JOIN sales ON sales.id = sale_items.sale_id")
                        && call.sql.contains("sales.user_id = ?"),
                "Invoice line SQL does not join and constrain the owning sale.");
        require(Long.valueOf(101).equals(call.bindings.get(1))
                        && Long.valueOf(USER.getUserId()).equals(call.bindings.get(2)),
                "Invoice line query parameters are incorrectly bound.");

        require(dao.findBySaleId(202, USER).isEmpty(),
                "USER retrieved another user's invoice lines by sale ID.");
        call = fixture.lastCall();
        require(Long.valueOf(USER.getUserId()).equals(call.bindings.get(2)),
                "Cross-user invoice line lookup did not retain the owner predicate.");
        System.out.println("PASS: USER invoice lines are scoped through the parent sale.");
    }

    private static void testAdminCanRetrieveAnyInvoiceItems() throws SQLException {
        ConnectionFixture fixture = new ConnectionFixture();
        List<SaleItem> items = new SaleItemDao(fixture::open).findBySaleId(202, ADMIN);
        SqlCall call = fixture.lastCall();

        require(items.size() == 1
                        && "OTHER-ITEM".equals(items.get(0).getProductCode()),
                "ADMIN could not retrieve another user's invoice lines.");
        require(call.sql.contains("JOIN sales ON sales.id = sale_items.sale_id")
                        && !call.sql.contains("sales.user_id = ?"),
                "ADMIN invoice line query is incorrectly owner-scoped.");
        require(Long.valueOf(202).equals(call.bindings.get(1))
                        && call.bindings.size() == 1,
                "ADMIN invoice line parameters are incorrectly bound.");
        System.out.println("PASS: ADMIN can retrieve any invoice lines.");
    }

    private static void testInvalidSessionsDoNotOpenConnections() {
        ConnectionFixture fixture = new ConnectionFixture();
        SaleDao saleDao = new SaleDao(fixture::open);
        SaleItemDao itemDao = new SaleItemDao(fixture::open);
        AuthenticatedSession invalid = invalidSession();

        expectSecurity(() -> saleDao.findVisibleTo(null), "null sale-list session");
        expectSecurity(() -> saleDao.findVisibleTo(invalid), "invalid sale-list session");
        expectSecurity(() -> saleDao.findById(101, null), "null sale-ID session");
        expectSecurity(() -> itemDao.findBySaleId(101, null), "null invoice-line session");
        expectSecurity(() -> itemDao.findBySaleId(101, invalid), "invalid invoice-line session");
        require(fixture.openCalls.get() == 0,
                "Invalid session reached the DAO connection provider.");
        System.out.println("PASS: invalid DAO sessions are rejected before connection access.");
    }

    private static AuthenticatedSession authenticatedSession(
            long userId, String username, String role) {
        try {
            var constructor = AuthenticatedSession.class.getDeclaredConstructor(
                    long.class, String.class, String.class);
            constructor.setAccessible(true);
            return constructor.newInstance(userId, username, role);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Could not create an authenticated test session.", exception);
        }
    }

    private static AuthenticatedSession invalidSession() {
        AuthenticatedSession session = authenticatedSession(91, "invalid", "USER");
        try {
            var userId = AuthenticatedSession.class.getDeclaredField("userId");
            userId.setAccessible(true);
            userId.setLong(session, 0);
            return session;
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Could not create an invalid session for testing.", exception);
        }
    }

    private static void expectSecurity(SqlOperation operation, String scenario) {
        try {
            operation.run();
        } catch (SecurityException exception) {
            return;
        } catch (Exception exception) {
            throw new AssertionError(scenario + " raised an unexpected exception.", exception);
        }
        throw new AssertionError(scenario + " was not rejected.");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    @FunctionalInterface
    private interface SqlOperation {
        void run() throws Exception;
    }

    private static final class ConnectionFixture {
        private final AtomicInteger openCalls = new AtomicInteger();
        private final List<SaleRow> sales = List.of(
                new SaleRow(101, USER.getUserId(), new BigDecimal("15.00")),
                new SaleRow(202, OTHER_USER.getUserId(), new BigDecimal("20.00")));
        private final List<ItemRow> items = List.of(
                new ItemRow(1, 101, 10, "User snapshot", "USER-ITEM", 1,
                        new BigDecimal("15.00"), new BigDecimal("15.00")),
                new ItemRow(2, 202, 20, "Other snapshot", "OTHER-ITEM", 2,
                        new BigDecimal("10.00"), new BigDecimal("20.00")));
        private final Connection connection = (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class},
                (proxy, method, arguments) -> {
                    if ("prepareStatement".equals(method.getName())) {
                        return preparedStatement((String) arguments[0]);
                    }
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        private SqlCall currentCall;

        private Connection open() {
            openCalls.incrementAndGet();
            return connection;
        }

        private SqlCall lastCall() {
            require(currentCall != null, "DAO did not prepare a SQL statement.");
            return currentCall;
        }

        private PreparedStatement preparedStatement(String sql) {
            SqlCall call = new SqlCall(sql);
            currentCall = call;
            return (PreparedStatement) Proxy.newProxyInstance(
                    PreparedStatement.class.getClassLoader(),
                    new Class<?>[] {PreparedStatement.class},
                    (proxy, method, arguments) -> {
                        switch (method.getName()) {
                            case "setLong":
                                call.bindings.put((Integer) arguments[0], arguments[1]);
                                return null;
                            case "executeQuery":
                                return resultSet(rowsFor(call));
                            case "close":
                                return null;
                            default:
                                throw new UnsupportedOperationException(method.getName());
                        }
                    });
        }

        private List<Map<String, Object>> rowsFor(SqlCall call) {
            if (call.sql.contains("FROM sale_items")) {
                return itemRows(call);
            }
            return saleRows(call);
        }

        private List<Map<String, Object>> saleRows(SqlCall call) {
            return sales.stream()
                    .filter(sale -> !call.sql.contains("WHERE sales.id = ?")
                            || sale.id() == call.longBinding(1))
                    .filter(sale -> !call.sql.contains("sales.user_id = ?")
                            || sale.userId() == call.longBinding(
                                    call.sql.contains("WHERE sales.id = ?") ? 2 : 1))
                    .map(SaleRow::asMap)
                    .toList();
        }

        private List<Map<String, Object>> itemRows(SqlCall call) {
            return items.stream()
                    .filter(item -> item.saleId() == call.longBinding(1))
                    .filter(item -> {
                        if (!call.sql.contains("sales.user_id = ?")) {
                            return true;
                        }
                        long ownerId = sales.stream()
                                .filter(sale -> sale.id() == item.saleId())
                                .mapToLong(SaleRow::userId)
                                .findFirst()
                                .orElse(-1);
                        return ownerId == call.longBinding(2);
                    })
                    .map(ItemRow::asMap)
                    .toList();
        }

        private ResultSet resultSet(List<Map<String, Object>> rows) {
            int[] index = {-1};
            return (ResultSet) Proxy.newProxyInstance(
                    ResultSet.class.getClassLoader(),
                    new Class<?>[] {ResultSet.class},
                    (proxy, method, arguments) -> {
                        switch (method.getName()) {
                            case "next":
                                index[0]++;
                                return index[0] < rows.size();
                            case "getLong":
                                return ((Number) value(rows, index[0], arguments[0])).longValue();
                            case "getInt":
                                return ((Number) value(rows, index[0], arguments[0])).intValue();
                            case "getString":
                                Object stringValue = value(rows, index[0], arguments[0]);
                                return stringValue == null ? null : stringValue.toString();
                            case "getBigDecimal":
                                return value(rows, index[0], arguments[0]);
                            case "getTimestamp":
                                return value(rows, index[0], arguments[0]);
                            case "close":
                                return null;
                            default:
                                throw new UnsupportedOperationException(method.getName());
                        }
                    });
        }

        private Object value(List<Map<String, Object>> rows, int index, Object column) {
            return rows.get(index).get(column.toString().toLowerCase());
        }
    }

    private static final class SqlCall {
        private final String sql;
        private final Map<Integer, Object> bindings = new HashMap<>();

        private SqlCall(String sql) {
            this.sql = sql;
        }

        private long longBinding(int index) {
            return ((Number) bindings.get(index)).longValue();
        }
    }

    private record SaleRow(long id, long userId, BigDecimal total) {
        private Map<String, Object> asMap() {
            Map<String, Object> row = new HashMap<>();
            row.put("id", id);
            row.put("user_id", userId);
            row.put("sale_date", Timestamp.valueOf(LocalDateTime.of(2026, 11, 28, 12, 0)));
            row.put("total_amount", total);
            return row;
        }
    }

    private record ItemRow(
            long id,
            long saleId,
            long productId,
            String productName,
            String productCode,
            int quantity,
            BigDecimal unitPrice,
            BigDecimal subtotal) {
        private Map<String, Object> asMap() {
            Map<String, Object> row = new HashMap<>();
            row.put("id", id);
            row.put("sale_id", saleId);
            row.put("product_id", productId);
            row.put("product_name", productName);
            row.put("product_code", productCode);
            row.put("quantity", quantity);
            row.put("unit_price", unitPrice);
            row.put("subtotal", subtotal);
            return row;
        }
    }
}
