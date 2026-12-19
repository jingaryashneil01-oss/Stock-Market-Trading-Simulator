package com.papertrading.ds;

import com.papertrading.util.ConsoleColors;

import java.sql.*;
import java.util.*;

public class LeaderboardService {
    Connection conn;

    public static class TraderRank {
        String username;
        double netWorth;

        public TraderRank(String username, double netWorth) {
            this.username = username;
            this.netWorth = netWorth;
        }
    }

    public LeaderboardService(Connection conn) {
        this.conn = conn;
    }

    public void displayLeaderboard() {
        PriorityQueue<TraderRank> leaderboardQueue = new PriorityQueue<>(
                (t1, t2) -> Double.compare(t2.netWorth, t1.netWorth)
        );

        try (Statement stmt = conn.createStatement();
             ResultSet rsUsers = stmt.executeQuery("SELECT user_id, username, balance FROM users")) {

            while (rsUsers.next()) {
                int userId = rsUsers.getInt("user_id");
                String username = rsUsers.getString("username");
                double cashBalance = rsUsers.getDouble("balance");

                double stockPortfolioValue = getPortfolioValue(userId);
                double totalNetWorth = cashBalance + stockPortfolioValue;

                leaderboardQueue.add(new TraderRank(username, totalNetWorth));
            }

            System.out.println(ConsoleColors.warn("\n🏆 ================= TRADER LEADERBOARD ================= 🏆"));
            System.out.printf("%-6s %-25s %-15s\n", "Rank", "Trader Username", "Total Net Worth");
            System.out.println("------------------------------------------------------------");

            int rank = 1;
            while (!leaderboardQueue.isEmpty()) {
                TraderRank topTrader = leaderboardQueue.poll();
                System.out.printf("#%-5d %-25s ₹%-15.2f\n", rank++, topTrader.username, topTrader.netWorth);
            }
            System.out.println("------------------------------------------------------------");

        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private double getPortfolioValue(int userId) throws Exception {
        double value = 0;
        String sql = "SELECT p.quantity, s.current_price FROM portfolio p " +
                "JOIN stocks s ON p.symbol = s.symbol WHERE p.user_id = ?";
        try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setInt(1, userId);
            try (ResultSet rs = pstmt.executeQuery()) {
                while (rs.next()) {
                    value += (rs.getInt("quantity") * rs.getDouble("current_price"));
                }
            }
        }
        return value;
    }
}