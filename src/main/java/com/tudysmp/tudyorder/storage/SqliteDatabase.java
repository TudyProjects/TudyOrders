package com.tudysmp.tudyorder.storage;

import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.logging.Level;

public final class SqliteDatabase {

    private final JavaPlugin plugin;
    private final Path databasePath;
    private final ExecutorService executor;
    private Connection connection;

    public SqliteDatabase(JavaPlugin plugin, Path databasePath) {
        this.plugin = plugin;
        this.databasePath = databasePath;
        this.executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, plugin.getName().toLowerCase() + "-sqlite");
            t.setDaemon(true);
            return t;
        });
    }

    public void init() {
        try {
            Path parent = databasePath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Class.forName("org.sqlite.JDBC");
            String jdbcUrl = "jdbc:sqlite:" + databasePath.toAbsolutePath();
            connection = DriverManager.getConnection(jdbcUrl);
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA journal_mode = WAL;");
                st.execute("PRAGMA synchronous = NORMAL;");
                st.execute("PRAGMA busy_timeout = 5000;");
            }
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "SQLite başlatılamadı: " + databasePath, e);
            throw new IllegalStateException("SQLite initialization failed", e);
        }
    }

    public synchronized Connection getConnection() throws SQLException {
        if (connection == null || connection.isClosed()) {
            String jdbcUrl = "jdbc:sqlite:" + databasePath.toAbsolutePath();
            connection = DriverManager.getConnection(jdbcUrl);
        }
        return connection;
    }

    public <T> CompletableFuture<T> supplyAsync(Function<Connection, T> task) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return task.apply(getConnection());
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "SQLite sorgu hatası", e);
                throw new RuntimeException(e);
            }
        }, executor);
    }

    public CompletableFuture<Void> runAsync(SqlRunnable task) {
        return CompletableFuture.runAsync(() -> {
            try {
                task.run(getConnection());
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "SQLite yazma hatası", e);
            }
        }, executor);
    }

    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
        synchronized (this) {
            if (connection != null) {
                try {
                    connection.close();
                } catch (SQLException e) {
                    plugin.getLogger().log(Level.WARNING, "SQLite kapatma hatası", e);
                }
            }
        }
    }

    @FunctionalInterface
    public interface SqlRunnable {
        void run(Connection connection) throws SQLException;
    }
}
