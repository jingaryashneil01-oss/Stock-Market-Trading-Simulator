package com.papertrading.ds;

public class LimitOrder {
    int orderId;
    int userId;
    String symbol;
    double targetPrice;
    int quantity;

    // NEW: captured once, at the moment the order is placed - the stock's
    // current_price at that instant ("ctp"). Used only to determine which
    // direction this order watches; the actual fill still happens at
    // targetPrice exactly (see TradeOrderService.executeBuyOrderAtPrice).
    double referencePriceAtPlacement;

    // NEW: true  -> targetPrice was ABOVE ctp when placed, so this order
    //               triggers when the live price rises to/above targetPrice.
    //       false -> targetPrice was BELOW ctp when placed, so this order
    //               triggers when the live price falls to/below targetPrice.
    // (An order where targetPrice == ctp never reaches this class at all -
    // LimitOrderEngine.placeLimitOrder() executes it immediately instead of
    // queuing it, since the trigger condition is already satisfied.)
    boolean triggerOnRise;

    public LimitOrder(int orderId, int userId, String symbol, double targetPrice, int quantity,
                      double referencePriceAtPlacement, boolean triggerOnRise) {
        this.orderId = orderId;
        this.userId = userId;
        this.symbol = symbol;
        this.targetPrice = targetPrice;
        this.quantity = quantity;
        this.referencePriceAtPlacement = referencePriceAtPlacement;
        this.triggerOnRise = triggerOnRise;
    }

    public int getOrderId() { return orderId; }
    public int getUserId() { return userId; }
    public String getSymbol() { return symbol; }
    public double getTargetPrice() { return targetPrice; }
    public int getQuantity() { return quantity; }
    public double getReferencePriceAtPlacement() { return referencePriceAtPlacement; }
    public boolean isTriggerOnRise() { return triggerOnRise; }

    // NEW: the single source of truth for "has this order's condition been
    // met by the given live price?" - keeps the rise/fall branching in one
    // place instead of duplicated wherever an order is checked.
    public boolean isTriggered(double livePrice) {
        return triggerOnRise ? (livePrice >= targetPrice) : (livePrice <= targetPrice);
    }
}