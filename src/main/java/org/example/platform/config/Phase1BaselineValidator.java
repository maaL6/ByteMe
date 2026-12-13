package org.example.platform.config;

import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Guards Flyway baseline-on-migrate so only a valid, preflight-clean Phase 1
 * schema can be baselined at V1 before V2 runs.
 */
@Component
public class Phase1BaselineValidator implements Callback {

    private static final Map<String, Set<String>> REQUIRED_PHASE1_COLUMNS = Map.of(
            "users", Set.of("id", "full_name", "email", "phone", "password_hash", "role", "status"),
            "categories", Set.of("id", "name"),
            "foods", Set.of("id", "category_id", "name", "price", "stock_quantity", "status"),
            "carts", Set.of("id", "user_id"),
            "cart_items", Set.of("id", "cart_id", "food_id", "quantity"),
            "orders", Set.of("id", "user_id", "status", "order_type", "payment_method", "created_at", "updated_at"),
            "order_items", Set.of("id", "order_id", "food_id", "food_name", "unit_price", "quantity")
    );

    private static final Set<String> VERSIONED_TABLES = Set.of("foods", "orders", "cart_items");

    @Override
    public boolean supports(Event event, Context context) {
        return event == Event.BEFORE_BASELINE;
    }

    @Override
    public boolean canHandleInTransaction(Event event, Context context) {
        return false;
    }

    @Override
    public void handle(Event event, Context context) {
        Connection connection = context.getConnection();
        if (connection == null) {
            throw new FlywayException("Flyway BEFORE_BASELINE connection is unavailable.");
        }
        try {
            verifyTableSet(connection);
            verifyColumns(connection);
            verifyPreflightData(connection);
        } catch (SQLException ex) {
            throw new FlywayException("Failed to verify Phase 1 baseline schema before V2 migration.", ex);
        }
    }

    @Override
    public String getCallbackName() {
        return "Phase1BaselineValidator";
    }

    private static void verifyTableSet(Connection connection) throws SQLException {
        Set<String> tables = new HashSet<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("""
                     SELECT LOWER(TABLE_NAME)
                     FROM information_schema.TABLES
                     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_TYPE = 'BASE TABLE'
                     """)) {
            while (rs.next()) {
                String name = rs.getString(1);
                if (!"flyway_schema_history".equals(name)) {
                    tables.add(name);
                }
            }
        }
        if (!tables.equals(REQUIRED_PHASE1_COLUMNS.keySet())) {
            throw new FlywayException(
                    "Refusing automatic Flyway baseline: existing schema tables " + tables
                            + " do not match expected Phase 1 tables " + REQUIRED_PHASE1_COLUMNS.keySet());
        }
    }

    private static void verifyColumns(Connection connection) throws SQLException {
        Map<String, Set<String>> columnsByTable = new HashMap<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("""
                     SELECT LOWER(TABLE_NAME), LOWER(COLUMN_NAME)
                     FROM information_schema.COLUMNS
                     WHERE TABLE_SCHEMA = DATABASE()
                     """)) {
            while (rs.next()) {
                columnsByTable
                        .computeIfAbsent(rs.getString(1), k -> new HashSet<>())
                        .add(rs.getString(2).toLowerCase(Locale.ROOT));
            }
        }
        for (Map.Entry<String, Set<String>> entry : REQUIRED_PHASE1_COLUMNS.entrySet()) {
            Set<String> actualCols = columnsByTable.getOrDefault(entry.getKey(), Set.of());
            if (!actualCols.containsAll(entry.getValue())) {
                throw new FlywayException(
                        "Refusing automatic Flyway baseline: table '" + entry.getKey()
                                + "' is missing required Phase 1 columns " + entry.getValue());
            }
        }
        for (String table : VERSIONED_TABLES) {
            Set<String> cols = columnsByTable.getOrDefault(table, Set.of());
            if (cols.contains("version")) {
                throw new FlywayException(
                        "Refusing automatic Flyway baseline: table '" + table
                                + "' already contains column 'version' without flyway_schema_history.");
            }
        }
    }

    private static void verifyPreflightData(Connection connection) throws SQLException {
        checkZeroViolations(connection, "foods",
                "SELECT COUNT(*) FROM foods WHERE stock_quantity < 0 OR price <= 0.00");
        checkZeroViolations(connection, "cart_items",
                "SELECT COUNT(*) FROM cart_items WHERE quantity <= 0");
        checkZeroViolations(connection, "order_items",
                "SELECT COUNT(*) FROM order_items WHERE quantity <= 0 OR unit_price < 0.00");
    }

    private static void checkZeroViolations(Connection connection, String table, String sql) throws SQLException {
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            if (rs.next() && rs.getLong(1) > 0) {
                throw new FlywayException(
                        "Refusing automatic Flyway baseline: table '" + table
                                + "' contains " + rs.getLong(1)
                                + " row(s) violating Phase 2 CHECK constraints. Run U2 preflight cleanup first.");
            }
        }
    }
}
