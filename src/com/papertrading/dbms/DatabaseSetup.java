package com.papertrading.dbms;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.Statement;

public class DatabaseSetup {

    public static void initializeDatabase(Connection rootConn) {
        try (Statement stmt = rootConn.createStatement()) {
            boolean dropIfExists = true;

            if (dropIfExists) {
                stmt.executeUpdate("DROP DATABASE IF EXISTS paper_trading");
                System.out.println("🗑️ Existing 'paper_trading' database dropped for a clean reset.");
            }

            stmt.executeUpdate("CREATE DATABASE IF NOT EXISTS paper_trading");
            stmt.executeUpdate("USE paper_trading");

            stmt.executeUpdate("CREATE TABLE IF NOT EXISTS users (" +
                    "user_id INT AUTO_INCREMENT PRIMARY KEY, " +
                    "username VARCHAR(50) UNIQUE NOT NULL, " +
                    "password VARCHAR(100) NOT NULL, " +
                    "balance DOUBLE DEFAULT 100000.00)");

            stmt.executeUpdate("CREATE TABLE IF NOT EXISTS stocks (" +
                    "symbol VARCHAR(20) PRIMARY KEY, " +
                    "name VARCHAR(100), " +
                    "current_price DOUBLE NOT NULL)");

            stmt.executeUpdate("CREATE TABLE IF NOT EXISTS portfolio (" +
                    "user_id INT, " +
                    "symbol VARCHAR(20), " +
                    "quantity INT, " +
                    "avg_buy_price DOUBLE, " +
                    "target_price DOUBLE NULL, " +
                    "stop_loss_price DOUBLE NULL, " +
                    "PRIMARY KEY (user_id, symbol), " +
                    "FOREIGN KEY (user_id) REFERENCES users(user_id), " +
                    "FOREIGN KEY (symbol) REFERENCES stocks(symbol))");

            stmt.executeUpdate("CREATE TABLE IF NOT EXISTS pending_orders (" +
                    "order_id INT AUTO_INCREMENT PRIMARY KEY, " +
                    "user_id INT, " +
                    "symbol VARCHAR(20), " +
                    "target_price DOUBLE, " +
                    "quantity INT, " +
                    "FOREIGN KEY (user_id) REFERENCES users(user_id), " +
                    "FOREIGN KEY (symbol) REFERENCES stocks(symbol))");

            stmt.executeUpdate("CREATE TABLE IF NOT EXISTS transactions (" +
                    "txn_id INT AUTO_INCREMENT PRIMARY KEY, " +
                    "user_id INT NOT NULL, " +
                    "symbol VARCHAR(20) NOT NULL, " +
                    "txn_type VARCHAR(4) NOT NULL, " +
                    "quantity INT NOT NULL, " +
                    "price DOUBLE NOT NULL, " +
                    "txn_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");

            if (!dropIfExists) {
                addColumnIfNotExists(rootConn, "portfolio", "target_price", "DOUBLE NULL");
                addColumnIfNotExists(rootConn, "portfolio", "stop_loss_price", "DOUBLE NULL");
                addColumnIfNotExists(rootConn, "users", "password", "VARCHAR(100) NOT NULL DEFAULT 'changeme123'");
            }

            createTriggers(stmt);
            createProcedures(stmt);

            stmt.executeUpdate("INSERT IGNORE INTO users (user_id, username, password, balance) VALUES " +
                    "(1, 'Alice_ProTrader', 'alice123', 100000.00), " +
                    "(2, 'Bob_TheBull', 'bob123', 100000.00), " +
                    "(3, 'Charlie_DiamondHands', 'charlie123', 100000.00)");

            stmt.executeUpdate("INSERT IGNORE INTO stocks (symbol, name, current_price) VALUES " +
                    "('RELIANCE', 'Reliance Industries', 1293.00), " +
                    "('TCS', 'Tata Consultancy Services', 2382.90), " +
                    "('INFY', 'Infosys Ltd', 1115.20), " +
                    "('TATAMOTORS', 'Tata Motors Ltd', 335.00)");

            System.out.println("✅ Database schema, triggers, procedures, and initial traders/stocks seeded!");
        } catch (Exception e) {
            System.err.println("❌ Database Setup Failed: " + e.getMessage());
        }
    }

    /**
     * Creates BEFORE INSERT/UPDATE triggers for the 3 highest-stakes write
     * paths in the app, as a database-level safety net (defense-in-depth
     * alongside the Java service layer):
     *
     *   1. trg_prevent_negative_balance - a wallet must never go negative.
     *   2. trg_validate_portfolio_update - Target/Stop-Loss correctness.
     *   3. trg_validate_limit_order - Auto-Buy Limit Order correctness
     *      (no longer requires target below current price).
     */
    private static void createTriggers(Statement stmt) throws Exception {

        stmt.executeUpdate("DROP TRIGGER IF EXISTS trg_prevent_negative_balance");
        stmt.executeUpdate(
                "CREATE TRIGGER trg_prevent_negative_balance " +
                        "BEFORE UPDATE ON users " +
                        "FOR EACH ROW " +
                        "BEGIN " +
                        "    IF NEW.balance < 0 THEN " +
                        "        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Wallet balance cannot go negative'; " +
                        "    END IF; " +
                        "END");

        stmt.executeUpdate("DROP TRIGGER IF EXISTS trg_validate_portfolio_update");
        stmt.executeUpdate(
                "CREATE TRIGGER trg_validate_portfolio_update " +
                        "BEFORE UPDATE ON portfolio " +
                        "FOR EACH ROW " +
                        "BEGIN " +
                        "    DECLARE v_current_price DOUBLE; " +
                        "    IF NEW.quantity < 0 THEN " +
                        "        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Portfolio quantity cannot go negative'; " +
                        "    END IF; " +
                        "    IF NOT (NEW.target_price <=> OLD.target_price) OR NOT (NEW.stop_loss_price <=> OLD.stop_loss_price) THEN " +
                        "        SELECT current_price INTO v_current_price FROM stocks WHERE symbol = NEW.symbol; " +
                        "        IF NOT (NEW.target_price <=> OLD.target_price) AND NEW.target_price IS NOT NULL THEN " +
                        "            IF NEW.target_price <= 0 THEN " +
                        "                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Target price must be positive'; " +
                        "            ELSEIF NEW.target_price <= v_current_price THEN " +
                        "                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Target price must be above current market price'; " +
                        "            END IF; " +
                        "        END IF; " +
                        "        IF NOT (NEW.stop_loss_price <=> OLD.stop_loss_price) AND NEW.stop_loss_price IS NOT NULL THEN " +
                        "            IF NEW.stop_loss_price <= 0 THEN " +
                        "                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Stop-loss price must be positive'; " +
                        "            ELSEIF NEW.stop_loss_price >= v_current_price THEN " +
                        "                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Stop-loss price must be below current market price'; " +
                        "            END IF; " +
                        "        END IF; " +
                        "    END IF; " +
                        "END");

        stmt.executeUpdate("DROP TRIGGER IF EXISTS trg_validate_limit_order");
        stmt.executeUpdate(
                "CREATE TRIGGER trg_validate_limit_order " +
                        "BEFORE INSERT ON pending_orders " +
                        "FOR EACH ROW " +
                        "BEGIN " +
                        "    DECLARE v_current_price DOUBLE; " +
                        "    SELECT current_price INTO v_current_price FROM stocks WHERE symbol = NEW.symbol; " +
                        "    IF v_current_price IS NULL THEN " +
                        "        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Invalid stock symbol for limit order'; " +
                        "    ELSEIF NEW.quantity <= 0 THEN " +
                        "        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Limit order quantity must be positive'; " +
                        "    ELSEIF NEW.target_price <= 0 THEN " +
                        "        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Limit order target price must be positive'; " +
                        "    END IF; " +
                        "END");

        System.out.println("🔧 3 validation triggers created (users, portfolio, pending_orders).");
    }

    /**
     * NEW: Creates a stored procedure for "Reset My Account Balance" (menu
     * option 8 in the User Panel). Previously this was 3 separate JDBC
     * round-trips issued manually from Java (DELETE portfolio, DELETE
     * pending_orders, UPDATE balance), duplicated almost identically in both
     * MainApp.resetUserAccount() and TradeOrderService.resetAccount() - the
     * latter was dead code that nothing ever called. Moving the logic into
     * a single stored procedure:
     *   - Eliminates that duplication (one definition, one call site).
     *   - Cuts 3 network round-trips down to 1 CALL.
     *   - Keeps the multi-statement reset atomic via an explicit
     *     START TRANSACTION / COMMIT with an EXIT HANDLER that rolls back
     *     and re-signals on any SQL exception, so a mid-procedure failure
     *     (e.g. a future trigger rejecting one of these statements) can't
     *     leave the account half-reset.
     *
     * DROP PROCEDURE IF EXISTS is issued first so this is safe to re-run.
     */
    private static void createProcedures(Statement stmt) throws Exception {

        stmt.executeUpdate("DROP PROCEDURE IF EXISTS sp_reset_user_account");
        stmt.executeUpdate(
                "CREATE PROCEDURE sp_reset_user_account(IN p_user_id INT) " +
                        "BEGIN " +
                        "    DECLARE EXIT HANDLER FOR SQLEXCEPTION " +
                        "    BEGIN " +
                        "        ROLLBACK; " +
                        "        RESIGNAL; " +
                        "    END; " +
                        "    START TRANSACTION; " +
                        "    DELETE FROM portfolio WHERE user_id = p_user_id; " +
                        "    DELETE FROM pending_orders WHERE user_id = p_user_id; " +
                        "    UPDATE users SET balance = 100000.00 WHERE user_id = p_user_id; " +
                        "    COMMIT; " +
                        "END");

        System.out.println("🔧 1 stored procedure created (sp_reset_user_account).");
    }

    private static void addColumnIfNotExists(Connection conn, String table, String column, String definition) throws Exception {
        DatabaseMetaData meta = conn.getMetaData();
        try (ResultSet rs = meta.getColumns(null, null, table, column);
             Statement stmt = conn.createStatement()) {
            if (!rs.next()) {
                stmt.executeUpdate("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
                System.out.println("🔧 Migrated: added column '" + column + "' to '" + table + "'");
            }
        }
    }
}