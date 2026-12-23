package com.tudysmp.tudyorder.storage;

import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Path;
import java.util.Locale;

public final class StorageFactory {

    private StorageFactory() {}

    public static StorageProvider create(JavaPlugin plugin) {
        String type = plugin.getConfig().getString("storage.type", "sqlite").toLowerCase(Locale.ROOT);
        String file = plugin.getConfig().getString("storage.file", "data/tudyorder.db");
        if (!"sqlite".equals(type)) {
            plugin.getLogger().warning("Desteklenmeyen storage.type '" + type + "', sqlite kullanılıyor.");
        }
        Path dbPath = plugin.getDataFolder().toPath().resolve(file);
        return new SqliteStorageProvider(plugin, dbPath);
    }
}
