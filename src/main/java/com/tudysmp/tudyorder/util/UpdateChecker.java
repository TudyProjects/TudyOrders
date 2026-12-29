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
import java.util.Locale;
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
        boolean isTr = "tr".equalsIgnoreCase(plugin.getConfig().getString("locale", "en").trim());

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
                String latestClean = stripPrefix(latestTag);
                String currentVersion = stripPrefix(plugin.getPluginMeta().getVersion().trim());

                if (!isNewerVersion(latestClean, currentVersion)) {
                    return;
                }

                if (isTr) {
                    plugin.getLogger().info("Yeni sürüm mevcut: v" + latestClean + " (Mevcut: v" + currentVersion + ") - https://github.com/" + repo + "/releases/latest");
                } else {
                    plugin.getLogger().info("A new update is available: v" + latestClean + " (Current: v" + currentVersion + ") - https://github.com/" + repo + "/releases/latest");
                }

                if (!autoUpdate) {
                    return;
                }

                Matcher assetMatcher = ASSET_URL_PATTERN.matcher(body);
                if (!assetMatcher.find()) {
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
                    if (isTr) {
                        plugin.getLogger().info("Yeni sürüm (" + fileName + ") plugins/update klasörüne indirildi. Yeniden başlatınca uygulanacak.");
                    } else {
                        plugin.getLogger().info("Downloaded update (" + fileName + ") to plugins/update. It will apply on next restart.");
                    }
                } else {
                    Files.deleteIfExists(tempFile);
                }
            } catch (Exception ignored) {
            }
        });
    }

    private static String stripPrefix(String v) {
        if (v == null) return "0";
        String s = v.trim();
        if (s.startsWith("v") || s.startsWith("V")) {
            s = s.substring(1);
        }
        int dash = s.indexOf('-');
        if (dash > 0) {
            s = s.substring(0, dash);
        }
        return s;
    }

    /**
     * Numeric semver comparison so 1.0.0 == 1.0 (not treated as newer).
     */
    private static boolean isNewerVersion(String latest, String current) {
        int[] l = parseParts(latest);
        int[] c = parseParts(current);
        int max = Math.max(l.length, c.length);
        for (int i = 0; i < max; i++) {
            int lv = i < l.length ? l[i] : 0;
            int cv = i < c.length ? c[i] : 0;
            if (lv != cv) {
                return lv > cv;
            }
        }
        return false;
    }

    private static int[] parseParts(String version) {
        String[] split = version.toLowerCase(Locale.ROOT).split("\\.");
        int[] nums = new int[split.length];
        for (int i = 0; i < split.length; i++) {
            String digits = split[i].replaceAll("[^0-9]", "");
            try {
                nums[i] = digits.isEmpty() ? 0 : Integer.parseInt(digits);
            } catch (NumberFormatException e) {
                nums[i] = 0;
            }
        }
        return nums;
    }
}
