package com.inventory.dao;

import com.inventory.model.Category;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

public final class CategorySearchDaoTest {
    @Test
    void verifiesSearchAndPaginationScenarios() throws Exception {
        verifiesExactIdSearch();
        verifiesCaseInsensitivePartialNameSearch();
        verifiesEmptySearch();
        verifiesWhitelistedSortMappings();
        verifiesSortArgumentsMustBePaired();
        System.out.println("CategorySearchDaoTest passed.");
    }

    private static void verifiesExactIdSearch() throws Exception {
        List<StatementCapture> statements = new ArrayList<>();
        CategoryDao dao = createDao(statements, List.of(new Category(42, "Office")));

        CategoryPageResult result = dao.findPage("042", 2, 10);

        require(result.totalItems() == 1, "ID search should return its count.");
        require(result.categories().get(0).getId() == 42, "ID search should return the exact ID.");
        require(statements.get(0).sql.equals(
                        "SELECT COUNT(*) FROM categories WHERE id = ?"),
                "Numeric input should filter by exact ID in the count query.");
        require(statements.get(0).parameters.get(1).equals(42L),
                "Numeric ID should be bound as a long.");
        require(statements.get(1).parameters.get(1).equals(42L)
                        && statements.get(1).parameters.get(2).equals(10L)
                        && statements.get(1).parameters.get(3).equals(10L),
                "Result query should bind ID, LIMIT, and OFFSET in order.");
        System.out.println("PASS: exact numeric ID search and pagination bindings.");
    }

    private static void verifiesCaseInsensitivePartialNameSearch() throws Exception {
        List<StatementCapture> statements = new ArrayList<>();
        CategoryDao dao = createDao(statements, List.of(new Category(7, "Office Supplies")));

        CategoryPageResult result = dao.findPage("OfFiCe", 1, 20);

        require(result.categories().get(0).getName().equals("Office Supplies"),
                "Name search should return the matching category.");
        require(statements.get(0).sql.contains(
                        "name COLLATE utf8mb4_0900_ai_ci LIKE ? ESCAPE '!'"),
                "Name search should use an explicitly case-insensitive collation.");
        require(statements.get(0).parameters.get(1).equals("%OfFiCe%"),
                "Name search should bind a partial-match pattern.");
        require(statements.get(1).parameters.get(1).equals("%OfFiCe%"),
                "Count and result queries should bind the same name pattern.");
        System.out.println("PASS: partial case-insensitive name search.");
    }

    private static void verifiesEmptySearch() throws Exception {
        List<StatementCapture> statements = new ArrayList<>();
        CategoryDao dao = createDao(statements, List.of(new Category(3, "General")));

        CategoryPageResult result = dao.findPage("  ", 1, 20);

        require(result.totalItems() == 1, "Empty search should return all categories.");
        require("SELECT COUNT(*) FROM categories".equals(statements.get(0).sql),
                "Empty search count query should not filter.");
        require("SELECT id, name FROM categories ORDER BY id LIMIT ? OFFSET ?"
                        .equals(statements.get(1).sql),
                "Empty search result query should only apply pagination.");
        require(statements.get(1).parameters.get(1).equals(20L)
                        && statements.get(1).parameters.get(2).equals(0L),
                "Empty search should bind LIMIT and OFFSET.");
        System.out.println("PASS: empty search returns all categories with pagination.");
    }

    private static void verifiesWhitelistedSortMappings() throws Exception {
        verifySort(
                CategoryDao.SortField.ID,
                CategoryDao.SortDirection.ASC,
                "ORDER BY id ASC");
        verifySort(
                CategoryDao.SortField.ID,
                CategoryDao.SortDirection.DESC,
                "ORDER BY id DESC");
        verifySort(
                CategoryDao.SortField.NAME,
                CategoryDao.SortDirection.ASC,
                "ORDER BY name ASC, id ASC");
        verifySort(
                CategoryDao.SortField.NAME,
                CategoryDao.SortDirection.DESC,
                "ORDER BY name DESC, id ASC");
        System.out.println("PASS: sorting is restricted to mapped columns and directions.");
    }

    private static void verifySort(
            CategoryDao.SortField field,
            CategoryDao.SortDirection direction,
            String expectedOrdering) throws Exception {
        List<StatementCapture> statements = new ArrayList<>();
        CategoryDao dao = createDao(statements, List.of(new Category(7, "Office")));

        dao.findPage("", 1, 20, field, direction);

        require("SELECT COUNT(*) FROM categories".equals(statements.get(0).sql),
                "Sort selection must not affect the count query.");
        require(statements.get(1).sql.equals(
                        "SELECT id, name FROM categories " + expectedOrdering
                                + " LIMIT ? OFFSET ?"),
                "Page query should use the whitelisted ordering: " + expectedOrdering);
        require(statements.get(1).parameters.get(1).equals(20L)
                        && statements.get(1).parameters.get(2).equals(0L),
                "Sorting must preserve page LIMIT and OFFSET bindings.");
    }

    private static void verifiesSortArgumentsMustBePaired() throws Exception {
        List<StatementCapture> statements = new ArrayList<>();
        CategoryDao dao = createDao(statements, List.of());
        expectIllegalArgument(
                () -> dao.findPage(
                        "", 1, 20, CategoryDao.SortField.NAME, null),
                "a sort field without a direction must be rejected");
        expectIllegalArgument(
                () -> dao.findPage(
                        "", 1, 20, null, CategoryDao.SortDirection.DESC),
                "a sort direction without a field must be rejected");
        require(statements.isEmpty(),
                "Invalid sort arguments must be rejected before opening a connection.");
        System.out.println("PASS: incomplete sort arguments are rejected.");
    }

    private static void expectIllegalArgument(CheckedOperation operation, String message)
            throws Exception {
        try {
            operation.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError(message);
    }

    private static CategoryDao createDao(
            List<StatementCapture> captures, List<Category> rows) {
        return new CategoryDao(() -> connection(captures, rows));
    }

    private static Connection connection(
            List<StatementCapture> captures, List<Category> rows) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class},
                (proxy, method, arguments) -> {
                    if ("prepareStatement".equals(method.getName())) {
                        StatementCapture capture = new StatementCapture((String) arguments[0]);
                        captures.add(capture);
                        return statement(capture, rows);
                    }
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static PreparedStatement statement(
            StatementCapture capture, List<Category> rows) {
        return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[] {PreparedStatement.class},
                (proxy, method, arguments) -> {
                    if (method.getName().startsWith("set")) {
                        capture.parameters.put((Integer) arguments[0], arguments[1]);
                        return null;
                    }
                    if ("executeQuery".equals(method.getName())) {
                        return resultSet(capture.sql.startsWith("SELECT COUNT(*)")
                                ? List.of(1L)
                                : rows);
                    }
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static ResultSet resultSet(List<?> rows) {
        AtomicInteger index = new AtomicInteger(-1);
        return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[] {ResultSet.class},
                (proxy, method, arguments) -> {
                    if ("next".equals(method.getName())) {
                        return index.incrementAndGet() < rows.size();
                    }
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    Object row = rows.get(index.get());
                    if ("getLong".equals(method.getName())) {
                        if (row instanceof Long count) {
                            return count;
                        }
                        return ((Category) row).getId();
                    }
                    if ("getString".equals(method.getName())) {
                        return ((Category) row).getName();
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    @FunctionalInterface
    private interface CheckedOperation {
        void run() throws Exception;
    }

    private static final class StatementCapture {
        private final String sql;
        private final Map<Integer, Object> parameters = new HashMap<>();

        private StatementCapture(String sql) {
            this.sql = sql;
        }
    }
}
