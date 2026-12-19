package com.papertrading.java;

public class Stock {
    String symbol;
    String name;
    double currentPrice;
    double previousPrice;

    public Stock(String symbol, String name, double currentPrice, double previousPrice) {
        this.symbol = symbol;
        this.name = name;
        this.currentPrice = currentPrice;
        this.previousPrice = previousPrice;
    }

    public String getSymbol() {
        return symbol;
    }

    public double getCurrentPrice() {
        return currentPrice;
    }

    public double getPercentageChange() {
        return ((currentPrice - previousPrice) / previousPrice) * 100;
    }
}