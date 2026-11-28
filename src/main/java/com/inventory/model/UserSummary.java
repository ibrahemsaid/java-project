package com.inventory.model;

import java.time.LocalDateTime;

public record UserSummary(
        long id,
        String username,
        String role,
        LocalDateTime createdAt) {
}
