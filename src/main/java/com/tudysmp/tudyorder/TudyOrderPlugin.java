package com.tudysmp.tudyorder;

import com.tudysmp.tudyorder.storage.StorageFactory;
import com.tudysmp.tudyorder.storage.StorageProvider;
import com.tudysmp.tudyorder.storage.StorageProvider.DeliveryRecord;
import com.tudysmp.tudyorder.storage.StorageProvider.OrderRecord;
import io.papermc.paper.connection.PlayerGameConnection;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.reflect.Method;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@SuppressWarnings("UnstableApiUsage")
public final class TudyOrderPlugin extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private static final String NS = "tudyorder";
    private static final Key KEY_CLOSE = Key.key(NS, "close");
    private static final Key KEY_SEARCH_SUBMIT = Key.key(NS, "search_submit");
    private static final Key KEY_DRAFT_SEARCH = Key.key(NS, "draft_search");
    private static final Key KEY_DRAFT_AMOUNT = Key.key(NS, "draft_amount");
    private static final Key KEY_DRAFT_PRICE = Key.key(NS, "draft_price");
    private static final Key KEY_EDIT_ITEM = Key.key(NS, "edit_item");
    private static final Key KEY_EDIT_AMOUNT = Key.key(NS, "edit_amount");
    private static final Key KEY_EDIT_PRICE = Key.key(NS, "edit_price");
    private static final Key KEY_CONFIRM_ORDER = Key.key(NS, "confirm_order");
    private static final String PICK_PREFIX = "pick_";

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final DecimalFormat DEC = new DecimalFormat("0.##", DecimalFormatSymbols.getInstance(Locale.US));

    private static final int PAGE_SIZE = 45;
    private static final int SLOT_PREV = 45;
    private static final int SLOT_FILTER = 47;
    private static final int SLOT_SEARCH = 48;
    private static final int SLOT_MINE = 49;
    private static final int SLOT_NEW = 50;
    private static final int SLOT_DELIVERIES = 51;
    private static final int SLOT_NEXT = 53;

    private StorageProvider storage;
    private FileConfiguration messagesConfig;
    private NamespacedKey orderIdKey;
    private NamespacedKey deliveryIdKey;

    private final Map<Long, OrderRecord> orders = new ConcurrentHashMap<>();
    private final Map<Long, DeliveryRecord> deliveries = new ConcurrentHashMap<>();
    private final Map<UUID, OrderDraft> drafts = new ConcurrentHashMap<>();
    private final List<Material> orderableMaterials = new ArrayList<>();

    private Object vaultEconomy;
    private Method econGetBalance;
    private Method econWithdraw;
    private Method econDeposit;

    private enum SortMode {
        NEWEST("En Yeni"),
        HIGHEST_PRICE("En Yüksek Fiyat"),
        LOWEST_PRICE("En Düşük Fiyat");

        final String label;
        SortMode(String label) { this.label = label; }
        SortMode next() {
            return switch (this) {
                case NEWEST -> HIGHEST_PRICE;
                case HIGHEST_PRICE -> LOWEST_PRICE;
                case LOWEST_PRICE -> NEWEST;
            };
        }
    }

    private enum ViewMode {
        ALL, MINE, DELIVERIES
    }

    private static final class OrderDraft {
        Material material;
        int amount = 64;
        double unitPrice = 100.0;
        String searchFilter = "";
    }

    private static final class MarketHolder implements InventoryHolder {
        final ViewMode view;
        final SortMode sort;
        final String search;
        final int page;
        Inventory inventory;

        MarketHolder(ViewMode view, SortMode sort, String search, int page) {
            this.view = view;
            this.sort = sort;
            this.search = search == null ? "" : search;
            this.page = page;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final class DeliverHolder implements InventoryHolder {
        final long orderId;
        Inventory inventory;

        DeliverHolder(long orderId) {
            this.orderId = orderId;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadMessages();
        this.orderIdKey = new NamespacedKey(this, "order_id");
        this.deliveryIdKey = new NamespacedKey(this, "delivery_id");

        for (Material m : Material.values()) {
            if (m.isItem() && !m.isAir() && !m.name().startsWith("LEGACY_")) {
                orderableMaterials.add(m);
            }
        }
        orderableMaterials.sort(Comparator.comparing(Enum::name));

        hookVault();

        this.storage = StorageFactory.create(this);
        this.storage.init();
        this.storage.loadAllOrders().thenAccept(list -> {
            orders.clear();
            for (OrderRecord rec : list) {
                orders.put(rec.id(), rec);
            }
        });
        this.storage.loadAllDeliveries().thenAccept(list -> {
            deliveries.clear();
            for (DeliveryRecord rec : list) {
                deliveries.put(rec.id(), rec);
            }
        });

        registerCmd("order");
        registerCmd("tudyorder");
        getServer().getPluginManager().registerEvents(this, this);
                new com.tudysmp.tudyorder.util.UpdateChecker(this).checkAsync();
getLogger().info("TudyOrder başarıyla yüklendi!");
    }

    @Override
    public void onDisable() {
        if (storage != null) {
            storage.close();
        }
    }

    private void registerCmd(String name) {
        PluginCommand cmd = getCommand(name);
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
    }

    private void loadMessages() {
        ensureLocaleFile("en");
        ensureLocaleFile("tr");
        String locale = getConfig().getString("locale", "en").trim().toLowerCase(Locale.ROOT);
        Path path = getDataPath().resolve("locale").resolve("messages_" + locale + ".yml");
        if (!Files.isRegularFile(path)) {
            path = getDataPath().resolve("locale").resolve("messages_en.yml");
        }
        this.messagesConfig = YamlConfiguration.loadConfiguration(path.toFile());
    }

    private void ensureLocaleFile(String code) {
        String resource = "locale/messages_" + code + ".yml";
        Path path = getDataPath().resolve("locale").resolve("messages_" + code + ".yml");
        if (!Files.isRegularFile(path)) {
            try {
                if (getResource(resource) != null) {
                    saveResource(resource, false);
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void hookVault() {
        try {
            Class<?> econClass = Class.forName("net.milkbowl.vault.economy.Economy");
            RegisteredServiceProvider<?> rsp = getServer().getServicesManager().getRegistration(econClass);
            if (rsp != null && rsp.getProvider() != null) {
                vaultEconomy = rsp.getProvider();
                econGetBalance = econClass.getMethod("getBalance", OfflinePlayer.class);
                econWithdraw = econClass.getMethod("withdrawPlayer", OfflinePlayer.class, double.class);
                econDeposit = econClass.getMethod("depositPlayer", OfflinePlayer.class, double.class);
            }
        } catch (Throwable ignored) {
            vaultEconomy = null;
        }
    }

    private double getBalance(OfflinePlayer player) {
        if (vaultEconomy == null || econGetBalance == null) return 0.0;
        try {
            return ((Number) econGetBalance.invoke(vaultEconomy, player)).doubleValue();
        } catch (Throwable ignored) {
            return 0.0;
        }
    }

    private boolean withdraw(OfflinePlayer player, double amount) {
        if (vaultEconomy == null || econWithdraw == null) return false;
        try {
            if (getBalance(player) < amount) return false;
            Object resp = econWithdraw.invoke(vaultEconomy, player, amount);
            Method ok = resp.getClass().getMethod("transactionSuccess");
            return Boolean.TRUE.equals(ok.invoke(resp));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void deposit(OfflinePlayer player, double amount) {
        if (vaultEconomy == null || econDeposit == null || amount <= 0) return;
        try {
            econDeposit.invoke(vaultEconomy, player, amount);
        } catch (Throwable ignored) {
        }
    }

    // ==================== COMMANDS ====================

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String cmd = command.getName().toLowerCase(Locale.ROOT);
        if ("tudyorder".equals(cmd)) {
            if (!sender.hasPermission("tudyorder.admin")) {
                sendMsg(sender, "no-permission");
                return true;
            }
            if (args.length == 1 && "reload".equalsIgnoreCase(args[0])) {
                reloadConfig();
                loadMessages();
                sendMsg(sender, "reloaded");
                return true;
            }
            sender.sendMessage(MM.deserialize("<gray>Kullanım: <white>/tudyorder reload</white></gray>"));
            return true;
        }

        if (!(sender instanceof Player player)) {
            sendMsg(sender, "only-players");
            return true;
        }

        String search = args.length > 0 ? String.join(" ", args).trim() : "";
        openMarket(player, ViewMode.ALL, SortMode.NEWEST, search, 0);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if ("tudyorder".equalsIgnoreCase(command.getName())) {
            if (args.length == 1 && sender.hasPermission("tudyorder.admin")) {
                return List.of("reload");
            }
            return List.of();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (Material m : orderableMaterials) {
                String n = m.name().toLowerCase(Locale.ROOT);
                if (n.contains(prefix)) {
                    out.add(n);
                    if (out.size() >= 20) break;
                }
            }
            return out;
        }
        return List.of();
    }

    // ==================== MARKET GUI ====================

    private void openMarket(Player player, ViewMode view, SortMode sort, String search, int page) {
        String titleStr = switch (view) {
            case ALL -> search.isBlank()
                    ? "ꜱɪᴘᴀʀɪşʟᴇʀ (" + (page + 1) + ")"
                    : "ꜱɪᴘᴀʀɪş · " + search + " (" + (page + 1) + ")";
            case MINE -> "ꜱɪᴘᴀʀɪşʟᴇʀɪᴍ (" + (page + 1) + ")";
            case DELIVERIES -> "ᴛᴇꜱʟɪᴍ ᴀʟ (" + (page + 1) + ")";
        };

        MarketHolder holder = new MarketHolder(view, sort, search, Math.max(0, page));
        Inventory inv = Bukkit.createInventory(holder, 54, Component.text(titleStr, NamedTextColor.DARK_GRAY));
        holder.inventory = inv;

        if (view == ViewMode.DELIVERIES) {
            List<DeliveryRecord> list = new ArrayList<>();
            for (DeliveryRecord d : deliveries.values()) {
                if (d.buyerUuid().equals(player.getUniqueId())) {
                    list.add(d);
                }
            }
            int totalPages = Math.max(1, (int) Math.ceil(list.size() / (double) PAGE_SIZE));
            int safePage = Math.min(holder.page, totalPages - 1);
            int start = safePage * PAGE_SIZE;
            int end = Math.min(start + PAGE_SIZE, list.size());

            for (int i = start; i < end; i++) {
                DeliveryRecord d = list.get(i);
                Material mat = Material.matchMaterial(d.materialName());
                if (mat == null || !mat.isItem()) mat = Material.PAPER;
                ItemStack icon = new ItemStack(mat, Math.min(64, Math.max(1, d.amount())));
                ItemMeta meta = icon.getItemMeta();
                meta.displayName(plain(formatMaterialName(mat), NamedTextColor.WHITE));
                meta.lore(List.of(
                        plain("Miktar: ", NamedTextColor.GRAY).append(plain(String.valueOf(d.amount()), NamedTextColor.AQUA)),
                        Component.empty(),
                        plain("Envanterine almak için tıkla", NamedTextColor.GRAY)
                ));
                meta.getPersistentDataContainer().set(deliveryIdKey, PersistentDataType.LONG, d.id());
                icon.setItemMeta(meta);
                inv.setItem(i - start, icon);
            }
            populateBottomBar(inv, view, sort, search, safePage, totalPages);
        } else {
            List<OrderRecord> list = new ArrayList<>();
            String q = search.toLowerCase(Locale.ROOT);
            for (OrderRecord o : orders.values()) {
                if (o.remainingAmount() <= 0) continue;
                if (view == ViewMode.MINE && !o.buyerUuid().equals(player.getUniqueId())) continue;
                if (!q.isBlank()) {
                    String mName = o.materialName().toLowerCase(Locale.ROOT);
                    String pretty = formatMaterialName(Material.matchMaterial(o.materialName())).toLowerCase(Locale.ROOT);
                    if (!mName.contains(q) && !pretty.contains(q) && !o.buyerName().toLowerCase(Locale.ROOT).contains(q)) {
                        continue;
                    }
                }
                list.add(o);
            }

            Comparator<OrderRecord> cmp = switch (sort) {
                case NEWEST -> Comparator.comparingLong(OrderRecord::createdAt).reversed();
                case HIGHEST_PRICE -> Comparator.comparingDouble(OrderRecord::unitPrice).reversed();
                case LOWEST_PRICE -> Comparator.comparingDouble(OrderRecord::unitPrice);
            };
            list.sort(cmp);

            int totalPages = Math.max(1, (int) Math.ceil(list.size() / (double) PAGE_SIZE));
            int safePage = Math.min(holder.page, totalPages - 1);
            int start = safePage * PAGE_SIZE;
            int end = Math.min(start + PAGE_SIZE, list.size());

            for (int i = start; i < end; i++) {
                OrderRecord o = list.get(i);
                Material mat = Material.matchMaterial(o.materialName());
                if (mat == null || !mat.isItem()) mat = Material.PAPER;
                ItemStack icon = new ItemStack(mat);
                ItemMeta meta = icon.getItemMeta();
                meta.displayName(plain(formatMaterialName(mat), NamedTextColor.WHITE));
                List<Component> lore = new ArrayList<>();
                lore.add(plain("$" + formatShort(o.unitPrice()), NamedTextColor.AQUA)
                        .append(plain(" / adet", NamedTextColor.GRAY)));
                lore.add(plain(o.deliveredAmount() + "/" + o.targetAmount() + " teslim edildi", NamedTextColor.GRAY));
                lore.add(plain("Alıcı: ", NamedTextColor.GRAY).append(plain(o.buyerName(), NamedTextColor.WHITE)));
                lore.add(Component.empty());
                if (view == ViewMode.MINE) {
                    lore.add(plain("İptal etmek için tıkla", NamedTextColor.GRAY));
                } else {
                    lore.add(plain("Eşya teslim etmek için tıkla", NamedTextColor.GRAY));
                }
                meta.lore(lore);
                meta.getPersistentDataContainer().set(orderIdKey, PersistentDataType.LONG, o.id());
                icon.setItemMeta(meta);
                inv.setItem(i - start, icon);
            }
            populateBottomBar(inv, view, sort, search, safePage, totalPages);
        }

        player.openInventory(inv);
    }

    private void populateBottomBar(Inventory inv, ViewMode view, SortMode sort, String search, int page, int totalPages) {
        if (page > 0) {
            inv.setItem(SLOT_PREV, uiItem(Material.ARROW, "Önceki Sayfa", NamedTextColor.WHITE,
                    List.of(plain("Sayfa " + page + " / " + totalPages, NamedTextColor.GRAY))));
        }

        List<Component> filterLore = new ArrayList<>();
        filterLore.add(plain("Değiştirmek için tıkla", NamedTextColor.GRAY));
        filterLore.add(Component.empty());
        for (SortMode m : SortMode.values()) {
            filterLore.add(plain("• " + m.label, m == sort ? NamedTextColor.AQUA : NamedTextColor.GRAY));
        }
        inv.setItem(SLOT_FILTER, uiItem(Material.HOPPER, "Filtrele", NamedTextColor.WHITE, filterLore));

        List<Component> searchLore = new ArrayList<>();
        if (search.isBlank()) {
            searchLore.add(plain("Eşya aramak için tıkla", NamedTextColor.GRAY));
        } else {
            searchLore.add(plain("Aktif arama: ", NamedTextColor.GRAY).append(plain(search, NamedTextColor.AQUA)));
            searchLore.add(plain("Değiştirmek için tıkla", NamedTextColor.GRAY));
        }
        inv.setItem(SLOT_SEARCH, uiItem(Material.OAK_SIGN, "Eşya Ara", NamedTextColor.WHITE, searchLore));

        inv.setItem(SLOT_MINE, uiItem(Material.CHEST,
                view == ViewMode.MINE ? "Tüm Siparişler" : "Siparişlerim",
                view == ViewMode.MINE ? NamedTextColor.AQUA : NamedTextColor.WHITE,
                List.of(plain(view == ViewMode.MINE ? "Pazara dönmek için tıkla" : "Kendi siparişlerini gör", NamedTextColor.GRAY))));

        inv.setItem(SLOT_NEW, uiItem(Material.WRITABLE_BOOK, "Yeni Sipariş", NamedTextColor.AQUA,
                List.of(plain("Yeni alım siparişi oluştur", NamedTextColor.GRAY))));

        inv.setItem(SLOT_DELIVERIES, uiItem(Material.ENDER_CHEST,
                view == ViewMode.DELIVERIES ? "Tüm Siparişler" : "Teslim Al",
                view == ViewMode.DELIVERIES ? NamedTextColor.AQUA : NamedTextColor.WHITE,
                List.of(plain("Teslim edilen eşyaları al", NamedTextColor.GRAY))));

        if (page + 1 < totalPages) {
            inv.setItem(SLOT_NEXT, uiItem(Material.ARROW, "Sonraki Sayfa", NamedTextColor.WHITE,
                    List.of(plain("Sayfa " + (page + 2) + " / " + totalPages, NamedTextColor.GRAY))));
        }
    }

    private void openDeliverGui(Player player, OrderRecord order) {
        Material mat = Material.matchMaterial(order.materialName());
        String itemName = formatMaterialName(mat);
        DeliverHolder holder = new DeliverHolder(order.id());
        Inventory inv = Bukkit.createInventory(holder, 36,
                Component.text("ᴛᴇꜱʟɪᴍ ᴇᴛ · " + itemName + " (" + order.remainingAmount() + ")", NamedTextColor.DARK_GRAY));
        holder.inventory = inv;
        player.openInventory(inv);
    }

    // ==================== INVENTORY EVENTS ====================

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof MarketHolder holder)) return;

        event.setCancelled(true);
        if (event.getClickedInventory() != top) return;

        int slot = event.getRawSlot();
        if (slot == SLOT_PREV && holder.page > 0) {
            openMarket(player, holder.view, holder.sort, holder.search, holder.page - 1);
            return;
        }
        if (slot == SLOT_NEXT) {
            openMarket(player, holder.view, holder.sort, holder.search, holder.page + 1);
            return;
        }
        if (slot == SLOT_FILTER) {
            openMarket(player, holder.view, holder.sort.next(), holder.search, 0);
            return;
        }
        if (slot == SLOT_SEARCH) {
            player.closeInventory();
            openSearchDialog(player, holder.search);
            return;
        }
        if (slot == SLOT_MINE) {
            ViewMode nextView = holder.view == ViewMode.MINE ? ViewMode.ALL : ViewMode.MINE;
            openMarket(player, nextView, holder.sort, holder.search, 0);
            return;
        }
        if (slot == SLOT_NEW) {
            player.closeInventory();
            OrderDraft draft = new OrderDraft();
            drafts.put(player.getUniqueId(), draft);
            openChooseItemDialog(player, "");
            return;
        }
        if (slot == SLOT_DELIVERIES) {
            ViewMode nextView = holder.view == ViewMode.DELIVERIES ? ViewMode.ALL : ViewMode.DELIVERIES;
            openMarket(player, nextView, holder.sort, holder.search, 0);
            return;
        }

        if (slot < 0 || slot >= PAGE_SIZE) return;
        ItemStack clicked = event.getCurrentItem();
        if (clicked == null || clicked.getType().isAir() || !clicked.hasItemMeta()) return;
        ItemMeta meta = clicked.getItemMeta();

        if (holder.view == ViewMode.DELIVERIES) {
            Long delId = meta.getPersistentDataContainer().get(deliveryIdKey, PersistentDataType.LONG);
            if (delId == null) return;
            DeliveryRecord rec = deliveries.remove(delId);
            if (rec == null) {
                openMarket(player, holder.view, holder.sort, holder.search, holder.page);
                return;
            }
            storage.deleteDelivery(delId);
            Material mat = Material.matchMaterial(rec.materialName());
            if (mat != null && mat.isItem()) {
                giveItems(player, mat, rec.amount());
                sendMsg(player, "claimed-delivery",
                        "amount", String.valueOf(rec.amount()),
                        "item", formatMaterialName(mat));
            }
            openMarket(player, holder.view, holder.sort, holder.search, holder.page);
            return;
        }

        Long orderId = meta.getPersistentDataContainer().get(orderIdKey, PersistentDataType.LONG);
        if (orderId == null) return;
        OrderRecord order = orders.get(orderId);
        if (order == null) {
            sendMsg(player, "order-unavailable");
            openMarket(player, holder.view, holder.sort, holder.search, holder.page);
            return;
        }

        if (holder.view == ViewMode.MINE && order.buyerUuid().equals(player.getUniqueId())) {
            OrderRecord removed = orders.remove(orderId);
            if (removed != null) {
                storage.deleteOrder(orderId);
                if (removed.escrowRemaining() > 0) {
                    deposit(player, removed.escrowRemaining());
                }
                sendMsg(player, "order-cancelled", "refund", formatShort(removed.escrowRemaining()));
            }
            openMarket(player, holder.view, holder.sort, holder.search, holder.page);
            return;
        }

        if (order.buyerUuid().equals(player.getUniqueId())) {
            sendMsg(player, "cannot-deliver-own");
            return;
        }

        openDeliverGui(player, order);
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        Inventory inv = event.getInventory();
        if (!(inv.getHolder() instanceof DeliverHolder holder)) return;

        OrderRecord order = orders.get(holder.orderId);
        if (order == null) {
            returnAllItems(player, inv);
            sendMsg(player, "order-unavailable");
            return;
        }

        Material targetMat = Material.matchMaterial(order.materialName());
        if (targetMat == null) {
            returnAllItems(player, inv);
            return;
        }

        int needed = order.remainingAmount();
        int accepted = 0;
        List<ItemStack> toReturn = new ArrayList<>();

        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack item = inv.getItem(i);
            if (item == null || item.getType().isAir()) continue;
            inv.setItem(i, null);

            if (item.getType() == targetMat && needed > 0) {
                int take = Math.min(item.getAmount(), needed);
                accepted += take;
                needed -= take;
                if (item.getAmount() > take) {
                    ItemStack rem = item.clone();
                    rem.setAmount(item.getAmount() - take);
                    toReturn.add(rem);
                }
            } else {
                toReturn.add(item);
            }
        }

        for (ItemStack ret : toReturn) {
            giveStack(player, ret);
        }

        if (accepted <= 0) {
            sendMsg(player, "nothing-delivered");
            return;
        }

        double earned = Math.min(accepted * order.unitPrice(), order.escrowRemaining());
        int newDelivered = order.deliveredAmount() + accepted;
        double newEscrow = Math.max(0.0, order.escrowRemaining() - earned);

        if (newDelivered >= order.targetAmount()) {
            orders.remove(order.id());
            storage.deleteOrder(order.id());
        } else {
            OrderRecord updated = new OrderRecord(
                    order.id(), order.buyerUuid(), order.buyerName(), order.materialName(),
                    order.targetAmount(), newDelivered, order.unitPrice(), newEscrow, order.createdAt()
            );
            orders.put(order.id(), updated);
            storage.updateOrderProgress(order.id(), newDelivered, newEscrow);
        }

        long now = System.currentTimeMillis();
        final int deliveredFinal = accepted;
        storage.insertDelivery(order.buyerUuid(), order.materialName(), deliveredFinal, now).thenAccept(delId -> {
            if (delId > 0) {
                deliveries.put(delId, new DeliveryRecord(delId, order.buyerUuid(), order.materialName(), deliveredFinal, now));
            }
        });

        deposit(player, earned);

        String itemName = formatMaterialName(targetMat);
        sendMsg(player, "delivered-seller",
                "amount", String.valueOf(accepted),
                "item", itemName,
                "earned", formatShort(earned));

        Player buyer = Bukkit.getPlayer(order.buyerUuid());
        if (buyer != null && buyer.isOnline()) {
            sendMsg(buyer, "delivered-buyer",
                    "deliverer", player.getName(),
                    "amount", String.valueOf(accepted),
                    "item", itemName);
        }
    }

    // ==================== PAPER DIALOGS (SEARCH & NEW ORDER) ====================

    private void openSearchDialog(Player player, String initial) {
        ActionButton submitBtn = ActionButton.builder(MM.deserialize(messagesConfig.getString("dialog.search-button", "<aqua>Search</aqua>")))
                .width(120)
                .action(DialogAction.customClick(KEY_SEARCH_SUBMIT, null))
                .build();
        ActionButton cancelBtn = ActionButton.builder(MM.deserialize(messagesConfig.getString("dialog.cancel-button", "<red>Cancel</red>")))
                .width(120)
                .action(DialogAction.customClick(KEY_CLOSE, null))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(MM.deserialize(messagesConfig.getString("dialog.search-title", "<aqua>ꜱᴇᴀʀᴄʜ ᴏʀᴅᴇʀꜱ</aqua>")))
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .inputs(List.of(
                                DialogInput.text("query", MM.deserialize(messagesConfig.getString("dialog.search-input", "<gray>Item or player name</gray>")))
                                        .initial(initial == null ? "" : initial)
                                        .width(200)
                                        .build()
                        ))
                        .build())
                .type(DialogType.confirmation(submitBtn, cancelBtn))
        );
        player.showDialog(dialog);
    }

    private void openChooseItemDialog(Player player, String filter) {
        String q = filter == null ? "" : filter.trim().toLowerCase(Locale.ROOT);
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(ActionButton.builder(MM.deserialize(messagesConfig.getString("dialog.filter-search-button", "<aqua>Filter / Search</aqua>")))
                .width(110)
                .action(DialogAction.customClick(KEY_DRAFT_SEARCH, null))
                .build());

        int added = 0;
        for (Material m : orderableMaterials) {
            String raw = m.name().toLowerCase(Locale.ROOT);
            String pretty = formatMaterialName(m).toLowerCase(Locale.ROOT);
            if (!q.isBlank() && !raw.contains(q) && !pretty.contains(q)) {
                continue;
            }
            buttons.add(ActionButton.builder(Component.text(formatMaterialName(m), NamedTextColor.WHITE))
                    .width(110)
                    .action(DialogAction.customClick(Key.key(NS, PICK_PREFIX + raw), null))
                    .build());
            added++;
            if (added >= 44) break;
        }

        ActionButton cancelBtn = ActionButton.builder(MM.deserialize(messagesConfig.getString("dialog.cancel-button", "<red>Cancel</red>")))
                .width(140)
                .action(DialogAction.customClick(KEY_CLOSE, null))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(MM.deserialize(messagesConfig.getString("dialog.choose-item-title", "<aqua>ᴏʀᴅᴇʀ · ꜱᴇʟᴇᴄᴛ ɪᴛᴇᴍ</aqua>")))
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .inputs(List.of(
                                DialogInput.text("search", MM.deserialize(messagesConfig.getString("dialog.choose-item-input", "<gray>Search Item</gray>")))
                                        .initial(filter == null ? "" : filter)
                                        .width(200)
                                        .build()
                        ))
                        .build())
                .type(DialogType.multiAction(buttons, cancelBtn, 3))
        );
        player.showDialog(dialog);
    }

    private void openAmountDialog(Player player, OrderDraft draft) {
        int maxAmount = getConfig().getInt("order.max-amount", 10000);
        ActionButton nextBtn = ActionButton.builder(MM.deserialize(messagesConfig.getString("dialog.next-button", "<green>Next</green>")))
                .width(120)
                .action(DialogAction.customClick(KEY_DRAFT_AMOUNT, null))
                .build();
        ActionButton cancelBtn = ActionButton.builder(MM.deserialize(messagesConfig.getString("dialog.cancel-button", "<red>Cancel</red>")))
                .width(120)
                .action(DialogAction.customClick(KEY_CLOSE, null))
                .build();

        String itemLabel = messagesConfig.getString("dialog.label-item", "Item");
        String amountLabel = messagesConfig.getString("dialog.label-amount", "Amount");

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(MM.deserialize(messagesConfig.getString("dialog.amount-title", "<aqua>ᴏʀᴅᴇʀ · ᴀᴍᴏᴜɴᴛ</aqua>")))
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(List.of(
                                DialogBody.item(new ItemStack(draft.material)).build(),
                                DialogBody.plainMessage(MM.deserialize("<gray>" + itemLabel + ": <white>" + formatMaterialName(draft.material) + "</white></gray>"))
                        ))
                        .inputs(List.of(
                                DialogInput.text("amount", Component.text(amountLabel + " (1 - " + maxAmount + ")", NamedTextColor.GRAY))
                                        .initial(String.valueOf(draft.amount))
                                        .width(180)
                                        .build()
                        ))
                        .build())
                .type(DialogType.confirmation(nextBtn, cancelBtn))
        );
        player.showDialog(dialog);
    }

    private void openPriceDialog(Player player, OrderDraft draft) {
        double minPrice = getConfig().getDouble("order.min-unit-price", 1.0);
        ActionButton nextBtn = ActionButton.builder(MM.deserialize(messagesConfig.getString("dialog.review-button", "<green>Review Order</green>")))
                .width(130)
                .action(DialogAction.customClick(KEY_DRAFT_PRICE, null))
                .build();
        ActionButton cancelBtn = ActionButton.builder(MM.deserialize(messagesConfig.getString("dialog.cancel-button", "<red>Cancel</red>")))
                .width(120)
                .action(DialogAction.customClick(KEY_CLOSE, null))
                .build();

        String itemLabel = messagesConfig.getString("dialog.label-item", "Item");
        String amountLabel = messagesConfig.getString("dialog.label-amount", "Amount");
        String unitPriceInput = messagesConfig.getString("dialog.unit-price-input", "Unit Price (Min $<min>)")
                .replace("<min>", DEC.format(minPrice));

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(MM.deserialize(messagesConfig.getString("dialog.price-title", "<aqua>ᴏʀᴅᴇʀ · ᴜɴɪᴛ ᴘʀɪᴄᴇ</aqua>")))
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(List.of(
                                DialogBody.item(new ItemStack(draft.material)).build(),
                                DialogBody.plainMessage(MM.deserialize(
                                        "<gray>" + itemLabel + ": <white>" + formatMaterialName(draft.material)
                                                + "</white> · " + amountLabel + ": <white>" + draft.amount + "</white></gray>"))
                        ))
                        .inputs(List.of(
                                DialogInput.text("price", Component.text(unitPriceInput, NamedTextColor.GRAY))
                                        .initial(DEC.format(draft.unitPrice))
                                        .width(180)
                                        .build()
                        ))
                        .build())
                .type(DialogType.confirmation(nextBtn, cancelBtn))
        );
        player.showDialog(dialog);
    }

    private void openReviewDialog(Player player, OrderDraft draft) {
        double total = draft.amount * draft.unitPrice;
        List<ActionButton> buttons = List.of(
                ActionButton.builder(MM.deserialize(messagesConfig.getString("dialog.edit-item-button", "<white>Change Item</white>")))
                        .width(140)
                        .action(DialogAction.customClick(KEY_EDIT_ITEM, null))
                        .build(),
                ActionButton.builder(MM.deserialize(messagesConfig.getString("dialog.edit-amount-button", "<white>Change Amount</white>")))
                        .width(140)
                        .action(DialogAction.customClick(KEY_EDIT_AMOUNT, null))
                        .build(),
                ActionButton.builder(MM.deserialize(messagesConfig.getString("dialog.edit-price-button", "<white>Change Price</white>")))
                        .width(140)
                        .action(DialogAction.customClick(KEY_EDIT_PRICE, null))
                        .build(),
                ActionButton.builder(MM.deserialize(messagesConfig.getString("dialog.create-order-button", "<green>Create Order</green>")))
                        .width(140)
                        .action(DialogAction.customClick(KEY_CONFIRM_ORDER, null))
                        .build()
        );
        ActionButton cancelBtn = ActionButton.builder(MM.deserialize(messagesConfig.getString("dialog.cancel-button", "<red>Cancel</red>")))
                .width(140)
                .action(DialogAction.customClick(KEY_CLOSE, null))
                .build();

        String itemLabel = messagesConfig.getString("dialog.label-item", "Item");
        String amountLabel = messagesConfig.getString("dialog.label-amount", "Amount");
        String unitLabel = messagesConfig.getString("dialog.label-unit-price", "Unit Price");
        String totalLabel = messagesConfig.getString("dialog.label-total-cost", "Total Cost");

        Component summary = MM.deserialize(
                "<gray>" + itemLabel + ": <white>" + formatMaterialName(draft.material) + "</white>\n"
                        + amountLabel + ": <white>" + draft.amount + "</white>\n"
                        + unitLabel + ": <aqua>$" + formatShort(draft.unitPrice) + "</aqua>\n"
                        + totalLabel + ": <aqua>$" + formatShort(total) + "</aqua></gray>"
        );

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(MM.deserialize(messagesConfig.getString("dialog.review-title", "<aqua>ʀᴇᴠɪᴇᴡ ᴏʀᴅᴇʀ</aqua>")))
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(List.of(
                                DialogBody.item(new ItemStack(draft.material)).build(),
                                DialogBody.plainMessage(summary)
                        ))
                        .build())
                .type(DialogType.multiAction(buttons, cancelBtn, 2))
        );
        player.showDialog(dialog);
    }

    @EventHandler
    public void onCustomClick(PlayerCustomClickEvent event) {
        Key id = event.getIdentifier();
        if (!NS.equals(id.namespace())) return;
        if (!(event.getCommonConnection() instanceof PlayerGameConnection conn)) return;

        Player player = conn.getPlayer();
        DialogResponseView view = event.getDialogResponseView();
        String val = id.value();

        player.getScheduler().run(this, task -> {
            if (id.equals(KEY_CLOSE)) {
                drafts.remove(player.getUniqueId());
                player.closeDialog();
                return;
            }
            if (id.equals(KEY_SEARCH_SUBMIT)) {
                String q = view != null ? view.getText("query") : "";
                player.closeDialog();
                openMarket(player, ViewMode.ALL, SortMode.NEWEST, q != null ? q.trim() : "", 0);
                return;
            }
            if (id.equals(KEY_DRAFT_SEARCH)) {
                String q = view != null ? view.getText("search") : "";
                OrderDraft draft = drafts.computeIfAbsent(player.getUniqueId(), k -> new OrderDraft());
                draft.searchFilter = q != null ? q.trim() : "";
                openChooseItemDialog(player, draft.searchFilter);
                return;
            }
            if (val.startsWith(PICK_PREFIX)) {
                String matName = val.substring(PICK_PREFIX.length()).toUpperCase(Locale.ROOT);
                Material mat = Material.matchMaterial(matName);
                if (mat != null && mat.isItem()) {
                    OrderDraft draft = drafts.computeIfAbsent(player.getUniqueId(), k -> new OrderDraft());
                    draft.material = mat;
                    openAmountDialog(player, draft);
                }
                return;
            }
            if (id.equals(KEY_DRAFT_AMOUNT)) {
                OrderDraft draft = drafts.get(player.getUniqueId());
                if (draft == null || draft.material == null) {
                    player.closeDialog();
                    return;
                }
                int maxAmount = getConfig().getInt("order.max-amount", 10000);
                String raw = view != null ? view.getText("amount") : null;
                int parsed = parsePositiveInt(raw);
                if (parsed < 1 || parsed > maxAmount) {
                    sendMsg(player, "invalid-number");
                    openAmountDialog(player, draft);
                    return;
                }
                draft.amount = parsed;
                openPriceDialog(player, draft);
                return;
            }
            if (id.equals(KEY_DRAFT_PRICE)) {
                OrderDraft draft = drafts.get(player.getUniqueId());
                if (draft == null || draft.material == null) {
                    player.closeDialog();
                    return;
                }
                double minPrice = getConfig().getDouble("order.min-unit-price", 1.0);
                String raw = view != null ? view.getText("price") : null;
                double parsed = parsePositiveDouble(raw);
                if (parsed < minPrice) {
                    sendMsg(player, "invalid-number");
                    openPriceDialog(player, draft);
                    return;
                }
                draft.unitPrice = parsed;
                openReviewDialog(player, draft);
                return;
            }
            if (id.equals(KEY_EDIT_ITEM)) {
                OrderDraft draft = drafts.computeIfAbsent(player.getUniqueId(), k -> new OrderDraft());
                openChooseItemDialog(player, draft.searchFilter);
                return;
            }
            if (id.equals(KEY_EDIT_AMOUNT)) {
                OrderDraft draft = drafts.get(player.getUniqueId());
                if (draft != null && draft.material != null) openAmountDialog(player, draft);
                return;
            }
            if (id.equals(KEY_EDIT_PRICE)) {
                OrderDraft draft = drafts.get(player.getUniqueId());
                if (draft != null && draft.material != null) openPriceDialog(player, draft);
                return;
            }
            if (id.equals(KEY_CONFIRM_ORDER)) {
                OrderDraft draft = drafts.remove(player.getUniqueId());
                player.closeDialog();
                if (draft == null || draft.material == null) return;
                finalizeOrder(player, draft);
            }
        }, null);
    }

    private int getMaxOrders(Player player) {
        if (player.hasPermission("tudyorder.limit.unlimited")) {
            return Integer.MAX_VALUE;
        }
        int max = getConfig().getInt("order.max-orders-per-player", 5);
        String prefix = "tudyorder.limit.";
        for (org.bukkit.permissions.PermissionAttachmentInfo info : player.getEffectivePermissions()) {
            if (!info.getValue()) continue;
            String perm = info.getPermission().toLowerCase(Locale.ROOT);
            if (perm.startsWith(prefix)) {
                try {
                    max = Math.max(max, Integer.parseInt(perm.substring(prefix.length())));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return max;
    }

    private void finalizeOrder(Player player, OrderDraft draft) {
        int maxOrders = getMaxOrders(player);
        long current = orders.values().stream()
                .filter(o -> o.buyerUuid().equals(player.getUniqueId()))
                .count();
        if (current >= maxOrders) {
            sendMsg(player, "limit-reached", "max", String.valueOf(maxOrders));
            return;
        }

        double total = draft.amount * draft.unitPrice;
        if (!withdraw(player, total)) {
            sendMsg(player, "insufficient-funds", "total", formatShort(total));
            return;
        }

        long now = System.currentTimeMillis();
        String matName = draft.material.name();
        storage.insertOrder(player.getUniqueId(), player.getName(), matName, draft.amount, draft.unitPrice, total, now)
                .thenAccept(newId -> {
                    if (newId > 0) {
                        orders.put(newId, new OrderRecord(
                                newId, player.getUniqueId(), player.getName(), matName,
                                draft.amount, 0, draft.unitPrice, total, now
                        ));
                    }
                });

        String itemName = formatMaterialName(draft.material);
        String priceStr = formatShort(draft.unitPrice);
        String totalStr = formatShort(total);

        sendMsg(player, "order-created",
                "amount", String.valueOf(draft.amount),
                "item", itemName,
                "price", priceStr,
                "total", totalStr);

        Component broadcast = MM.deserialize(
                "<white>" + player.getName() + "</white> <gray>sipariş verdi: <white>" + draft.amount + "x " + itemName
                        + "</white> · Tanesi <aqua>$" + priceStr + "</aqua> · <white>/siparis " + player.getName() + "</white></gray>"
        )
                .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/siparis " + player.getName()))
                .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(
                        Component.text(player.getName() + " oyuncusunun siparişlerini görüntülemek için tıkla", NamedTextColor.GRAY)
                ));
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (isSettingEnabled("isOrderAlertsEnabled", online.getUniqueId(), true)) {
                online.sendMessage(broadcast);
            }
        }
    }

    private boolean isSettingEnabled(String methodName, UUID uuid, boolean fallback) {
        org.bukkit.plugin.Plugin settings = Bukkit.getPluginManager().getPlugin("TudySettings");
        if (settings == null || !settings.isEnabled()) {
            return fallback;
        }
        try {
            Method m = settings.getClass().getMethod(methodName, UUID.class);
            Object res = m.invoke(settings, uuid);
            return res instanceof Boolean b ? b : fallback;
        } catch (ReflectiveOperationException ignored) {
            return fallback;
        }
    }

    // ==================== HELPERS ====================

    private void returnAllItems(Player player, Inventory inv) {
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack item = inv.getItem(i);
            if (item != null && !item.getType().isAir()) {
                inv.setItem(i, null);
                giveStack(player, item);
            }
        }
    }

    private void giveItems(Player player, Material mat, int amount) {
        int maxStack = mat.getMaxStackSize();
        int remaining = amount;
        while (remaining > 0) {
            int count = Math.min(remaining, maxStack);
            giveStack(player, new ItemStack(mat, count));
            remaining -= count;
        }
    }

    private void giveStack(Player player, ItemStack stack) {
        Map<Integer, ItemStack> overflow = player.getInventory().addItem(stack);
        for (ItemStack drop : overflow.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), drop);
        }
    }

    private ItemStack uiItem(Material mat, String name, NamedTextColor color, List<Component> lore) {
        ItemStack stack = new ItemStack(mat);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(plain(name, color));
        meta.lore(lore);
        stack.setItemMeta(meta);
        return stack;
    }

    private Component plain(String text, NamedTextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    private String formatMaterialName(Material mat) {
        if (mat == null) return "Bilinmeyen";
        String[] parts = mat.name().toLowerCase(Locale.ROOT).split("_");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].isEmpty()) continue;
            if (i > 0) sb.append(' ');
            sb.append(Character.toUpperCase(parts[i].charAt(0))).append(parts[i].substring(1));
        }
        return sb.toString();
    }

    private int parsePositiveInt(String raw) {
        if (raw == null) return -1;
        try {
            return Integer.parseInt(raw.trim().replace(",", ""));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private double parsePositiveDouble(String raw) {
        if (raw == null) return -1.0;
        String s = raw.trim().toLowerCase(Locale.ROOT).replace(",", ".").replace("$", "");
        double mult = 1.0;
        if (s.endsWith("k")) { mult = 1_000.0; s = s.substring(0, s.length() - 1); }
        else if (s.endsWith("m")) { mult = 1_000_000.0; s = s.substring(0, s.length() - 1); }
        else if (s.endsWith("b")) { mult = 1_000_000_000.0; s = s.substring(0, s.length() - 1); }
        else if (s.endsWith("t")) { mult = 1_000_000_000_000.0; s = s.substring(0, s.length() - 1); }
        try {
            double v = Double.parseDouble(s) * mult;
            return Double.isFinite(v) ? v : -1.0;
        } catch (NumberFormatException e) {
            return -1.0;
        }
    }

    public static String formatShort(double value) {
        double abs = Math.abs(value);
        if (abs >= 1_000_000_000_000.0) return DEC.format(value / 1_000_000_000_000.0) + "T";
        if (abs >= 1_000_000_000.0) return DEC.format(value / 1_000_000_000.0) + "B";
        if (abs >= 1_000_000.0) return DEC.format(value / 1_000_000.0) + "M";
        if (abs >= 1_000.0) return DEC.format(value / 1_000.0) + "K";
        return DEC.format(value);
    }

    private void sendMsg(CommandSender target, String key, String... kv) {
        String base = "messages." + key;
        String type = messagesConfig.getString(base + ".type", "CHAT").toUpperCase(Locale.ROOT);
        String text = replaceAll(messagesConfig.getString(base + ".text", ""), kv);
        if (text.isBlank()) return;
        Component comp = MM.deserialize(text);
        if (target instanceof Player p) {
            switch (type) {
                case "ACTIONBAR" -> p.sendActionBar(comp);
                case "TITLE" -> {
                    String sub = replaceAll(messagesConfig.getString(base + ".subtitle", ""), kv);
                    p.showTitle(Title.title(comp, MM.deserialize(sub),
                            Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(2), Duration.ofMillis(400))));
                }
                default -> p.sendMessage(comp);
            }
        } else {
            target.sendMessage(comp);
        }
    }

    private String replaceAll(String raw, String... kv) {
        if (raw == null) return "";
        String out = raw;
        for (int i = 0; i + 1 < kv.length; i += 2) {
            out = out.replace("<" + kv[i] + ">", kv[i + 1]);
        }
        return out;
    }
}
