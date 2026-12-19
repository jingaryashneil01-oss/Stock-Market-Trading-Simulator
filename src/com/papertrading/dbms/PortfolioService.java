package com.papertrading.dbms;

import com.papertrading.ds.PortfolioItem;
import com.papertrading.util.ConsoleColors;

import java.sql.*;
import java.util.*;

public class PortfolioService {
    Connection conn;
    Map<String, PortfolioItem> holdingsMap = new HashMap<>();

    public PortfolioService(Connection conn) {
        this.conn = conn;
    }

    public void printUserPortfolio(int userId) {
        holdingsMap.clear();
        double totalValue = 0;
        double totalPL = 0;

        try {
            PreparedStatement balStmt = conn.prepareStatement("SELECT balance FROM users WHERE user_id = ?");
            balStmt.setInt(1, userId);
            ResultSet rsBal = balStmt.executeQuery();
            if (rsBal.next()) {
                System.out.printf("\n💰 AVAILABLE CASH BALANCE: ₹%.2f\n", rsBal.getDouble("balance"));
            }

            String sql = "SELECT p.symbol, p.quantity, p.avg_buy_price, p.target_price, p.stop_loss_price, s.current_price " +
                    "FROM portfolio p JOIN stocks s ON p.symbol = s.symbol WHERE p.user_id = ?";
            PreparedStatement pstmt = conn.prepareStatement(sql);
            pstmt.setInt(1, userId);
            ResultSet rs = pstmt.executeQuery();

            System.out.println(ConsoleColors.info("=========================================== YOUR PORTFOLIO ==========================================="));
            System.out.printf("%-12s %-8s %-12s %-12s %-14s %-12s %-12s\n",
                    "Symbol", "Qty", "Avg Buy", "Current", "Live P/L (₹)", "Target", "Stop-Loss");
            System.out.println("---------------------------------------------------------------------------------------------------");

            while (rs.next()) {
                String symbol = rs.getString("symbol");
                int qty = rs.getInt("quantity");
                double avgPrice = rs.getDouble("avg_buy_price");
                double currentPrice = rs.getDouble("current_price");

                Double targetPrice = rs.getObject("target_price") != null ? rs.getDouble("target_price") : null;
                Double stopLossPrice = rs.getObject("stop_loss_price") != null ? rs.getDouble("stop_loss_price") : null;

                PortfolioItem item = new PortfolioItem(symbol, qty, avgPrice, targetPrice, stopLossPrice);
                holdingsMap.put(symbol, item);

                double pl = item.calculateProfitLoss(currentPrice);
                totalPL += pl;
                totalValue += (qty * currentPrice);

                String targetStr = targetPrice != null ? String.format("₹%.2f", targetPrice) : "—";
                String stopLossStr = stopLossPrice != null ? String.format("₹%.2f", stopLossPrice) : "—";

                System.out.printf("%-12s %-8d ₹%-11.2f ₹%-11.2f %s₹%-11.2f %-12s %-12s\n",
                        symbol, qty, avgPrice, currentPrice, (pl >= 0 ? "+" : ""), pl, targetStr, stopLossStr);
            }
            System.out.println("---------------------------------------------------------------------------------------------------");
            System.out.printf("Total Holdings Value: ₹%.2f | Net Unrealized P/L: %s₹%.2f\n",
                    totalValue, (totalPL >= 0 ? "+" : ""), totalPL);

        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}