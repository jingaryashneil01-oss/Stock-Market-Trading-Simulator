package com.papertrading.java;

import com.papertrading.ds.LimitOrderEngine;
import com.papertrading.dbms.TargetStopLossService;

import java.sql.*;
import java.util.*;

public class PriceSimulationThread implements Runnable {
    LimitOrderEngine limitOrderEngine;
    TargetStopLossService targetStopLossService;
    Connection simConn;
    boolean running = true;
    Random random = new Random();
    private static final double MIN_PRICE = 0.05;

    public PriceSimulationThread(LimitOrderEngine engine, TargetStopLossService targetStopLossService, Connection simConn) {
        this.limitOrderEngine = engine;
        this.targetStopLossService = targetStopLossService;
        this.simConn = simConn;
    }

    public void stopSimulation() {
        this.running = false;
    }

    @Override
    public void run() {
        while (running) {
            try {
                Thread.sleep(5000);
                fluctuatePrices();
                limitOrderEngine.processPendingOrders();
                targetStopLossService.checkAndTriggerOrders();
            } catch (InterruptedException e) {
                System.out.println("Simulation stopped.");
            }
        }
    }

    private void fluctuatePrices() {
        try (Statement stmt = simConn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT symbol, current_price FROM stocks")) {

            while (rs.next()) {
                String symbol = rs.getString("symbol");
                double currentPrice = rs.getDouble("current_price");

                double percentChange = (random.nextDouble() * 4.0) - 2.0;
                double newPrice = currentPrice * (1 + (percentChange / 100));
                newPrice = Math.round(newPrice * 100.0) / 100.0;
                // Without this floor, repeated -2% ticks on a low price could round
                // to 0.00, which trg_validate_stock_price rejects outright - the
                // UPDATE would throw, land silently in the catch block below, and
                // that stock's price would be permanently stuck at its last value.
                newPrice = Math.max(newPrice, MIN_PRICE);

                try (PreparedStatement pstmt = simConn.prepareStatement("UPDATE stocks SET current_price = ? WHERE symbol = ?")) {
                    pstmt.setDouble(1, newPrice);
                    pstmt.setString(2, symbol);
                    pstmt.executeUpdate();
                }
            }
        } catch (Exception e) {
            // Ignored silently during active transactions
        }
    }
}