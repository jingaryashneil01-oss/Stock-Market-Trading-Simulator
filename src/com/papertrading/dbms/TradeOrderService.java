package com.papertrading.dbms;

import java.sql.*;
import java.sql.ResultSet;

public class TradeOrderService {
    public final Connection conn;

    public TradeOrderService(Connection conn) {
        this.conn = conn;
    }

    public synchronized boolean executeBuyOrder(int userId, String symbol, int quantity) {
        if (quantity <= 0) {
            System.out.println("❌ Quantity must be a positive whole number.");
            return false;
        }

        Double currentPrice = getCurrentPrice(symbol);
        if (currentPrice == null) {
            System.out.println("❌ Invalid stock symbol: " + symbol);
            return false;
        }

        return executeBuyAtPrice(userId, symbol, quantity, currentPrice);
    }

    public synchronized boolean executeBuyOrderAtPrice(int userId, String symbol, int quantity, double execPrice) {
        if (quantity <= 0) {
            System.out.println("❌ Quantity must be a positive whole number.");
            return false;
        }
        if (execPrice <= 0) {
            System.out.println("❌ Execution price must be positive.");
            return false;
        }
        if (getCurrentPrice(symbol) == null) {
            System.out.println("❌ Invalid stock symbol: " + symbol);
            return false;
        }

        return executeBuyAtPrice(userId, symbol, quantity, execPrice);
    }

    private boolean executeBuyAtPrice(int userId, String symbol, int quantity, double price) {
        try {
            conn.setAutoCommit(false);

            PreparedStatement userStmt = conn.prepareStatement("SELECT balance FROM users WHERE user_id = ?");
            userStmt.setInt(1, userId);
            ResultSet rsUser = userStmt.executeQuery();

            if (rsUser.next()) {
                double balance = rsUser.getDouble("balance");
                double totalCost = price * quantity;

                if (balance < totalCost) {
                    System.out.println("❌ Insufficient funds! Needed: ₹" + String.format("%.2f", totalCost));
                    conn.rollback();
                    conn.setAutoCommit(true);
                    return false;
                }

                PreparedStatement updateBal = conn.prepareStatement("UPDATE users SET balance = balance - ? WHERE user_id = ?");
                updateBal.setDouble(1, totalCost);
                updateBal.setInt(2, userId);
                updateBal.executeUpdate();

                PreparedStatement checkPort = conn.prepareStatement("SELECT quantity, avg_buy_price FROM portfolio WHERE user_id = ? AND symbol = ?");
                checkPort.setInt(1, userId);
                checkPort.setString(2, symbol);
                ResultSet rsPort = checkPort.executeQuery();

                if (rsPort.next()) {
                    int oldQty = rsPort.getInt("quantity");
                    double oldAvg = rsPort.getDouble("avg_buy_price");
                    int newQty = oldQty + quantity;
                    double newAvg = ((oldQty * oldAvg) + totalCost) / newQty;

                    PreparedStatement updatePort = conn.prepareStatement("UPDATE portfolio SET quantity = ?, avg_buy_price = ? WHERE user_id = ? AND symbol = ?");
                    updatePort.setInt(1, newQty);
                    updatePort.setDouble(2, newAvg);
                    updatePort.setInt(3, userId);
                    updatePort.setString(4, symbol);
                    updatePort.executeUpdate();
                } else {
                    PreparedStatement insertPort = conn.prepareStatement("INSERT INTO portfolio (user_id, symbol, quantity, avg_buy_price) VALUES (?, ?, ?, ?)");
                    insertPort.setInt(1, userId);
                    insertPort.setString(2, symbol);
                    insertPort.setInt(3, quantity);
                    insertPort.setDouble(4, price);
                    insertPort.executeUpdate();
                }

                logTransaction(userId, symbol, "BUY", quantity, price);
                conn.commit();
                conn.setAutoCommit(true);
                System.out.println("✅ Executed Buy: " + quantity + " shares of " + symbol + " @ ₹" + price);
                return true;
            }
            conn.rollback();
            conn.setAutoCommit(true);
        } catch (Exception e) {
            try { conn.rollback(); conn.setAutoCommit(true); } catch (Exception ex) { /* connection likely dead */ }
            System.out.println("❌ " + e.getMessage());
        }
        return false;
    }

    private Double getCurrentPrice(String symbol) {
        String sql = "SELECT current_price FROM stocks WHERE symbol = ?";
        try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setString(1, symbol);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) return rs.getDouble("current_price");
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }

    public synchronized boolean executeSellOrder(int userId, String symbol, int quantityToSell) {
        if (quantityToSell <= 0) {
            System.out.println("❌ Quantity must be a positive whole number.");
            return false;
        }
        try {
            conn.setAutoCommit(false);

            PreparedStatement checkPort = conn.prepareStatement("SELECT quantity FROM portfolio WHERE user_id = ? AND symbol = ?");
            checkPort.setInt(1, userId);
            checkPort.setString(2, symbol);
            ResultSet rsPort = checkPort.executeQuery();

            if (rsPort.next()) {
                int ownedQty = rsPort.getInt("quantity");
                if (ownedQty < quantityToSell) {
                    System.out.println("❌ You only own " + ownedQty + " shares!");
                    conn.rollback();
                    conn.setAutoCommit(true);
                    return false;
                }

                PreparedStatement stockStmt = conn.prepareStatement("SELECT current_price FROM stocks WHERE symbol = ?");
                stockStmt.setString(1, symbol);
                ResultSet rsStock = stockStmt.executeQuery();
                rsStock.next();
                double currentPrice = rsStock.getDouble("current_price");
                double earnings = currentPrice * quantityToSell;

                PreparedStatement updateBal = conn.prepareStatement("UPDATE users SET balance = balance + ? WHERE user_id = ?");
                updateBal.setDouble(1, earnings);
                updateBal.setInt(2, userId);
                updateBal.executeUpdate();

                if (ownedQty == quantityToSell) {
                    PreparedStatement delPort = conn.prepareStatement("DELETE FROM portfolio WHERE user_id = ? AND symbol = ?");
                    delPort.setInt(1, userId);
                    delPort.setString(2, symbol);
                    delPort.executeUpdate();
                } else {
                    PreparedStatement updatePort = conn.prepareStatement("UPDATE portfolio SET quantity = quantity - ? WHERE user_id = ? AND symbol = ?");
                    updatePort.setInt(1, quantityToSell);
                    updatePort.setInt(2, userId);
                    updatePort.setString(3, symbol);
                    updatePort.executeUpdate();
                }

                logTransaction(userId, symbol, "SELL", quantityToSell, currentPrice);
                conn.commit();
                conn.setAutoCommit(true);
                System.out.println("✅ Executed Sell: " + quantityToSell + " shares of " + symbol + " @ ₹" + currentPrice);
                return true;
            } else {
                System.out.println("❌ You don't own any shares of " + symbol);
            }
            conn.rollback();
            conn.setAutoCommit(true);
        } catch (Exception e) {
            try { conn.rollback(); conn.setAutoCommit(true); } catch (Exception ex) { /* connection likely dead */ }
            System.out.println("❌ " + e.getMessage());
        }
        return false;
    }

    private void logTransaction(int userId, String symbol, String type, int qty, double price) throws Exception {
        PreparedStatement logStmt = conn.prepareStatement("INSERT INTO transactions (user_id, symbol, txn_type, quantity, price) VALUES (?, ?, ?, ?, ?)");
        logStmt.setInt(1, userId);
        logStmt.setString(2, symbol);
        logStmt.setString(3, type);
        logStmt.setInt(4, qty);
        logStmt.setDouble(5, price);
        logStmt.executeUpdate();
    }

    // CHANGED: now calls the sp_reset_user_account stored procedure instead
    // of issuing the same 3 statements manually. This method previously
    // existed but nothing in the app called it - MainApp had its own
    // hand-rolled duplicate. That duplicate is now removed in favor of
    // this single, procedure-backed implementation.
    public synchronized boolean resetAccount(int userId) {
        try (CallableStatement cs = conn.prepareCall("{CALL sp_reset_user_account(?)}")) {
            cs.setInt(1, userId);
            cs.execute();
            System.out.println("\n🔄 ACCOUNT RESET SUCCESSFUL! Your wallet is back to ₹1,00,000.00 and holdings are cleared.");
            return true;
        } catch (Exception e) {
            System.out.println("❌ " + e.getMessage());
            return false;
        }
    }
}