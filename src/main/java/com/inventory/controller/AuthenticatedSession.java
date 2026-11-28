package com.inventory.controller;

public final class AuthenticatedSession {
    private final long userId;
    private final String username;
    private final String role;

    AuthenticatedSession(long userId, String username, String role) {
        if (userId <= 0) {
            throw new IllegalArgumentException("Authenticated user ID must be positive.");
        }
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("Authenticated username must not be blank.");
        }
        if (!"ADMIN".equals(role) && !"USER".equals(role)) {
            throw new IllegalArgumentException("Authenticated role is invalid.");
        }
        this.userId = userId;
        this.username = username.strip();
        this.role = role;
    }

    public long getUserId() {
        return userId;
    }

    public String getUsername() {
        return username;
    }

    public String getRole() {
        return role;
    }

    public boolean isAdmin() {
        return "ADMIN".equals(role);
    }
}
