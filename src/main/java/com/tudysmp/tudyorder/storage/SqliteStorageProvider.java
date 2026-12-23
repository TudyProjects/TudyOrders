package com.tudysmp.tudyorder.storage;

import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public final class SqliteStorageProvider implements StorageProvider {

    private final SqliteDatabase db;

    public SqliteStorageProvider(JavaPlugin plugin, Path databasePath) {
        this.db = new SqliteDatabase(plugin, databasePath);
    }

    @Override
    public void init() {
        db.init();
        try (Statement st = db.getConnection().createStatement()) {
            st.execute("""
                    CREATE TABLE IF NOT EXISTS tudyorder_orders (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        buyer_uuid TEXT NOT NULL,
                        buyer_name TEXT NOT NULL,
                        material TEXT NOT NULL,
                        target_amount INTEGER NOT NULL,
                        delivered_amount INTEGER NOT NULL DEFAULT 0,
                        unit_price REAL NOT NULL,
                        escrow_remaining REAL NOT NULL,
                        created_at INTEGER NOT NULL
                    );
                    """);
            st.execute("""
                    CREATE INDEX IF NOT EXISTS idx_tudyorder_buyer
                    ON tudyorder_orders (buyer_uuid);
                    """);
            st.execute("""
                    CREATE TABLE IF NOT EXISTS tudyorder_deliveries (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        buyer_uuid TEXT NOT NULL,
                        material TEXT NOT NULL,
                        amount INTEGER NOT NULL,
                        created_at INTEGER NOT NULL
                    );
                    """);
            st.execute("""
                    CREATE INDEX IF NOT EXISTS idx_tudyorder_deliveries_buyer
                    ON tudyorder_deliveries (buyer_uuid);
                    """);
        } catch (SQLException e) {
            throw new IllegalStateException("TudyOrder tabloları oluşturulamadı", e);
        }
    }

    @Override
    public CompletableFuture<List<OrderRecord>> loadAllOrders() {
        return db.supplyAsync(conn -> {
            List<OrderRecord> list = new ArrayList<>();
            String sql = """
                    SELECT id, buyer_uuid, buyer_name, material, target_amount, delivered_amount, unit_price, escrow_remaining, created_at
                    FROM tudyorder_orders
                    ORDER BY created_at DESC
                    """;
            try (PreparedStatement ps = conn.prepareStatement(sql);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    try {
                        list.add(new OrderRecord(
                                rs.getLong("id"),
                                UUID.fromString(rs.getString("buyer_uuid")),
                                rs.getString("buyer_name"),
                                rs.getString("material"),
                                rs.getInt("target_amount"),
                                rs.getInt("delivered_amount"),
                                rs.getDouble("unit_price"),
                                rs.getDouble("escrow_remaining"),
                                rs.getLong("created_at")
                        ));
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
            return list;
        });
    }

    @Override
    public CompletableFuture<List<DeliveryRecord>> loadAllDeliveries() {
        return db.supplyAsync(conn -> {
            List<DeliveryRecord> list = new ArrayList<>();
            String sql = "SELECT id, buyer_uuid, material, amount, created_at FROM tudyorder_deliveries ORDER BY created_at ASC";
            try (PreparedStatement ps = conn.prepareStatement(sql);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    try {
                        list.add(new DeliveryRecord(
                                rs.getLong("id"),
                                UUID.fromString(rs.getString("buyer_uuid")),
                                rs.getString("material"),
                                rs.getInt("amount"),
                                rs.getLong("created_at")
                        ));
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
            return list;
        });
    }

    @Override
    public CompletableFuture<Long> insertOrder(
            UUID buyerUuid,
            String buyerName,
            String materialName,
            int targetAmount,
            double unitPrice,
            double escrowRemaining,
            long createdAt
    ) {
        return db.supplyAsync(conn -> {
            String sql = """
                    INSERT INTO tudyorder_orders
                    (buyer_uuid, buyer_name, material, target_amount, delivered_amount, unit_price, escrow_remaining, created_at)
                    VALUES (?, ?, ?, ?, 0, ?, ?, ?)
                    """;
            try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, buyerUuid.toString());
                ps.setString(2, buyerName);
                ps.setString(3, materialName);
                ps.setInt(4, targetAmount);
                ps.setDouble(5, unitPrice);
                ps.setDouble(6, escrowRemaining);
                ps.setLong(7, createdAt);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (keys.next()) {
                        return keys.getLong(1);
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
            return -1L;
        });
    }

    @Override
    public CompletableFuture<Void> updateOrderProgress(long orderId, int deliveredAmount, double escrowRemaining) {
        return db.runAsync(conn -> {
            String sql = "UPDATE tudyorder_orders SET delivered_amount = ?, escrow_remaining = ? WHERE id = ?";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, deliveredAmount);
                ps.setDouble(2, escrowRemaining);
                ps.setLong(3, orderId);
                ps.executeUpdate();
            }
        });
    }

    @Override
    public CompletableFuture<Void> deleteOrder(long orderId) {
        return db.runAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM tudyorder_orders WHERE id = ?")) {
                ps.setLong(1, orderId);
                ps.executeUpdate();
            }
        });
    }

    @Override
    public CompletableFuture<Long> insertDelivery(UUID buyerUuid, String materialName, int amount, long createdAt) {
        return db.supplyAsync(conn -> {
            String sql = "INSERT INTO tudyorder_deliveries (buyer_uuid, material, amount, created_at) VALUES (?, ?, ?, ?)";
            try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, buyerUuid.toString());
                ps.setString(2, materialName);
                ps.setInt(3, amount);
                ps.setLong(4, createdAt);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (keys.next()) {
                        return keys.getLong(1);
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
            return -1L;
        });
    }

    @Override
    public CompletableFuture<Void> deleteDelivery(long deliveryId) {
        return db.runAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM tudyorder_deliveries WHERE id = ?")) {
                ps.setLong(1, deliveryId);
                ps.executeUpdate();
            }
        });
    }

    @Override
    public void close() {
        db.close();
    }
}
