package com.papertrading.dbms;

import com.papertrading.ds.PortfolioItem;

import java.sql.*;
import java.util.*;

public class TargetStopLossService {
    private final Connection conn;
    private final TradeOrderService tradeService;

    public TargetStopLossService(Connection conn, TradeOrderService tradeService) {
        this.conn = conn;
        this.tradeService = tradeService;
    }

    public boolean ownsStock(int userId, String symbol) {
        String sql = "SELECT quantity FROM portfolio WHERE user_id = ? AND symbol = ?";
        try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setInt(1, userId);
            pstmt.setString(2, symbol);
            try (ResultSet rs = pstmt.executeQuery()) {
                return rs.next() && rs.getInt("quantity") > 0;
            }
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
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

    public synchronized boolean setTargetStopLoss(int userId, String symbol, Double targetPrice, Double stopLossPrice) {
        if (!ownsStock(userId, symbol)) {
            System.out.println("❌ You must own shares of " + symbol + " to set a target/stop-loss.");
            return false;
        }
        if (targetPrice == null && stopLossPrice == null) {
            System.out.println("⚠️ No target or stop-loss provided. Nothing changed.");
            return false;
        }

        Double currentPrice = getCurrentPrice(symbol);
        if (currentPrice == null) {
            System.out.println("❌ Could not fetch current price for " + symbol + ". Try again.");
            return false;
        }

        boolean targetValid = targetPrice != null && targetPrice > currentPrice;
        // "stopLossPrice > 0" added - without it, a negative stop-loss (e.g. -50)
        // always satisfies "stopLossPrice < currentPrice" since currentPrice is
        // always positive, so it would be accepted as "valid" despite being nonsensical
        boolean stopLossValid = stopLossPrice != null && stopLossPrice > 0 && stopLossPrice < currentPrice;

        if (targetPrice != null && !targetValid) {
            System.out.println("❌ Target Price (₹" + targetPrice + ") must be ABOVE the current price (₹"
                    + currentPrice + "). Skipping target.");
        }
        if (stopLossPrice != null && !stopLossValid) {
            if (stopLossPrice <= 0) {
                System.out.println("❌ Stop-Loss Price must be a positive value. Skipping stop-loss.");
            } else {
                System.out.println("❌ Stop-Loss Price (₹" + stopLossPrice + ") must be BELOW the current price (₹"
                        + currentPrice + "). Skipping stop-loss.");
            }
        }

        if (!targetValid && !stopLossValid) {
            System.out.println("⚠️ Neither value was valid. Nothing was updated.");
            return false;
        }

        StringBuilder sql = new StringBuilder("UPDATE portfolio SET ");
        List<Double> params = new ArrayList<>();
        boolean first = true;

        if (targetValid) {
            sql.append("target_price = ?");
            params.add(targetPrice);
            first = false;
        }
        if (stopLossValid) {
            if (!first) sql.append(", ");
            sql.append("stop_loss_price = ?");
            params.add(stopLossPrice);
        }
        sql.append(" WHERE user_id = ? AND symbol = ?");

        try (PreparedStatement pstmt = conn.prepareStatement(sql.toString())) {
            int idx = 1;
            for (Double val : params) {
                pstmt.setDouble(idx++, val);
            }
            pstmt.setInt(idx++, userId);
            pstmt.setString(idx, symbol);
            pstmt.executeUpdate();

            StringBuilder confirmation = new StringBuilder("✅ Updated for " + symbol + ":");
            if (targetValid) confirmation.append(" Target = ₹").append(targetPrice);
            if (stopLossValid) confirmation.append(" | Stop-Loss = ₹").append(stopLossPrice);
            System.out.println(confirmation);
            return true;
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }

    public List<PortfolioItem> getUserHoldings(int userId) {
        List<PortfolioItem> list = new ArrayList<>();
        String sql = "SELECT symbol, quantity, avg_buy_price, target_price, stop_loss_price FROM portfolio WHERE user_id = ?";
        try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setInt(1, userId);
            try (ResultSet rs = pstmt.executeQuery()) {
                while (rs.next()) {
                    Double target = rs.getObject("target_price") != null ? rs.getDouble("target_price") : null;
                    Double stopLoss = rs.getObject("stop_loss_price") != null ? rs.getDouble("stop_loss_price") : null;
                    list.add(new PortfolioItem(rs.getString("symbol"), rs.getInt("quantity"),
                            rs.getDouble("avg_buy_price"), target, stopLoss));
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return list;
    }

    public synchronized void checkAndTriggerOrders() {
        String sql = "SELECT p.user_id, p.symbol, p.quantity, p.target_price, p.stop_loss_price, s.current_price " +
                "FROM portfolio p JOIN stocks s ON p.symbol = s.symbol " +
                "WHERE p.target_price IS NOT NULL OR p.stop_loss_price IS NOT NULL";

        List<Object[]> toTrigger = new ArrayList<>();

        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {

            while (rs.next()) {
                int userId = rs.getInt("user_id");
                String symbol = rs.getString("symbol");
                int quantity = rs.getInt("quantity");
                double currentPrice = rs.getDouble("current_price");

                Object targetObj = rs.getObject("target_price");
                Object stopLossObj = rs.getObject("stop_loss_price");

                if (targetObj != null && currentPrice >= rs.getDouble("target_price")) {
                    toTrigger.add(new Object[]{userId, symbol, quantity, "TARGET HIT", currentPrice});
                } else if (stopLossObj != null && currentPrice <= rs.getDouble("stop_loss_price")) {
                    toTrigger.add(new Object[]{userId, symbol, quantity, "STOP-LOSS HIT", currentPrice});
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            return;
        }

        for (Object[] trig : toTrigger) {
            int userId = (int) trig[0];
            String symbol = (String) trig[1];
            int quantity = (int) trig[2];
            String reason = (String) trig[3];
            double price = (double) trig[4];

            System.out.println("\n🎯 " + reason + " for User#" + userId + " on " + symbol + " @ ₹" + price);
            boolean sold = tradeService.executeSellOrder(userId, symbol, quantity);
            if (sold) {
                clearTargetStopLoss(userId, symbol);
            }
        }
    }

    private void clearTargetStopLoss(int userId, String symbol) {
        String sql = "UPDATE portfolio SET target_price = NULL, stop_loss_price = NULL WHERE user_id = ? AND symbol = ?";
        try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setInt(1, userId);
            pstmt.setString(2, symbol);
            pstmt.executeUpdate();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}