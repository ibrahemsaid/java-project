package com.inventory.dao;

import com.inventory.model.UserSummary;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class UserDaoManagementTest {
    @Test
    void usesPreparedSearchRoleCountPaginationAndSafeMapping() throws Exception {
        Capture capture = new Capture();
        UserDao dao = new UserDao(() -> connection(capture));

        UserDao.UserPageResult page = dao.findPage(
                "Demo", UserDao.RoleFilter.USER, 2, 10);

        assertEquals(2, capture.sqlCalls.size());
        assertTrue(capture.sqlCalls.get(0).contains("COUNT(*)"));
        assertEquals("%demo%", capture.parameters.get(1));

        capture.returnList = true;
        page = dao.findPage("Demo", UserDao.RoleFilter.USER, 2, 10);

        assertEquals(21, page.totalItems());
        assertEquals("demo_user", page.users().get(0).username());
        String listSql = capture.sqlCalls.get(capture.sqlCalls.size() - 1);
        assertTrue(listSql.contains("FROM users"));
        assertTrue(listSql.contains("LOWER(username) LIKE"));
        assertTrue(listSql.contains("role = ?"));
        assertTrue(listSql.contains("ORDER BY id ASC"));
        assertTrue(listSql.contains("LIMIT ? OFFSET ?"));
        assertTrue(!listSql.contains("password_hash"));
    }

    @Test
    void detailsAreMappedWithoutPasswordHash() throws Exception {
        Capture capture = new Capture();
        capture.detail = true;
        UserDao dao = new UserDao(() -> connection(capture));

        Optional<UserSummary> result = dao.findSummaryById(42);

        assertTrue(result.isPresent());
        assertEquals(42, result.orElseThrow().id());
        String sql = capture.sqlCalls.get(0);
        assertTrue(sql.contains("id, username, role, created_at"));
        assertTrue(!sql.contains("password_hash"));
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
                        if (sql.contains("COUNT(*)")) {
                            return countResult(capture.returnList ? 21 : 21);
                        }
                        if (capture.detail) {
                            return detailResult();
                        }
                        return listResult();
                    }
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static ResultSet countResult(long count) {
        int[] index = {-1};
        return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, arguments) -> {
                    if ("next".equals(method.getName())) {
                        index[0]++;
                        return index[0] == 0;
                    }
                    if ("getLong".equals(method.getName())) {
                        return count;
                    }
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static ResultSet listResult() {
        int[] index = {-1};
        Map<String, Object> row = new HashMap<>();
        row.put("id", 42L);
        row.put("username", "demo_user");
        row.put("role", "USER");
        row.put("created_at", Timestamp.valueOf("2026-11-28 10:30:00"));
        return resultSet(row, index);
    }

    private static ResultSet detailResult() {
        int[] index = {-1};
        Map<String, Object> row = new HashMap<>();
        row.put("id", 42L);
        row.put("username", "demo_user");
        row.put("role", "USER");
        row.put("created_at", Timestamp.valueOf("2026-11-28 10:30:00"));
        return resultSet(row, index);
    }

    private static ResultSet resultSet(Map<String, Object> row, int[] index) {
        return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, arguments) -> {
                    if ("next".equals(method.getName())) {
                        index[0]++;
                        return index[0] == 0;
                    }
                    if ("getLong".equals(method.getName())) {
                        return ((Number) row.get(arguments[0].toString().toLowerCase()))
                                .longValue();
                    }
                    if ("getString".equals(method.getName())) {
                        return row.get(arguments[0].toString().toLowerCase()).toString();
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
        private final List<String> sqlCalls = new ArrayList<>();
        private final Map<Integer, Object> parameters = new HashMap<>();
        private boolean returnList;
        private boolean detail;
    }
}
