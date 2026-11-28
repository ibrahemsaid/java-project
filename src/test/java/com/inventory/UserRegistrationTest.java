package com.inventory;

import com.inventory.dao.UserDao;
import com.inventory.model.User;
import com.inventory.service.UserService;
import com.inventory.util.PasswordHasher;

import java.security.GeneralSecurityException;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

public final class UserRegistrationTest {
    @Test
    void registrationCreatesUserAccountsWithoutAutomaticAuthentication() throws Exception {
        InMemoryUserDao dao = new InMemoryUserDao();
        CountingUserService service = new CountingUserService(dao);
        char[] password = "Register-Test-Password-21!".toCharArray();
        char[] confirmation = password.clone();
        char[] mismatch = "Different-Test-Password-21!".toCharArray();
        char[] roleTestPassword = "Role-Test-Password-21!".toCharArray();
        try {
            User registered = service.registerUser("  alice_21  ", password, confirmation);
            require("alice_21".equals(registered.getUsername()), "Username is normalized.");
            require("USER".equals(registered.getRole()), "Registration assigns USER.");
            require(registered.getPasswordHash() != null
                            && !registered.getPasswordHash()
                                    .contentEquals(java.nio.CharBuffer.wrap(password)),
                    "Stored password is not plaintext.");
            require(PasswordHasher.verify(password, registered.getPasswordHash()),
                    "Stored hash verifies with the existing PasswordHasher.");
            require(Arrays.equals(password, confirmation),
                    "Registration does not mutate caller-owned password arrays.");
            require(service.authenticationCalls == 0,
                    "Registration does not authenticate the new account.");
            require(!hasRoleParameter(),
                    "Registration API has no caller-supplied role parameter.");

            expectIllegalArgument(
                    () -> service.registerUser("ALICE_21", password, confirmation),
                    "Duplicate username is rejected case-insensitively.");
            expectIllegalArgument(
                    () -> service.registerUser("new_user", password, mismatch),
                    "Password mismatch is rejected.");
            expectIllegalArgument(
                    () -> service.registerUser("ab", password, confirmation),
                    "Invalid short username is rejected.");
            expectIllegalArgument(
                    () -> service.registerUser("invalid user", password, confirmation),
                    "Invalid username characters are rejected.");
            expectIllegalArgument(
                    () -> service.registerUser("a".repeat(65), password, confirmation),
                    "Username exceeding the schema limit is rejected.");
            expectIllegalArgument(
                    () -> service.registerUser("new_user", "short12".toCharArray(),
                            "short12".toCharArray()),
                    "Short passwords are rejected.");
            expectIllegalArgument(
                    () -> service.registerUser("new_user", "x".repeat(129).toCharArray(),
                            "x".repeat(129).toCharArray()),
                    "Overlong passwords are rejected.");

            dao.failNextInsertWithDuplicate = true;
            expectIllegalArgument(
                    () -> service.registerUser("racing_user", password, confirmation),
                    "Concurrent duplicate insert is safely rejected.");

            Optional<User> authenticated = service.authenticate("alice_21", password);
            require(authenticated.isPresent()
                            && authenticated.get().getId() == registered.getId(),
                    "Existing authentication accepts the registered password.");
            require(service.authenticationCalls == 1,
                    "Authentication remains a separate explicit operation.");
            verifyStoredRolesAreValidated(dao, service, roleTestPassword);
            System.out.println("UserRegistrationTest passed.");
        } finally {
            Arrays.fill(password, '\0');
            Arrays.fill(confirmation, '\0');
            Arrays.fill(mismatch, '\0');
            Arrays.fill(roleTestPassword, '\0');
        }
    }

    private static void verifyStoredRolesAreValidated(
            InMemoryUserDao dao, UserService service, char[] password)
            throws GeneralSecurityException, SQLException {
        String passwordHash = PasswordHasher.hash(password);
        dao.addUser(new User(100, "admin_role", passwordHash, "ADMIN", null));
        dao.addUser(new User(101, "user_role", passwordHash, "USER", null));
        dao.addUser(new User(102, "null_role", passwordHash, null, null));
        dao.addUser(new User(103, "blank_role", passwordHash, " ", null));
        dao.addUser(new User(104, "unknown_role", passwordHash, "MANAGER", null));

        require(service.authenticate("admin_role", password).isPresent(),
                "Authentication accepts the ADMIN role.");
        require(service.authenticate("user_role", password).isPresent(),
                "Authentication accepts the USER role.");
        require(service.authenticate("null_role", password).isEmpty(),
                "Authentication rejects a null stored role.");
        require(service.authenticate("blank_role", password).isEmpty(),
                "Authentication rejects a blank stored role.");
        require(service.authenticate("unknown_role", password).isEmpty(),
                "Authentication rejects an unknown stored role.");
    }

    private static boolean hasRoleParameter() {
        return Arrays.stream(UserService.class.getDeclaredMethods())
                .filter(method -> "registerUser".equals(method.getName()))
                .anyMatch(method -> Arrays.asList(method.getParameterTypes())
                        .contains(String.class)
                        && method.getParameterCount() == 3
                        && method.getParameterTypes()[2] == String.class);
    }

    private static void expectIllegalArgument(
            CheckedOperation operation, String message) throws Exception {
        try {
            operation.run();
        } catch (IllegalArgumentException expected) {
            System.out.println("PASS: " + message);
            return;
        }
        throw new AssertionError(message);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
        System.out.println("PASS: " + message);
    }

    @FunctionalInterface
    private interface CheckedOperation {
        Object run() throws Exception;
    }

    private static final class CountingUserService extends UserService {
        private int authenticationCalls;

        private CountingUserService(UserDao userDao) {
            super(userDao);
        }

        @Override
        public Optional<User> authenticate(String username, char[] password)
                throws SQLException, GeneralSecurityException {
            authenticationCalls++;
            return super.authenticate(username, password);
        }
    }

    private static final class InMemoryUserDao extends UserDao {
        private final Map<String, User> users = new HashMap<>();
        private long nextId = 1;
        private boolean failNextInsertWithDuplicate;

        private void addUser(User user) {
            users.put(user.getUsername(), user);
        }

        @Override
        public Optional<User> findByUsername(String username) {
            return users.values().stream()
                    .filter(user -> user.getUsername().equalsIgnoreCase(username))
                    .findFirst();
        }

        @Override
        public User saveRegisteredUser(String username, String passwordHash)
                throws SQLException {
            if (failNextInsertWithDuplicate) {
                failNextInsertWithDuplicate = false;
                throw new SQLException("Duplicate username.", "23000", 1062);
            }
            User user = new User(username, passwordHash, "USER");
            user.setId(nextId++);
            users.put(username, user);
            return user;
        }
    }
}
