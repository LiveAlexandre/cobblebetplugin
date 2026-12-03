package me.cobbleBet.gui;

import me.cobbleBet.Main;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.text.DecimalFormat;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public final class WalletReceipts implements Listener {
    private static final int LIMIT = 36;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d, HH:mm").withZone(ZoneId.systemDefault());
    private final Main plugin;
    private final DecimalFormat money = new DecimalFormat("#,##0.##");
    private final ThreadPoolExecutor writer = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(4096), runnable -> {
                Thread thread = new Thread(runnable, "CobbleBet wallet receipts");
                thread.setDaemon(true);
                return thread;
            });

    public WalletReceipts(Main plugin) {
        this.plugin = plugin;
    }

    public void record(UUID uuid, String kind, double before, double after, String transactionId) {
        if (!Double.isFinite(before) || !Double.isFinite(after) || before == after) return;
        String currency = Main.economyType.equalsIgnoreCase("vault") ? Main.vaultCurrencyName : Main.economyItem.name();
        Map<String, Object> entry = Map.of("kind", kind, "before", before, "after", after, "currency", currency,
                "at", System.currentTimeMillis(), "id", transactionId.isBlank() ? UUID.randomUUID().toString() : transactionId);
        try { writer.execute(() -> persist(uuid, entry, transactionId)); }
        catch (RejectedExecutionException error) { plugin.getLogger().warning("Wallet receipt queue is full or shutting down."); }
    }

    private void persist(UUID uuid, Map<String, Object> receipt, String transactionId) {
        try {
            Path target = file(uuid);
            List<Map<?, ?>> entries = new ArrayList<>(read(uuid));
            if (!transactionId.isBlank() && entries.stream().anyMatch(entry -> transactionId.equals(entry.get("id")))) return;
            entries.addFirst(receipt);
            YamlConfiguration data = new YamlConfiguration();
            data.set("receipts", entries.subList(0, Math.min(entries.size(), LIMIT)));
            Files.createDirectories(target.getParent());
            Path temp = Files.createTempFile(target.getParent(), "wallet-", ".tmp");
            try {
                Files.writeString(temp, data.saveToString());
                try { Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
                catch (AtomicMoveNotSupportedException ignored) { Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING); }
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (java.io.IOException | RuntimeException error) {
            plugin.getLogger().warning("Could not save a wallet receipt: " + error.getMessage());
        }
    }

    public void open(Player player) {
        UUID uuid = player.getUniqueId();
        Inventory previous = player.getOpenInventory().getTopInventory();
        try {
            writer.execute(() -> {
                List<Map<?, ?>> entries = read(uuid);
                if (plugin.isEnabled()) Bukkit.getScheduler().runTask(plugin, () -> {
                    if (player.isOnline() && player.getOpenInventory().getTopInventory() == previous) show(player, entries, 0, -1);
                });
            });
        } catch (RejectedExecutionException error) {
            player.sendMessage("§cWallet receipts are temporarily unavailable.");
        }
    }

    public void close() {
        writer.shutdown();
        try { writer.awaitTermination(1500, TimeUnit.MILLISECONDS); }
        catch (InterruptedException error) { Thread.currentThread().interrupt(); }
    }

    private Path file(UUID uuid) {
        return plugin.getDataFolder().toPath().resolve("wallet-receipts").resolve(uuid + ".yml");
    }

    private List<Map<?, ?>> read(UUID uuid) {
        return YamlConfiguration.loadConfiguration(file(uuid).toFile()).getMapList("receipts").stream()
                .filter(entry -> entry.get("before") instanceof Number && entry.get("after") instanceof Number && entry.get("at") instanceof Number)
                .limit(LIMIT).toList();
    }

    private void show(Player player, List<Map<?, ?>> entries, int page, int selected) {
        View view = new View(entries, page, selected);
        view.inventory = Bukkit.createInventory(view, 45, MenuTheme.title(selected < 0 ? "Wallet · Receipts" : "Wallet · Receipt"));
        MenuTheme.frame(view.inventory, Material.GRAY_STAINED_GLASS_PANE);
        if (selected >= 0) {
            view.inventory.setItem(22, receipt(entries.get(selected), false));
            view.inventory.setItem(36, MenuTheme.item(Material.ARROW, "All receipts", NamedTextColor.WHITE));
        } else {
            view.inventory.setItem(4, MenuTheme.item(Material.WRITABLE_BOOK, "Wallet receipts", NamedTextColor.GOLD, "Your latest transactions"));
            for (int i = 0; i < 21 && page * 21 + i < entries.size(); i++) {
                view.inventory.setItem(10 + i % 7 + i / 7 * 9, receipt(entries.get(page * 21 + i), true));
            }
            if (entries.isEmpty()) view.inventory.setItem(22, MenuTheme.item(Material.PAPER, "No receipts yet", NamedTextColor.GRAY));
            view.inventory.setItem(36, MenuTheme.item(Material.ARROW, page == 0 ? "Wallet" : "Previous page", NamedTextColor.WHITE));
            if ((page + 1) * 21 < entries.size()) view.inventory.setItem(44, MenuTheme.item(Material.ARROW, "Next page", NamedTextColor.WHITE));
        }
        player.openInventory(view.inventory);
    }

    private org.bukkit.inventory.ItemStack receipt(Map<?, ?> entry, boolean summary) {
        double before = ((Number) entry.get("before")).doubleValue();
        double after = ((Number) entry.get("after")).doubleValue();
        String currency = " " + entry.get("currency");
        String date = DATE.format(Instant.ofEpochMilli(((Number) entry.get("at")).longValue()));
        return MenuTheme.item(after > before ? Material.EMERALD : Material.PAPER,
                entry.get("kind") + "  " + (after > before ? "+" : "") + money.format(after - before) + currency,
                after > before ? NamedTextColor.GREEN : NamedTextColor.GOLD, date,
                "Before: " + money.format(before) + currency, "After: " + money.format(after) + currency,
                summary ? "Click to open receipt" : "Receipt: " + entry.get("id"));
    }

    @EventHandler public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof View view) || !(event.getWhoClicked() instanceof Player player)) return;
        event.setCancelled(true);
        if (event.getClickedInventory() != view.inventory) return;
        int slot = event.getRawSlot();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.getOpenInventory().getTopInventory() != view.inventory) return;
            if (slot == 36) {
                if (view.selected >= 0) show(player, view.entries, view.page, -1);
                else if (view.page > 0) show(player, view.entries, view.page - 1, -1);
                else plugin.menuController.openWallet(player);
            } else if (view.selected < 0 && slot == 44 && (view.page + 1) * 21 < view.entries.size()) {
                show(player, view.entries, view.page + 1, -1);
            } else if (view.selected < 0 && slot / 9 >= 1 && slot / 9 <= 3 && slot % 9 >= 1 && slot % 9 <= 7) {
                int index = view.page * 21 + (slot / 9 - 1) * 7 + slot % 9 - 1;
                if (index < view.entries.size()) show(player, view.entries, view.page, index);
            }
        });
    }

    @EventHandler public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof View) event.setCancelled(true);
    }

    private static final class View implements InventoryHolder {
        final List<Map<?, ?>> entries;
        final int page, selected;
        Inventory inventory;
        View(List<Map<?, ?>> entries, int page, int selected) { this.entries = entries; this.page = page; this.selected = selected; }
        @Override public Inventory getInventory() { return inventory; }
    }
}
