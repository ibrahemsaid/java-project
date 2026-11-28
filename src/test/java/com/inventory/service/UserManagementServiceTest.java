package com.inventory.service;

import com.inventory.controller.AuthenticatedSession;
import com.inventory.dao.UserDao;
import com.inventory.model.UserSummary;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class UserManagementServiceTest {
    private static final AuthenticatedSession ADMIN =
            authenticatedSession(1, "admin", "ADMIN");
    private static final AuthenticatedSession USER =
            authenticatedSession(2, "cashier", "USER");

    @Test
    void adminCanListAndViewUserSummaries() throws SQLException {
        AtomicInteger listCalls = new AtomicInteger();
        AtomicInteger detailCalls = new AtomicInteger();
        UserSummary summary = new UserSummary(
                42, "demo_user", "USER", LocalDateTime.of(2026, 11, 28, 10, 30));
        UserService service = new UserService(new UserDao() {
            @Override
            public UserPageResult findPage(
                    String query,
                    RoleFilter roleFilter,
                    int page,
                    int pageSize) {
                listCalls.incrementAndGet();
                assertEquals("demo", query);
                assertEquals(RoleFilter.USER, roleFilter);
                assertEquals(2, page);
                assertEquals(20, pageSize);
                return new UserPageResult(List.of(summary), 21);
            }

            @Override
            public Optional<UserSummary> findSummaryById(long id) {
                detailCalls.incrementAndGet();
                assertEquals(42, id);
                return Optional.of(summary);
            }
        });

        UserDao.UserPageResult page = service.getUsers(
                ADMIN, "demo", UserDao.RoleFilter.USER, 2, 20);
        Optional<UserSummary> detail = service.getUserById(ADMIN, 42);

        assertEquals(21, page.totalItems());
        assertEquals("demo_user", page.users().get(0).username());
        assertEquals(summary, detail.orElseThrow());
        assertEquals(1, listCalls.get());
        assertEquals(1, detailCalls.get());
    }

    @Test
    void nullAndUserSessionsAreRejectedBeforeDaoAccess() {
        AtomicInteger daoCalls = new AtomicInteger();
        UserService service = new UserService(new UserDao() {
            @Override
            public UserPageResult findPage(
                    String query,
                    RoleFilter roleFilter,
                    int page,
                    int pageSize) {
                daoCalls.incrementAndGet();
                return new UserPageResult(List.of(), 0);
            }

            @Override
            public Optional<UserSummary> findSummaryById(long id) {
                daoCalls.incrementAndGet();
                return Optional.empty();
            }
        });

        assertThrows(SecurityException.class,
                () -> service.getUsers(null, "", UserDao.RoleFilter.ALL, 1, 20));
        assertThrows(SecurityException.class,
                () -> service.getUsers(USER, "", UserDao.RoleFilter.ALL, 1, 20));
        assertThrows(SecurityException.class,
                () -> service.getUserById(null, 42));
        assertThrows(SecurityException.class,
                () -> service.getUserById(USER, 42));
        assertEquals(0, daoCalls.get());
    }

    @Test
    void invalidAdminSessionAndUserIdAreRejectedBeforeDaoAccess() {
        AtomicInteger daoCalls = new AtomicInteger();
        UserService service = new UserService(new UserDao() {
            @Override
            public Optional<UserSummary> findSummaryById(long id) {
                daoCalls.incrementAndGet();
                return Optional.empty();
            }
        });

        AuthenticatedSession invalid = authenticatedSession(1, "invalid", "ADMIN");
        try {
            Field userId = AuthenticatedSession.class.getDeclaredField("userId");
            userId.setAccessible(true);
            userId.setLong(invalid, 0);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }

        assertThrows(SecurityException.class,
                () -> service.getUserById(invalid, 42));
        assertThrows(IllegalArgumentException.class,
                () -> service.getUserById(ADMIN, 0));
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
}
