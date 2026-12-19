package com.papertrading.ds;

import com.papertrading.dbms.TradeOrderService;

import java.sql.*;
import java.util.*;

public class LimitOrderEngine {
    private final Connection conn;
    private final TradeOrderService tradeService;

    // CHANGED: ordering by orderId (insertion order / FIFO) instead of by
    // targetPrice. The old descending-by-targetPrice ordering only made
    // sense when every order needed the price to FALL (highest target =
    // closest to current = triggers soonest). Now that orders can watch for
    // a rise OR a fall, "closest to triggering" isn't a single comparable
    // axis across the whole queue anymore - it depends on each order's own
    // direction and keeps changing as the live price moves. Rather than
    // recompute a dynamic priority every tick, processPendingOrders() below
    // scans every order each tick directly, so the PriorityQueue's ordering
    // here just needs to be *some* stable, sensible order - FIFO is simple
    // and fair (earlier orders get evaluated first if it ever matters, e.g.
    // for logging order).
    private final PriorityQueue<LimitOrder> orderQueue = new PriorityQueue<>(
            Comparator.comparingInt(LimitOrder::getOrderId)
    );

    public LimitOrderEngine(Connection conn, TradeOrderService tradeService) {
        this.conn = conn;
        this.tradeService = tradeService;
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

    // CHANGED: fully reworked for bidirectional limit orders.
    //
    //   1. quantity and targetPrice must still be positive.
    //   2. Look up ctp - the stock's current_price at the moment of placing
    //      this order. This is the reference point that decides direction;
    //      it is NOT re-checked later, only captured once, here.
    //   3. Three cases based on comparing targetPrice to ctp:
    //        targetPrice == ctp -> the trigger condition is already true
    //          right now, so there's nothing to "wait" for - execute the
    //          buy immediately, at exactly targetPrice, and return. No
    //          pending_orders row is ever created for this case.
    //        targetPrice > ctp  -> triggerOnRise = true. This order will
    //          fire once the live price climbs up to (or past) targetPrice.
    //        targetPrice < ctp  -> triggerOnRise = false. This order will
    //          fire once the live price drops down to (or past) targetPrice.
    //      Both of the latter two cases are inserted into pending_orders and
    //      queued for processPendingOrders() to watch on future ticks.
    public synchronized void placeLimitOrder(int userId, String symbol, double targetPrice, int quantity) {
        if (quantity <= 0) {
            System.out.println("❌ Quantity must be a positive whole number.");
            return;
        }
        if (targetPrice <= 0) {
            System.out.println("❌ Target price must be a positive value.");
            return;
        }

        Double ctp = getCurrentPrice(symbol); // "ctp" = current price at placement time
        if (ctp == null) {
            System.out.println("❌ Could not fetch current price for " + symbol + ". Order not placed.");
            return;
        }

        if (targetPrice == ctp) {
            // Scenario: target price is exactly the live price right now -
            // the condition is already satisfied, so fill immediately
            // instead of parking an order that would just trigger on the
            // very next tick anyway.
            System.out.println("\n⚡ Target price ₹" + targetPrice + " matches the current market price exactly - executing immediately.");
            tradeService.executeBuyOrderAtPrice(userId, symbol, quantity, targetPrice);
            return;
        }

        boolean triggerOnRise = targetPrice > ctp;

        String sql = "INSERT INTO pending_orders (user_id, symbol, target_price, quantity) VALUES (?, ?, ?, ?)";
        try (PreparedStatement pstmt = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            pstmt.setInt(1, userId);
            pstmt.setString(2, symbol);
            pstmt.setDouble(3, targetPrice);
            pstmt.setInt(4, quantity);
            pstmt.executeUpdate();

            ResultSet rs = pstmt.getGeneratedKeys();
            if (rs.next()) {
                LimitOrder order = new LimitOrder(rs.getInt(1), userId, symbol, targetPrice, quantity, ctp, triggerOnRise);
                orderQueue.add(order);

                if (triggerOnRise) {
                    System.out.println("\n⏳ LIMIT ORDER PLACED: Buy " + quantity + " " + symbol + " @ ₹" + targetPrice
                            + " (current price ₹" + ctp + ") - will execute once the price RISES to/above ₹" + targetPrice);
                } else {
                    System.out.println("\n⏳ LIMIT ORDER PLACED: Buy " + quantity + " " + symbol + " @ ₹" + targetPrice
                            + " (current price ₹" + ctp + ") - will execute once the price FALLS to/below ₹" + targetPrice);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    // CHANGED: previously only peeked at the single head-of-queue order each
    // tick, which relied on every order sharing one "needs price to fall"
    // direction so the head was always the one closest to triggering. That
    // assumption no longer holds with bidirectional orders, so this now
    // drains the ENTIRE queue every tick, checks each order's own
    // direction-specific condition via LimitOrder.isTriggered(), executes
    // and removes the ones that fire, and re-queues the ones that don't.
    //
    // Note (unchanged from before): if a triggered order's buy fails (e.g.
    // insufficient funds), it is still removed from the in-memory queue but
    // its pending_orders row is left in the DB - this matches the original
    // engine's behavior and isn't something this update changes.
    public synchronized void processPendingOrders() {
        if (orderQueue.isEmpty()) return;

        List<LimitOrder> stillPending = new ArrayList<>();
        LimitOrder order;

        while ((order = orderQueue.poll()) != null) {
            try {
                PreparedStatement pstmt = conn.prepareStatement("SELECT current_price FROM stocks WHERE symbol = ?");
                pstmt.setString(1, order.getSymbol());
                ResultSet rs = pstmt.executeQuery();

                if (rs.next()) {
                    double livePrice = rs.getDouble("current_price");

                    if (order.isTriggered(livePrice)) {
                        String direction = order.isTriggerOnRise() ? "RISEN to/above" : "FALLEN to/below";
                        System.out.println("\n🔔 LIMIT ORDER TRIGGERED for " + order.getSymbol() + " - live price ₹"
                                + livePrice + " has " + direction + " target ₹" + order.getTargetPrice()
                                + " (filling at your exact target price)");

                        boolean success = tradeService.executeBuyOrderAtPrice(
                                order.getUserId(), order.getSymbol(), order.getQuantity(), order.getTargetPrice());
                        if (success) {
                            PreparedStatement delStmt = conn.prepareStatement("DELETE FROM pending_orders WHERE order_id = ?");
                            delStmt.setInt(1, order.getOrderId());
                            delStmt.executeUpdate();
                        }
                        // triggered order is NOT re-added to stillPending, regardless of success
                    } else {
                        stillPending.add(order);
                    }
                } else {
                    // Symbol no longer exists in stocks (shouldn't normally happen) -
                    // keep the order queued rather than silently dropping it.
                    stillPending.add(order);
                }
            } catch (Exception e) {
                e.printStackTrace();
                stillPending.add(order); // don't lose the order on a transient DB error
            }
        }

        orderQueue.addAll(stillPending);
    }
}