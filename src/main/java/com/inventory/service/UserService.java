package com.inventory.service;

import com.inventory.dao.UserDao;
import com.inventory.controller.AuthenticatedSession;
import com.inventory.model.UserSummary;
import com.inventory.model.User;
import com.inventory.util.PasswordHasher;

import java.security.GeneralSecurityException;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Optional;
import java.util.regex.Pattern;

public class UserService {
    private static final Pattern USERNAME_PATTERN =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{2,63}");
    private static final int MIN_PASSWORD_LENGTH = 8;
    private static final int MAX_PASSWORD_LENGTH = 128;
    private static final int DUPLICATE_KEY_ERROR_CODE = 1062;

    private final UserDao userDao;

    public UserService(UserDao userDao) {
        this.userDao = userDao;
    }

    public User registerUser(String username, char[] password, char[] confirmation)
            throws SQLException, GeneralSecurityException {
        String normalizedUsername = validateRegistrationUsername(username);
        validateRegistrationPassword(password);
        if (confirmation == null || !Arrays.equals(password, confirmation)) {
            throw new IllegalArgumentException("Password and confirmation do not match.");
        }

        if (userDao.findByUsername(normalizedUsername).isPresent()) {
            throw new IllegalArgumentException("A user with that username already exists.");
        }

        String passwordHash = PasswordHasher.hash(password);
        try {
            return userDao.saveRegisteredUser(normalizedUsername, passwordHash);
        } catch (SQLException exception) {
            if (hasErrorCode(exception, DUPLICATE_KEY_ERROR_CODE)) {
                throw new IllegalArgumentException(
                        "A user with that username already exists.", exception);
            }
            throw exception;
        }
    }

    public Optional<User> authenticate(String username, char[] password)
            throws SQLException, GeneralSecurityException {
        String normalizedUsername = normalizeRequired(username, "Username");
        requirePassword(password);

        Optional<User> user = userDao.findByUsername(normalizedUsername);
        if (user.isEmpty()) {
            return Optional.empty();
        }

        if (!PasswordHasher.verify(password, user.get().getPasswordHash())) {
            return Optional.empty();
        }

        if (!"ADMIN".equals(user.get().getRole())
                && !"USER".equals(user.get().getRole())) {
            return Optional.empty();
        }

        return user;
    }

    public UserDao.UserPageResult getUsers(
            AuthenticatedSession session,
            String query,
            UserDao.RoleFilter roleFilter,
            int page,
            int pageSize) throws SQLException {
        requireAdmin(session);
        if (roleFilter == null) {
            throw new IllegalArgumentException("Role filter must not be null.");
        }
        return userDao.findPage(query, roleFilter, page, pageSize);
    }

    public Optional<UserSummary> getUserById(
            AuthenticatedSession session,
            long userId) throws SQLException {
        requireAdmin(session);
        if (userId <= 0) {
            throw new IllegalArgumentException("User ID must be positive.");
        }
        return userDao.findSummaryById(userId);
    }

    private void requireAdmin(AuthenticatedSession session) {
        if (session == null) {
            throw new SecurityException("An authenticated session is required.");
        }
        if (session.getUserId() <= 0
                || session.getUsername() == null
                || session.getUsername().isBlank()) {
            throw new SecurityException("The authenticated session is invalid.");
        }
        if (!session.isAdmin()) {
            throw new SecurityException("Only Admin users can view users.");
        }
    }

    private String normalizeRequired(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank.");
        }
        return value.trim();
    }

    private void requirePassword(char[] password) {
        if (password == null || password.length == 0) {
            throw new IllegalArgumentException("Password must not be blank.");
        }
        for (char character : password) {
            if (!Character.isWhitespace(character)) {
                return;
            }
        }
        throw new IllegalArgumentException("Password must not be blank.");
    }

    private String validateRegistrationUsername(String username) {
        if (username == null) {
            throw new IllegalArgumentException(
                    "Username must be 3 to 64 characters using letters, numbers, '.', '_' or '-'.");
        }
        String normalizedUsername = username.trim();
        if (!USERNAME_PATTERN.matcher(normalizedUsername).matches()) {
            throw new IllegalArgumentException(
                    "Username must be 3 to 64 characters using letters, numbers, '.', '_' or '-'.");
        }
        return normalizedUsername;
    }

    private void validateRegistrationPassword(char[] password) {
        requirePassword(password);
        if (password.length < MIN_PASSWORD_LENGTH) {
            throw new IllegalArgumentException(
                    "Password must contain at least " + MIN_PASSWORD_LENGTH + " characters.");
        }
        if (password.length > MAX_PASSWORD_LENGTH) {
            throw new IllegalArgumentException(
                    "Password must not exceed " + MAX_PASSWORD_LENGTH + " characters.");
        }
    }

    private boolean hasErrorCode(SQLException exception, int errorCode) {
        for (SQLException current = exception;
             current != null;
             current = current.getNextException()) {
            if (current.getErrorCode() == errorCode) {
                return true;
            }
        }
        return false;
    }
}
