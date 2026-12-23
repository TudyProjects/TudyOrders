package com.tudysmp.tudyorder.util;

import org.bukkit.plugin.java.JavaPlugin;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class UpdateChecker {

    private static final Pattern TAG_PATTERN = Pattern.compile("\"tag_name\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern ASSET_URL_PATTERN = Pattern.compile("\"browser_download_url\"\\s*:\\s*\"([^\"]+\\.jar)\"");

    private final JavaPlugin plugin;

    public UpdateChecker(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void checkAsync() {
        if (!plugin.getConfig().getBoolean("update-checker.enabled", true)) {
            return;
        }
        String repo = plugin.getConfig().getString("update-checker.github-repo", "TudyProjects/TudyOrders");
        if (repo == null || repo.isBlank() || !repo.contains("/")) {
            return;
        }
        boolean autoUpdate = plugin.getConfig().getBoolean("auto-update",
                plugin.getConfig().getBoolean("update-checker.auto-update", false));

        plugin.getServer().getAsyncScheduler().runNow(plugin, task -> {
            try {
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(8))
                        .followRedirects(HttpClient.Redirect.NORMAL)
                        .build();

                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create("https://api.github.com/repos/" + repo.trim() + "/releases/latest"))
                        .timeout(Duration.ofSeconds(10))
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", plugin.getName() + "-UpdateChecker")
                        .GET()
                        .build();

                HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() != 200) {
                    return;
                }

                String body = resp.body();
                Matcher tagMatcher = TAG_PATTERN.matcher(body);
                if (!tagMatcher.find()) {
                    return;
                }

                String latestTag = tagMatcher.group(1).trim();
                String latestClean = latestTag.startsWith("v") || latestTag.startsWith("V")
                        ? latestTag.substring(1) : latestTag;
                String currentVersion = plugin.getPluginMeta().getVersion().trim();

                if (latestClean.equalsIgnoreCase(currentVersion)) {
                    return;
                }

                plugin.getLogger().info("Yeni sürüm mevcut: v" + latestClean + " (Mevcut: v" + currentVersion + ") - https://github.com/" + repo + "/releases/latest");

                if (!autoUpdate) {
                    return;
                }

                Matcher assetMatcher = ASSET_URL_PATTERN.matcher(body);
                if (!assetMatcher.find()) {
                    plugin.getLogger().warning("Otomatik güncelleme için release içinde .jar dosyası bulunamadı.");
                    return;
                }

                String downloadUrl = assetMatcher.group(1);
                String fileName = downloadUrl.substring(downloadUrl.lastIndexOf('/') + 1);
                Path pluginsDir = plugin.getDataFolder().toPath().getParent();
                if (pluginsDir == null) {
                    return;
                }
                Path updateDir = pluginsDir.resolve("update");
                Files.createDirectories(updateDir);

                Path tempFile = updateDir.resolve(fileName + ".part");
                Path targetFile = updateDir.resolve(fileName);

                HttpRequest dlReq = HttpRequest.newBuilder()
                        .uri(URI.create(downloadUrl))
                        .timeout(Duration.ofSeconds(30))
                        .header("User-Agent", plugin.getName() + "-UpdateChecker")
                        .GET()
                        .build();

                HttpResponse<Path> dlResp = client.send(dlReq, HttpResponse.BodyHandlers.ofFile(tempFile));
                if (dlResp.statusCode() == 200) {
                    Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING);
                    plugin.getLogger().info("Yeni sürüm (" + fileName + ") plugins/update klasörüne indirildi. Sunucu yeniden başlatıldığında uygulanacak.");
                } else {
                    Files.deleteIfExists(tempFile);
                }
            } catch (Exception ignored) {
                // Ağ erişimi yoksa veya repo henüz yayınlanmadıysa sessizce geç
            }
        });
    }
}
