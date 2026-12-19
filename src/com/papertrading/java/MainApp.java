package com.papertrading.java;

import com.papertrading.ds.LimitOrderEngine;
import com.papertrading.ds.LeaderboardService;
import com.papertrading.ds.PortfolioItem;
import com.papertrading.dbms.TradeOrderService;
import com.papertrading.dbms.PortfolioService;
import com.papertrading.dbms.TargetStopLossService;
import com.papertrading.dbms.UserService;
import com.papertrading.dbms.DatabaseSetup;
import com.papertrading.util.ConsoleColors;

import java.sql.*;
import java.util.*;

public class MainApp {
    public static void main(String[] args) {
        String rootUrl = "jdbc:mysql://localhost:3306/";
        String appUrl = "jdbc:mysql://localhost:3306/paper_trading";
        String user = "root";
        String pass = "";

        try {
            try (Connection rootConn = DriverManager.getConnection(rootUrl, user, pass)) {
                DatabaseSetup.initializeDatabase(rootConn);
            }

            Connection userConn = DriverManager.getConnection(appUrl, user, pass);
            Connection simConn = DriverManager.getConnection(appUrl, user, pass);

            TradeOrderService tradeService = new TradeOrderService(userConn);
            LimitOrderEngine limitEngine = new LimitOrderEngine(userConn, tradeService);
            PortfolioService portfolioService = new PortfolioService(userConn);
            LeaderboardService leaderboardService = new LeaderboardService(userConn);
            TargetStopLossService targetStopLossService = new TargetStopLossService(userConn, tradeService);
            UserService userService = new UserService(userConn);

            PriceSimulationThread simThread = new PriceSimulationThread(limitEngine, targetStopLossService, simConn);
            Thread backgroundThread = new Thread(simThread);
            backgroundThread.setDaemon(true);
            backgroundThread.start();

            System.out.println("\n📈 LIVE TRADING ENGINE STARTED! Market prices update in real-time.");

            Scanner scanner = new Scanner(System.in);

            // ================= ADMIN PANEL (program entry point) =================
            // NEW: the app always starts here now, not in the trading terminal.
            // The admin either logs an existing trader in (ID + password), which
            // hands control to that trader's User Panel until they log out, or
            // creates a brand-new trader account, or exits the whole application.
            while (true) {
                printAdminMenu();
                int adminChoice;
                try {
                    adminChoice = Integer.parseInt(scanner.nextLine());
                } catch (NumberFormatException e) {
                    continue;
                }

                switch (adminChoice) {
                    case 1:
                        handleAdminLogin(scanner, userConn, userService, tradeService, limitEngine,
                                portfolioService, leaderboardService, targetStopLossService);
                        break;

                    case 2:
                        handleAddNewTrader(scanner, userService);
                        break;

                    case 3:
                        simThread.stopSimulation();
                        userConn.close();
                        simConn.close();
                        System.out.println(ConsoleColors.success("\n👋 Exiting... Happy Trading!"));
                        scanner.close();
                        System.exit(0);
                        break;

                    default:
                        System.out.println("⚠️ Invalid choice. Select 1 to 3.");
                }
            }
        } catch (Exception e) {
            System.err.println("Database error in main: " + e.getMessage());
        }
    }

    private static void printAdminMenu() {
        System.out.println(ConsoleColors.admin("\n========= 🛡️  ADMIN PANEL ========="));
        System.out.println("1. Login (switch active user)");
        System.out.println("2. Add New Trader Account ➕");
        System.out.println("3. Exit");
        System.out.print("👉 Select Option (1-3): ");
    }

    // NEW: Prompts for a User ID + password, validates against the users
    // table via UserService.validateCredentials(), and - only if correct -
    // hands control to that trader's User Panel loop until they log out.
    private static void handleAdminLogin(Scanner scanner, Connection userConn, UserService userService,
                                         TradeOrderService tradeService, LimitOrderEngine limitEngine,
                                         PortfolioService portfolioService, LeaderboardService leaderboardService,
                                         TargetStopLossService targetStopLossService) {
        System.out.print("Enter User ID to switch active user: ");
        Integer loginId = readOptionalInt(scanner.nextLine());
        if (loginId == null) {
            System.out.println("❌ Please enter a valid numeric User ID.");
            return;
        }

        String username = getUsername(userConn, loginId);
        if (username == null) {
            System.out.println("❌ User ID not found!");
            return;
        }

        System.out.print("Enter Password: ");
        String password = scanner.nextLine();

        if (!userService.validateCredentials(loginId, password)) {
            System.out.println("❌ Incorrect password for '" + username + "'.");
            return;
        }

        System.out.println(ConsoleColors.success("✅ Login successful! Welcome, " + username + "."));
        runUserPanel(scanner, loginId, userConn, tradeService, limitEngine, userService,
                portfolioService, leaderboardService, targetStopLossService);
    }

    // NEW: Prompts for a new username and a self-chosen password (entered
    // twice, to catch typos), validates both at this UI layer, then
    // delegates to UserService.addUser() which independently re-validates
    // everything (defense-in-depth). The account is created but NOT
    // automatically logged into - login still happens separately via
    // Admin Panel option 1, using the ID printed here.
    private static void handleAddNewTrader(Scanner scanner, UserService userService) {
        System.out.print("Enter new trader's username: ");
        String newUsername = scanner.nextLine().trim();
        if (newUsername.isEmpty()) {
            System.out.println("❌ Username cannot be empty.");
            return;
        } else if (newUsername.length() > 50) {
            System.out.println("❌ Username must be 50 characters or fewer.");
            return;
        } else if (isNumeric(newUsername)) {
            System.out.println("❌ Username cannot be just numbers - it must contain at least one letter.");
            return;
        }

        System.out.print("Set a password for this account (min 4 characters): ");
        String password = scanner.nextLine();
        if (password.length() < 4) {
            System.out.println("❌ Password must be at least 4 characters long. Account not created.");
            return;
        }

        System.out.print("Confirm password: ");
        String confirmPassword = scanner.nextLine();
        if (!password.equals(confirmPassword)) {
            System.out.println("❌ Passwords do not match. Account not created.");
            return;
        }

        Integer newId = userService.addUser(newUsername, password);
        if (newId != null) {
            System.out.println("ℹ️  The trader can now log in from the Admin Panel using ID "
                    + newId + " and the password they just set.");
        }
    }

    // ================= USER PANEL (post-login) =================
    // CHANGED: this used to be the top-level loop in main(). It's now a
    // sub-loop entered only after a successful admin login, and it runs
    // until the trader chooses "Logout" (option 9), at which point control
    // returns to the Admin Panel loop. "Switch Active User" and "Add New
    // Trader Account" have moved to the Admin Panel and no longer appear here.
    private static void runUserPanel(Scanner scanner, int currentUserId, Connection userConn,
                                     TradeOrderService tradeService, LimitOrderEngine limitEngine,
                                     UserService userService, PortfolioService portfolioService,
                                     LeaderboardService leaderboardService,
                                     TargetStopLossService targetStopLossService) {
        boolean loggedIn = true;
        while (loggedIn) {
            String currentUsername = getUsername(userConn, currentUserId);
            System.out.println(ConsoleColors.user("\n========= 📊 TRADING TERMINAL (Active User: "
                    + currentUsername + " | ID: " + currentUserId + ") ========="));
            printLiveMarket(userConn);
            System.out.println("1. Buy Stock (Market Order)");
            System.out.println("2. Sell Stock (Market Order)");
            System.out.println("3. Place Auto-Buy Limit Order (PriorityQueue)");
            System.out.println("4. Set / Update Target & Stop-Loss 🎯");
            System.out.println("5. View My Portfolio & Live P/L");
            System.out.println("6. View Trader Leaderboard 🏆");
            System.out.println("7. Wallet Management (Balance / Deposit / Withdraw) 💵");
            System.out.println("8. Reset My Account Balance (Back to ₹1,00,000) 🔄");
            System.out.println("9. Logout 🔒");
            System.out.print("👉 Select Option (1-9): ");

            int choice;
            try {
                choice = Integer.parseInt(scanner.nextLine());
            } catch (NumberFormatException e) {
                continue;
            }

            switch (choice) {
                case 1: {
                    System.out.print("Enter Stock Symbol (e.g., RELIANCE): ");
                    String buySym = scanner.nextLine().trim().toUpperCase();

                    if (!isValidStockSymbol(userConn, buySym)) {
                        System.out.println("❌ Invalid Stock Symbol! '" + buySym + "' does not exist in the market.");
                        break;
                    }

                    System.out.print("Enter Quantity to Buy: ");
                    Integer buyQty = readOptionalInt(scanner.nextLine());
                    if (buyQty == null || buyQty <= 0) {
                        System.out.println("❌ Invalid quantity entered. Please enter a positive whole number.");
                        break;
                    }
                    boolean bought = tradeService.executeBuyOrder(currentUserId, buySym, buyQty);

                    if (bought) {
                        promptTargetStopLoss(scanner, targetStopLossService, currentUserId, buySym);
                    }
                    break;
                }

                case 2: {
                    System.out.print("Enter Stock Symbol to Sell: ");
                    String sellSym = scanner.nextLine().trim().toUpperCase();

                    if (!targetStopLossService.ownsStock(currentUserId, sellSym)) {
                        System.out.println("❌ You don't own any shares of " + sellSym + ". Buy it first before selling.");
                        break;
                    }

                    System.out.print("Enter Quantity to Sell: ");
                    Integer sellQty = readOptionalInt(scanner.nextLine());
                    if (sellQty == null || sellQty <= 0) {
                        System.out.println("❌ Invalid quantity entered. Please enter a positive whole number.");
                        break;
                    }
                    tradeService.executeSellOrder(currentUserId, sellSym, sellQty);
                    break;
                }

                case 3: {
                    System.out.print("Enter Stock Symbol: ");
                    String limitSym = scanner.nextLine().trim().toUpperCase();

                    if (!isValidStockSymbol(userConn, limitSym)) {
                        System.out.println("❌ Invalid Stock Symbol! '" + limitSym + "' does not exist in the market.");
                        break;
                    }

                    // CHANGED: no longer implies "auto-buy" must be below the
                    // current price - any positive price is accepted, and the
                    // order watches for a rise or a fall depending on where it
                    // sits relative to the price right now (see LimitOrderEngine).
                    System.out.print("Enter Target Price for the auto-buy order (₹) - any price is allowed, above or below the current price: ");
                    Double limitTarget = readOptionalDouble(scanner.nextLine());
                    if (limitTarget == null || limitTarget <= 0) {
                        System.out.println("❌ Invalid price entered.");
                        break;
                    }
                    System.out.print("Enter Quantity: ");
                    Integer limitQty = readOptionalInt(scanner.nextLine());
                    if (limitQty == null || limitQty <= 0) {
                        System.out.println("❌ Invalid quantity entered.");
                        break;
                    }
                    limitEngine.placeLimitOrder(currentUserId, limitSym, limitTarget, limitQty);
                    break;
                }

                case 4:
                    handleTargetStopLossMenu(scanner, targetStopLossService, currentUserId);
                    break;

                case 5:
                    portfolioService.printUserPortfolio(currentUserId);
                    break;

                case 6:
                    leaderboardService.displayLeaderboard();
                    break;

                case 7:
                    handleWalletManagement(scanner, userService, currentUserId);
                    break;

                case 8:
                    System.out.print("⚠️ Are you sure you want to reset your account? Type 'YES' to confirm: ");
                    String confirm = scanner.nextLine();
                    if (confirm.equalsIgnoreCase("YES")) {
                        // CHANGED: was a private resetUserAccount(userConn, currentUserId)
                        // helper that manually ran 3 statements - removed in favor of
                        // calling TradeOrderService.resetAccount(), which now goes
                        // through the sp_reset_user_account stored procedure.
                        tradeService.resetAccount(currentUserId);
                    } else {
                        System.out.println("❌ Reset cancelled.");
                    }
                    break;

                case 9:
                    loggedIn = false;
                    System.out.println(ConsoleColors.warn("🔒 Logging out... Returning to Admin Panel."));
                    break;

                default:
                    System.out.println("⚠️ Invalid choice. Select 1 to 9.");
            }
        }
    }

    private static boolean isValidStockSymbol(Connection conn, String symbol) {
        String sql = "SELECT 1 FROM stocks WHERE symbol = ?";
        try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setString(1, symbol);
            try (ResultSet rs = pstmt.executeQuery()) {
                return rs.next();
            }
        } catch (Exception e) {
            return false;
        }
    }

    private static void handleWalletManagement(Scanner scanner, UserService userService, int userId) {
        System.out.println(ConsoleColors.warn("\n--- WALLET MANAGEMENT ---"));
        System.out.println("1. Check Current Wallet Balance 🔍");
        System.out.println("2. Add / Deposit Funds ➕");
        System.out.println("3. Withdraw Funds ➖");
        System.out.print("👉 Select Option (1-3): ");

        int walletChoice;
        try {
            walletChoice = Integer.parseInt(scanner.nextLine());
        } catch (NumberFormatException e) {
            System.out.println("❌ Invalid selection.");
            return;
        }

        switch (walletChoice) {
            case 1:
                userService.printWalletBalance(userId);
                break;

            case 2:
                System.out.print("Enter amount to add to wallet (₹): ");
                Double depositAmt = readOptionalDouble(scanner.nextLine());
                if (depositAmt != null && depositAmt > 0) {
                    userService.depositFunds(userId, depositAmt);
                } else {
                    System.out.println("❌ Please enter a valid positive amount.");
                }
                break;

            case 3:
                System.out.print("Enter amount to withdraw from wallet (₹): ");
                Double withdrawAmt = readOptionalDouble(scanner.nextLine());
                if (withdrawAmt != null && withdrawAmt > 0) {
                    userService.withdrawFunds(userId, withdrawAmt);
                } else {
                    System.out.println("❌ Please enter a valid positive amount.");
                }
                break;

            default:
                System.out.println("❌ Invalid choice.");
        }
    }

    private static void promptTargetStopLoss(Scanner scanner, TargetStopLossService service, int userId, String symbol) {
        System.out.print("Would you like to set a Target Price and/or Stop-Loss for " + symbol + "? (y/n): ");
        String resp = scanner.nextLine();
        if (!resp.equalsIgnoreCase("y")) return;

        Double target = readOptionalDouble(scanner, "Enter Target Price (press Enter to skip): ");
        Double stopLoss = readOptionalDouble(scanner, "Enter Stop-Loss Price (press Enter to skip): ");

        if (target == null && stopLoss == null) {
            System.out.println("⚠️ Nothing entered — skipping target/stop-loss setup.");
            return;
        }
        service.setTargetStopLoss(userId, symbol, target, stopLoss);
    }

    private static void handleTargetStopLossMenu(Scanner scanner, TargetStopLossService service, int userId) {
        List<PortfolioItem> holdings = service.getUserHoldings(userId);
        if (holdings.isEmpty()) {
            System.out.println("❌ You don't own any stocks yet. Buy a stock first!");
            return;
        }

        System.out.println(ConsoleColors.info("\n--- YOUR HOLDINGS ---"));
        for (PortfolioItem item : holdings) {
            String targetStr = item.getTargetPrice() != null ? "₹" + item.getTargetPrice() : "Not set";
            String stopLossStr = item.getStopLossPrice() != null ? "₹" + item.getStopLossPrice() : "Not set";
            System.out.printf("%-12s Qty: %-6d Target: %-12s Stop-Loss: %-12s\n",
                    item.symbol, item.getQuantity(), targetStr, stopLossStr);
        }

        System.out.print("Enter Symbol to set/update Target & Stop-Loss: ");
        String symbol = scanner.nextLine().toUpperCase();

        boolean owned = holdings.stream().anyMatch(i -> i.symbol.equals(symbol));
        if (!owned) {
            System.out.println("❌ You don't own " + symbol + ".");
            return;
        }

        Double target = readOptionalDouble(scanner, "Enter Target Price (press Enter to leave unset): ");
        Double stopLoss = readOptionalDouble(scanner, "Enter Stop-Loss Price (press Enter to leave unset): ");

        if (target == null && stopLoss == null) {
            System.out.println("⚠️ Nothing entered — no changes made.");
            return;
        }
        service.setTargetStopLoss(userId, symbol, target, stopLoss);
    }

    private static Double readOptionalDouble(Scanner scanner, String prompt) {
        System.out.print(prompt);
        return readOptionalDouble(scanner.nextLine());
    }

    private static Double readOptionalDouble(String rawLine) {
        String input = rawLine.trim();
        if (input.isEmpty()) return null;
        try {
            return Double.parseDouble(input);
        } catch (NumberFormatException e) {
            System.out.println("⚠️ Invalid number entered.");
            return null;
        }
    }

    private static Integer readOptionalInt(String rawLine) {
        String input = rawLine.trim();
        if (input.isEmpty()) return null;
        try {
            return Integer.parseInt(input);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void printLiveMarket(Connection conn) {
        System.out.println(ConsoleColors.info("--- LIVE MARKET PRICES ---"));
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT symbol, current_price FROM stocks")) {
            while (rs.next()) {
                System.out.printf("%-11s : ₹%-8.2f | ", rs.getString("symbol"), rs.getDouble("current_price"));
            }
            System.out.println();
        } catch (Exception e) {
            System.out.println(e.getMessage());
        }
    }

    private static String getUsername(Connection conn, int userId) {
        try (PreparedStatement pstmt = conn.prepareStatement("SELECT username FROM users WHERE user_id = ?")) {
            pstmt.setInt(1, userId);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) return rs.getString("username");
            }
        } catch (Exception e) {
            System.out.println(e.getMessage());
        }
        return null;
    }

    private static void resetUserAccount(Connection conn, int userId) {
        try {
            conn.setAutoCommit(false);

            PreparedStatement delPort = conn.prepareStatement("DELETE FROM portfolio WHERE user_id = ?");
            delPort.setInt(1, userId);
            delPort.executeUpdate();

            PreparedStatement delOrders = conn.prepareStatement("DELETE FROM pending_orders WHERE user_id = ?");
            delOrders.setInt(1, userId);
            delOrders.executeUpdate();

            PreparedStatement resetBal = conn.prepareStatement("UPDATE users SET balance = 100000.00 WHERE user_id = ?");
            resetBal.setInt(1, userId);
            resetBal.executeUpdate();

            conn.commit();
            conn.setAutoCommit(true);
            System.out.println("\n🔄 ACCOUNT RESET SUCCESSFUL! Your wallet is back to ₹1,00,000.00 and stock holdings are cleared.");
        } catch (Exception e) {
            try { conn.rollback(); } catch (Exception ex) {}
            System.out.println(e.getMessage());
        }
    }

    // True if the entire string parses as an integer (with an optional
    // leading +/-). Used to block usernames like "12345" that would be
    // indistinguishable from a User ID at a glance.
    private static boolean isNumeric(String str) {
        try {
            Long.parseLong(str);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}