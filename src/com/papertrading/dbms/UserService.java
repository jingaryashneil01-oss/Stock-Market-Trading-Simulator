package com.papertrading.dbms;

import com.papertrading.util.ConsoleColors;

import java.sql.*;

public class UserService {
    final Connection conn;

    public UserService(Connection conn) {
        this.conn = conn;
    }

    // CHANGED: addUser now takes and stores a password chosen for the new
    // account (by the admin, on the trader's behalf, or by the trader
    // themselves if the admin reads it out to them). Validates both fields
    // independently of MainApp's own pre-checks, since this is a public
    // method that could be called directly by another caller.
    public synchronized Integer addUser(String username, String password) {
        if (username == null || username.trim().isEmpty()) {
            System.out.println("❌ Username cannot be empty.");
            return null;
        }
        username = username.trim();
        if (username.length() > 50) {
            System.out.println("❌ Username must be 50 characters or fewer.");
            return null;
        }
        if (isNumeric(username)) {
            System.out.println("❌ Username cannot be just numbers - it must contain at least one letter.");
            return null;
        }
        if (password == null || password.isEmpty()) {
            System.out.println("❌ Password cannot be empty.");
            return null;
        }
        if (password.length() < 4) {
            System.out.println("❌ Password must be at least 4 characters long.");
            return null;
        }
        if (password.length() > 100) {
            System.out.println("❌ Password must be 100 characters or fewer.");
            return null;
        }

        String checkSql = "SELECT user_id FROM users WHERE username = ?";
        try (PreparedStatement check = conn.prepareStatement(checkSql)) {
            check.setString(1, username);
            try (ResultSet rs = check.executeQuery()) {
                if (rs.next()) {
                    System.out.println("❌ Username '" + username + "' already exists!");
                    return null;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }

        String sql = "INSERT INTO users (username, password, balance) VALUES (?, ?, 100000.00)";
        try (PreparedStatement pstmt = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            pstmt.setString(1, username);
            pstmt.setString(2, password);
            pstmt.executeUpdate();
            try (ResultSet rs = pstmt.getGeneratedKeys()) {
                if (rs.next()) {
                    int newId = rs.getInt(1);
                    System.out.println("✅ New trader account created: " + username
                            + " (ID: " + newId + ") with ₹1,00,000.00 starting balance.");
                    return newId;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }

    // NEW: validates an Admin Panel login attempt against the password
    // stored for the given user ID. Returns false (never throws outward)
    // for a missing user, a wrong password, or any DB error, so the caller
    // can treat every failure the same way without leaking which case
    // occurred (a small security-hygiene habit - it avoids confirming
    // whether a given ID even exists to someone guessing passwords).
    //
    // NOTE: passwords are stored and compared as plain text here, matching
    // the simplicity level of the rest of this project. A production system
    // would hash passwords (e.g. BCrypt) at creation time and compare
    // hashes - never store or compare the raw password.
    public boolean validateCredentials(int userId, String password) {
        if (password == null) return false;
        String sql = "SELECT password FROM users WHERE user_id = ?";
        try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setInt(1, userId);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) {
                    String stored = rs.getString("password");
                    return stored != null && stored.equals(password);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return false;
    }

    public void listUsers() {
        String sql = "SELECT user_id, username, balance FROM users ORDER BY user_id";
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            System.out.println(ConsoleColors.info("\n👥 ALL TRADER ACCOUNTS:"));
            while (rs.next()) {
                System.out.printf("ID: %-4d | %-25s | Balance: ₹%.2f\n",
                        rs.getInt("user_id"), rs.getString("username"), rs.getDouble("balance"));
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void printWalletBalance(int userId) {
        String sql = "SELECT username, balance FROM users WHERE user_id = ?";
        try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setInt(1, userId);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) {
                    String name = rs.getString("username");
                    double bal = rs.getDouble("balance");
                    System.out.println(ConsoleColors.info("\n================================="));
                    System.out.printf("💵 WALLET BALANCE (%s): ₹%.2f\n", name, bal);
                    System.out.println(ConsoleColors.info("================================="));
                } else {
                    System.out.println("❌ User not found!");
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public synchronized boolean depositFunds(int userId, double amount) {
        if (amount <= 0) {
            System.out.println("❌ Amount must be greater than zero.");
            return false;
        }

        String updateSql = "UPDATE users SET balance = balance + ? WHERE user_id = ?";
        try (PreparedStatement pstmt = conn.prepareStatement(updateSql)) {
            pstmt.setDouble(1, amount);
            pstmt.setInt(2, userId);
            int rows = pstmt.executeUpdate();

            if (rows > 0) {
                double newBalance = getUserBalance(userId);
                System.out.printf("✅ Successfully added ₹%.2f to your wallet! New Balance: ₹%.2f\n", amount, newBalance);
                return true;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return false;
    }

    public synchronized boolean withdrawFunds(int userId, double amount) {
        if (amount <= 0) {
            System.out.println("❌ Amount must be greater than zero.");
            return false;
        }

        double currentBalance = getUserBalance(userId);
        if (amount > currentBalance) {
            System.out.printf("❌ Insufficient funds! You requested ₹%.2f, but your wallet balance is ₹%.2f\n", amount, currentBalance);
            return false;
        }

        String updateSql = "UPDATE users SET balance = balance - ? WHERE user_id = ?";
        try (PreparedStatement pstmt = conn.prepareStatement(updateSql)) {
            pstmt.setDouble(1, amount);
            pstmt.setInt(2, userId);
            int rows = pstmt.executeUpdate();

            if (rows > 0) {
                double newBalance = getUserBalance(userId);
                System.out.printf("✅ Successfully withdrawn ₹%.2f from your wallet. New Balance: ₹%.2f\n", amount, newBalance);
                return true;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return false;
    }

    public double getUserBalance(int userId) {
        String sql = "SELECT balance FROM users WHERE user_id = ?";
        try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setInt(1, userId);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) {
                    return rs.getDouble("balance");
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return 0.0;
    }

    // Mirrors MainApp.isNumeric() - kept here too since addUser() is public
    // and could be called directly, bypassing MainApp's own pre-checks.
    private static boolean isNumeric(String str) {
        try {
            Long.parseLong(str);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}