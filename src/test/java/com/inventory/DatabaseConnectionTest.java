package com.inventory;

import com.inventory.util.DatabaseConnection;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database-integration")
public final class DatabaseConnectionTest {
    @Test
    void connectsToTheConfiguredDatabase() throws SQLException {
        try (Connection connection = DatabaseConnection.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT VERSION(), DATABASE()")) {
            if (!resultSet.next()) {
                throw new SQLException("The version and database query returned no result.");
            }
        }
    }
}
