package com.hirelocal.db;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

public class GigNestDB {

    private static final String URL = "jdbc:mysql://"
            + env("MYSQLHOST", "localhost") + ":"
            + env("MYSQLPORT", "3306") + "/"
            + env("MYSQLDATABASE", "gignest_db");
    private static final String USER = env("MYSQLUSER", "root");
    private static final String PASSWORD = env("MYSQLPASSWORD", "");

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return (value == null || value.isEmpty()) ? fallback : value;
    }

    public static Connection getConnection() throws SQLException {
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
            return DriverManager.getConnection(URL, USER, PASSWORD);
        } catch (ClassNotFoundException e) {
            throw new SQLException("MySQL Driver not found", e);
        }
    }
} 