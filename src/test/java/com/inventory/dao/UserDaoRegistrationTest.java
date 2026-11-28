package com.inventory.dao;

import com.inventory.model.User;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

public final class UserDaoRegistrationTest {
    @Test
    void savesRegisteredUsersAsUserAndBindsParameters() throws SQLException {
        List<StatementCapture> statements = new ArrayList<>();
        UserDao dao = new UserDao(() -> connection(statements));

        User user = dao.saveRegisteredUser("demo_user", "hashed-password");

        require("USER".equals(user.getRole()), "DAO assigns the USER role.");
        require(user.getId() == 42, "DAO returns the generated user ID.");
        require(statements.size() == 2, "Insert and created_at lookup use prepared statements.");
        StatementCapture insert = statements.get(0);
        require("INSERT INTO users (username, password_hash, role) VALUES (?, ?, ?)"
                        .equals(insert.sql),
                "Registration uses a parameterized user insert.");
        require(insert.generatedKeysRequested,
                "Registration requests the generated key.");
        require("demo_user".equals(insert.parameters.get(1))
                        && "hashed-password".equals(insert.parameters.get(2))
                        && "USER".equals(insert.parameters.get(3)),
                "Username, password hash, and fixed USER role are bound in order.");
        StatementCapture createdAtLookup = statements.get(1);
        require("SELECT created_at FROM users WHERE id = ?".equals(createdAtLookup.sql)
                        && Long.valueOf(42).equals(createdAtLookup.parameters.get(1)),
                "Created timestamp lookup binds the generated ID.");
        System.out.println("UserDaoRegistrationTest passed.");
    }

    private static Connection connection(List<StatementCapture> captures) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class},
                (proxy, method, arguments) -> {
                    if ("prepareStatement".equals(method.getName())) {
                        StatementCapture capture = new StatementCapture(
                                (String) arguments[0],
                                arguments.length > 1
                                        && Integer.valueOf(Statement.RETURN_GENERATED_KEYS)
                                                .equals(arguments[1]));
                        captures.add(capture);
                        return statement(capture);
                    }
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static PreparedStatement statement(StatementCapture capture) {
        return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[] {PreparedStatement.class},
                (proxy, method, arguments) -> {
                    if (method.getName().startsWith("set")) {
                        capture.parameters.put((Integer) arguments[0], arguments[1]);
                        return null;
                    }
                    if ("executeUpdate".equals(method.getName())) {
                        return 1;
                    }
                    if ("getGeneratedKeys".equals(method.getName())) {
                        return resultSet(42L);
                    }
                    if ("executeQuery".equals(method.getName())) {
                        return resultSet(Timestamp.valueOf("2026-01-02 03:04:05"));
                    }
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static ResultSet resultSet(Object value) {
        AtomicBoolean firstRow = new AtomicBoolean(true);
        return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[] {ResultSet.class},
                (proxy, method, arguments) -> {
                    if ("next".equals(method.getName())) {
                        return firstRow.getAndSet(false);
                    }
                    if ("getLong".equals(method.getName())) {
                        return value;
                    }
                    if ("getTimestamp".equals(method.getName())) {
                        return value;
                    }
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
        System.out.println("PASS: " + message);
    }

    private static final class StatementCapture {
        private final String sql;
        private final Map<Integer, Object> parameters = new HashMap<>();
        private final boolean generatedKeysRequested;

        private StatementCapture(String sql, boolean generatedKeysRequested) {
            this.sql = sql;
            this.generatedKeysRequested = generatedKeysRequested;
        }
    }
}
