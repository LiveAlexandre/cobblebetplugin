package me.cobbleBet.gui;

import me.cobbleBet.Main;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.persistence.PersistentDataType;

import java.util.Locale;
import java.util.Map;

public final class ModelEditor implements Listener {
    private static final Map<Integer, String> GAME_SLOTS = Map.of(11, "coinflip", 12, "blackjack", 13, "mines", 14, "plinko", 15, "roulette");
    private final Main plugin;
    private final NamespacedKey marker;
    private final WorldBuilder builder;

    public ModelEditor(Main plugin) {
        this.plugin = plugin;
        marker = new NamespacedKey(plugin, "physical_model");
        builder = new WorldBuilder(plugin);
    }

    public static boolean isPreviewing(Player player) {
        var editor = Main.getInstance().modelEditor;
        return editor != null && editor.builder.active(player);
    }

    public boolean begin(Player player, BuilderDraft draft) { return builder.begin(player, draft, null); }
    public void close() { builder.close(); }
    public void undo(Player player, String token) { builder.undo(player, token); }

    public boolean move(Player player, String game, String id, boolean atFeet, float turn) {
        BuilderDraft draft = draft(player, game, id);
        if (draft == null) return missing(player);
        Location initial = null;
        if (turn != 0) {
            initial = draft.current().get();
            if (initial == null) return missing(player);
            initial.setYaw(initial.getYaw() + turn);
        } else if (atFeet) {
            initial = player.getLocation();
            initial.setY(Math.floor(initial.getY()) + draft.heightOffset());
            initial.setYaw(Math.round(initial.getYaw() / 22.5f) * 22.5f);
            initial.setPitch(0);
        }
        return builder.begin(player, draft, initial);
    }

    public void previewNew(Player player, String game) {
        if (!canEdit(player)) return;
        switch (game.toLowerCase(Locale.ROOT)) {
            case "coinflip" -> plugin.coinflipBoardManager.create(player, "classic", "COINFLIP");
            case "blackjack" -> plugin.blackjackTableManager.create(player, "classic", "world", "BLACKJACK");
            case "mines" -> plugin.minesFieldManager.create(player, "classic", "horizontal", "world", "MINES");
            case "roulette" -> plugin.rouletteTableManager.create(player, "classic", "ROULETTE");
            case "plinko" -> plugin.plinkoBoardManager.create(player, "classic", "PLINKO");
            default -> player.sendMessage("§eChoose coinflip, blackjack, mines, plinko, or roulette.");
        }
    }

    public void openBuildMenu(Player player) {
        if (!canEdit(player)) return;
        View view = new View(null, null);
        Inventory inventory = inventory(view, "CobbleBet · Build a game");
        inventory.setItem(11, MenuTheme.item(Material.GOLD_NUGGET, "The Gilded Flip", NamedTextColor.GOLD, "Coinflip · Freestanding market board"));
        inventory.setItem(12, MenuTheme.item(Material.PAPER, "Velvet Twenty-One", NamedTextColor.LIGHT_PURPLE, "Blackjack · Double-pedestal card table"));
        inventory.setItem(13, MenuTheme.item(Material.TNT, "Gemvault Grid", NamedTextColor.GREEN, "Mines · Inlaid tile cabinet"));
        inventory.setItem(14, MenuTheme.item(Material.SLIME_BALL, "Prism Drop", NamedTextColor.AQUA, "Plinko · Glass-trimmed drop tower"));
        inventory.setItem(15, MenuTheme.item(Material.RED_CONCRETE, "Obsidian Wheel", NamedTextColor.RED, "Roulette · Raised wheel and betting rail"));
        inventory.setItem(22, MenuTheme.item(Material.WRITABLE_BOOK, "Game settings", NamedTextColor.GRAY, "Choose a style, layout, or play mode."));
        player.openInventory(inventory);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void interact(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (event.getHand() != EquipmentSlot.HAND || !player.isSneaking() || !canEdit(player)) return;
        String model = event.getRightClicked().getPersistentDataContainer().get(marker, PersistentDataType.STRING);
        if (model == null) return;
        String[] parts = model.split(":");
        if (parts.length < 2) return;
        String id = parts[1].matches("[a-f0-9]{6}") ? parts[1] : parts.length > 2 ? parts[2] : "";
        if (!id.matches("[a-f0-9]{6}")) return;
        event.setCancelled(true);
        open(plugin, player, parts[0], id);
    }

    public static void open(Main plugin, Player player, String game, String id) {
        if (!canEdit(player)) return;
        BuilderDraft draft = plugin.modelEditor.draft(player, game, id);
        if (draft == null) { missing(player); return; }
        View view = new View(game, id);
        Inventory inventory = inventory(view, "CobbleBet · Edit model");
        inventory.setItem(4, MenuTheme.item(Material.ARMOR_STAND, draft.name(), NamedTextColor.GOLD, game + " · " + id));
        inventory.setItem(10, MenuTheme.item(Material.COMPASS, "Move model", NamedTextColor.AQUA, "Preview a new spot before moving."));
        inventory.setItem(13, MenuTheme.item(Material.REPEATER, "Adjust in place", NamedTextColor.WHITE, "Rotate or nudge from the current spot."));
        inventory.setItem(16, MenuTheme.item(Material.ANVIL, "Repair model", NamedTextColor.GREEN, "Rebuild at its saved location."));
        inventory.setItem(22, MenuTheme.item(Material.WRITABLE_BOOK, "Table rules · Plus", NamedTextColor.GOLD, "Configure public, VIP, or practice access."));
        player.openInventory(inventory);
    }

    private static Inventory inventory(View view, String title) {
        view.inventory = Bukkit.createInventory(view, 27, MenuTheme.title(title));
        MenuTheme.frame(view.inventory, Material.GRAY_STAINED_GLASS_PANE);
        return view.inventory;
    }

    @EventHandler public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof View view) || !(event.getWhoClicked() instanceof Player player)) return;
        event.setCancelled(true);
        if (event.getClickedInventory() != view.inventory || !canEdit(player)) return;
        int slot = event.getRawSlot();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!canEdit(player) || player.getOpenInventory().getTopInventory() != view.inventory) return;
            if (view.game == null) {
                if (GAME_SLOTS.containsKey(slot)) previewNew(player, GAME_SLOTS.get(slot));
                else if (slot == 22) plugin.menuController.openPhysicalGames(player);
                return;
            }
            BuilderDraft draft = draft(player, view.game, view.id);
            if (draft == null) { missing(player); return; }
            switch (slot) {
                case 10 -> builder.begin(player, draft, null);
                case 13 -> builder.begin(player, draft, draft.current().get());
                case 16 -> {
                    if (repair(player, view.game, view.id)) {
                        player.sendActionBar(Component.text("Model repaired.", NamedTextColor.GREEN));
                        MenuTheme.sound(plugin, player, Sound.BLOCK_NOTE_BLOCK_CHIME, .55f, 1.25f);
                    }
                }
                case 22 -> rules(player, view);
            }
        });
    }

    private void rules(Player player, View view) {
        if (!Main.premiumEnabled) { player.sendMessage("§eCustom table rules require CobbleBet Plus."); return; }
        player.closeInventory();
        String command = "/cobble table " + view.game + " " + view.id + " ";
        Component options = Component.text("Choose a table mode: ", NamedTextColor.GOLD);
        for (String mode : new String[]{"public", "vip", "practice"}) {
            options = options.append(Component.text("[" + mode + "] ", NamedTextColor.AQUA).clickEvent(ClickEvent.suggestCommand(command + mode + " ")));
        }
        player.sendMessage(options);
    }

    @EventHandler public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof View) event.setCancelled(true);
    }

    private static boolean canEdit(Player player) { return player.hasPermission("cobblebet.admin"); }

    private static boolean missing(Player player) {
        player.sendMessage(Component.text("No saved model matches that game and ID.", NamedTextColor.RED));
        return false;
    }

    private BuilderDraft draft(Player player, String game, String id) {
        return switch (game) {
            case "coinflip" -> plugin.coinflipBoardManager.moveDraft(player, id);
            case "blackjack" -> plugin.blackjackTableManager.moveDraft(player, id);
            case "mines" -> plugin.minesFieldManager.moveDraft(player, id);
            case "plinko" -> plugin.plinkoBoardManager.moveDraft(player, id);
            case "roulette" -> plugin.rouletteTableManager.moveDraft(player, id);
            default -> null;
        };
    }

    private boolean repair(Player player, String game, String id) {
        return switch (game) {
            case "coinflip" -> plugin.coinflipBoardManager.repair(player, id);
            case "blackjack" -> plugin.blackjackTableManager.repair(player, id);
            case "mines" -> plugin.minesFieldManager.repair(player, id);
            case "plinko" -> plugin.plinkoBoardManager.repair(player, id);
            case "roulette" -> plugin.rouletteTableManager.repair(player, id);
            default -> false;
        };
    }

    private static final class View implements InventoryHolder {
        final String game, id;
        Inventory inventory;
        View(String game, String id) { this.game = game; this.id = id; }
        @Override public Inventory getInventory() { return inventory; }
    }
}
