package com.papertrading.ds;

public class PortfolioItem {
    public String symbol;
    int quantity;
    double avgBuyPrice;
    Double targetPrice;     // nullable, optional
    Double stopLossPrice;   // nullable, optional

    public PortfolioItem(String symbol, int quantity, double avgBuyPrice) {
        this.symbol = symbol;
        this.quantity = quantity;
        this.avgBuyPrice = avgBuyPrice;
    }

    // Overload carrying target/stop-loss state
    public PortfolioItem(String symbol, int quantity, double avgBuyPrice, Double targetPrice, Double stopLossPrice) {
        this.symbol = symbol;
        this.quantity = quantity;
        this.avgBuyPrice = avgBuyPrice;
        this.targetPrice = targetPrice;
        this.stopLossPrice = stopLossPrice;
    }

    public int getQuantity() { return quantity; }
    public double getAvgBuyPrice() { return avgBuyPrice; }
    public Double getTargetPrice() { return targetPrice; }
    public Double getStopLossPrice() { return stopLossPrice; }
    public boolean hasTargetOrStopLoss() { return targetPrice != null || stopLossPrice != null; }

    public double calculateProfitLoss(double currentMarketPrice) {
        return (currentMarketPrice - avgBuyPrice) * quantity;
    }
}