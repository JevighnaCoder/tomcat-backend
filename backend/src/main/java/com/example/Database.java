package com.example;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

final class Database {
    private Database() {
    }

    static Connection connection() throws SQLException {
        String url = System.getenv("DATABASE_URL");
        String user = System.getenv("DATABASE_USER");
        String password = System.getenv("DATABASE_PASSWORD");
        if (url == null || url.isBlank() || user == null || password == null) {
            throw new SQLException("Set DATABASE_URL, DATABASE_USER, and DATABASE_PASSWORD.");
        }
        try {
            Class.forName("org.postgresql.Driver", true,
                    Thread.currentThread().getContextClassLoader());
        } catch (ClassNotFoundException exception) {
            throw new SQLException("PostgreSQL JDBC driver is unavailable.", exception);
        }
        return DriverManager.getConnection(url, user, password);
    }
}
