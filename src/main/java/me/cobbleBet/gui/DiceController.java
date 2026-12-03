package me.cobbleBet.gui;

import com.google.gson.JsonObject;
import me.cobbleBet.Main;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class DiceController implements Listener {
    private static final double[] STAKES = {1, 10, 50, 100, 500};
    private final Main plugin;
    private final Map<UUID, State> players = new HashMap<>();

    public DiceController(Main plugin) {
        this.plugin = plugin;
    }

    public boolean open(Player player) {
        if (Main.isPermissionRequired("gamble") && !player.hasPermission("cobblebet.gamble")) {
            player.sendMessage(Component.text("You do not have permission to play Dice.", NamedTextColor.RED));
            return true;
        }
        if (!plugin.requireGameEnabled(player, "dice")) return true;
        State state = players.computeIfAbsent(player.getUniqueId(), key -> new State());
        Holder holder = new Holder();
        holder.inventory = Bukkit.createInventory(holder, 45, MenuTheme.title("Dice · High or Low"));
        MenuTheme.gameFrame(holder.inventory, Material.BLUE_STAINED_GLASS_PANE);
        render(player, holder.inventory, state);
        player.openInventory(holder.inventory);
        return true;
    }

    private void render(Player player, Inventory inventory, State state) {
        int chance = state.over ? 100 - state.target : state.target;
        double multiplier = WagerPreview.payout(100.0 / chance * WagerPreview.factor(plugin, "dice"));
        double payout = WagerPreview.payout(state.stake * multiplier);
        inventory.setItem(4, MenuTheme.item(Material.GOLD_NUGGET, "Wallet " + money(plugin.getEconomyManager().getBalance(player)), NamedTextColor.GOLD));
        for (int index = 0; index < STAKES.length; index++) {
            double stake = STAKES[index];
            inventory.setItem(11 + index, MenuTheme.choice(Material.GOLD_INGOT, money(stake), stake == state.stake, "Select this stake"));
        }
        inventory.setItem(19, MenuTheme.choice(Material.FEATHER, "Roll under " + state.target, !state.over, "The roll must be below the target"));
        inventory.setItem(21, MenuTheme.item(Material.RED_DYE, "Lower target", NamedTextColor.WHITE, "Decrease by 5"));
        inventory.setItem(22, MenuTheme.item(Material.COMPASS, "Target " + state.target, NamedTextColor.AQUA, chance + "% win chance"));
        inventory.setItem(23, MenuTheme.item(Material.LIME_DYE, "Raise target", NamedTextColor.WHITE, "Increase by 5"));
        inventory.setItem(25, MenuTheme.choice(Material.BLAZE_POWDER, "Roll " + state.target + " or higher", state.over, "The roll can equal the target"));
        Result result = state.result;
        inventory.setItem(31, result == null
                ? MenuTheme.item(Material.QUARTZ, "Win returns " + money(payout), NamedTextColor.AQUA, "Stake " + money(state.stake), "Rolls range from 0.00 to 99.99")
                : MenuTheme.item(result.won ? Material.EMERALD : Material.GRAY_DYE,
                    String.format(Locale.US, "Rolled %.2f · %s", result.roll, result.won ? "Win" : "Loss"),
                    result.won ? NamedTextColor.GREEN : NamedTextColor.RED,
                    result.won ? "Returned " + money(result.payout) : "Lost " + money(result.stake)));
        inventory.setItem(40, MenuTheme.item(state.pending != null ? Material.CLOCK : Material.SLIME_BALL,
                state.pending != null ? "Rolling…" : "Roll for " + money(state.stake),
                state.pending != null ? NamedTextColor.GRAY : NamedTextColor.GREEN));
        inventory.setItem(44, MenuTheme.item(Material.BARRIER, "Close", NamedTextColor.RED));
    }

    @EventHandler
    public void click(InventoryClickEvent event) {
        Inventory inventory = event.getView().getTopInventory();
        if (!(inventory.getHolder() instanceof Holder) || !(event.getWhoClicked() instanceof Player player)) return;
        event.setCancelled(true);
        if (event.getClickedInventory() != inventory || !event.isLeftClick()) return;
        int slot = event.getRawSlot();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.getOpenInventory().getTopInventory() != inventory) return;
            State state = players.get(player.getUniqueId());
            if (state == null) return;
            if (slot == 44) { player.closeInventory(); return; }
            if (state.pending != null) return;
            if (slot >= 11 && slot <= 15) state.stake = STAKES[slot - 11];
            else if (slot == 19 || slot == 25) state.over = slot == 25;
            else if (slot == 21 || slot == 23) state.target = Math.max(5, Math.min(95, state.target + (slot == 21 ? -5 : 5)));
            else if (slot == 40) { roll(player, inventory, state); return; }
            else return;
            state.result = null;
            render(player, inventory, state);
        });
    }

    private void roll(Player player, Inventory inventory, State state) {
        if (!plugin.requireGameEnabled(player, "dice")) return;
        if (plugin.cobbleSocketClient == null || !plugin.cobbleSocketClient.isApproved()) {
            player.sendMessage(Component.text("CobbleBet is reconnecting. Try again shortly.", NamedTextColor.RED));
            return;
        }
        UUID request = UUID.randomUUID();
        JsonObject message = new JsonObject();
        message.addProperty("type", "diceAction");
        message.addProperty("playerUUID", player.getUniqueId().toString());
        message.addProperty("playerName", player.getName());
        message.addProperty("requestId", request.toString());
        message.addProperty("clientSeed", request.toString());
        message.addProperty("bet", state.stake);
        message.addProperty("direction", state.over ? "over" : "under");
        message.addProperty("target", state.target);
        try { plugin.cobbleSocketClient.send(message.toString()); }
        catch (RuntimeException error) {
            player.sendMessage(Component.text("Could not send the Dice roll.", NamedTextColor.RED));
            return;
        }
        state.pending = request;
        state.result = null;
        render(player, inventory, state);
        MenuTheme.sound(plugin, player, Sound.BLOCK_NOTE_BLOCK_HAT, .4f, 1.4f);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!request.equals(state.pending)) return;
            state.pending = null;
            if (player.isOnline()) {
                player.sendMessage(Component.text("Dice did not reply. Check your wallet before rolling again.", NamedTextColor.YELLOW));
                refresh(player, state);
            }
        }, 20L * 30);
    }

    public void accept(JsonObject message) {
        UUID uuid = UUID.fromString(message.get("playerUUID").getAsString());
        UUID request = UUID.fromString(message.get("requestId").getAsString());
        String event = message.get("event").getAsString();
        JsonObject data = message.getAsJsonObject("result");
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player player = Bukkit.getPlayer(uuid);
            State state = players.get(uuid);
            if (player == null || state == null || !request.equals(state.pending)) return;
            if (event.equals("error")) {
                state.pending = null;
                player.sendMessage(Component.text(data.get("message").getAsString(), NamedTextColor.RED));
                refresh(player, state);
                return;
            }
            Result result = new Result(data.get("roll").getAsDouble(), data.get("won").getAsBoolean(),
                    data.get("payout").getAsDouble(), state.stake);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!request.equals(state.pending) || !player.isOnline()) return;
                state.pending = null;
                state.result = result;
                refresh(player, state);
                if (!(player.getOpenInventory().getTopInventory().getHolder() instanceof Holder)) {
                    player.sendMessage(Component.text(String.format(Locale.US, "Dice rolled %.2f · %s", result.roll,
                            result.won ? "Returned " + money(result.payout) : "Lost " + money(result.stake)),
                            result.won ? NamedTextColor.GREEN : NamedTextColor.RED));
                }
                MenuTheme.sound(plugin, player, result.won ? Sound.BLOCK_NOTE_BLOCK_CHIME : Sound.BLOCK_NOTE_BLOCK_BASS, .55f, 1.1f);
            }, MenuTheme.reducedMotion(plugin) ? 1L : 12L);
        });
    }

    private void refresh(Player player, State state) {
        Inventory inventory = player.getOpenInventory().getTopInventory();
        if (inventory.getHolder() instanceof Holder) render(player, inventory, state);
    }

    @EventHandler public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Holder) event.setCancelled(true);
    }

    @EventHandler public void quit(PlayerQuitEvent event) {
        players.remove(event.getPlayer().getUniqueId());
    }

    private static String money(double amount) { return WagerPreview.money(amount); }

    private record Result(double roll, boolean won, double payout, double stake) {}

    private static final class State {
        double stake = STAKES[0];
        int target = 50;
        boolean over;
        UUID pending;
        Result result;
    }

    private static final class Holder implements InventoryHolder {
        Inventory inventory;
        @Override public Inventory getInventory() { return inventory; }
    }
}
