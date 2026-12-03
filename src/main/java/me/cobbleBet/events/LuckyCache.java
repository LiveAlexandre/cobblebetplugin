package me.cobbleBet.events;

import me.cobbleBet.Main;
import me.cobbleBet.gui.MenuTheme;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class LuckyCache implements Listener {
    private static final String CONFIG = "events.luckyCache.";
    private static final Set<Integer> OPTIONS = Set.of(11, 13, 15);
    private final Main plugin;
    private Event active;
    private BukkitTask timer;

    public LuckyCache(Main plugin) { this.plugin = plugin; }

    public void command(Player owner, String[] args) {
        if (args.length < 2) {
            owner.sendMessage("§e/cobble cache set <clue>  ·  start  ·  stop");
            return;
        }
        switch (args[1].toLowerCase(java.util.Locale.ROOT)) {
            case "set" -> {
                Block block = owner.getTargetBlockExact(12);
                if (block == null || args.length < 3) {
                    owner.sendMessage("§cLook at the cache block and enter a clue.");
                    return;
                }
                String clue = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
                plugin.getConfig().set(CONFIG + "location", block.getLocation());
                plugin.getConfig().set(CONFIG + "clue", clue.substring(0, Math.min(160, clue.length())));
                plugin.saveConfig();
                owner.sendMessage("§aSaved the Lucky Cache location and clue.");
            }
            case "start" -> start(owner);
            case "stop" -> { stop(); owner.sendMessage("§7Lucky Cache ended."); }
            default -> owner.sendMessage("§e/cobble cache set <clue>  ·  start  ·  stop");
        }
    }

    private void start(Player owner) {
        if (active != null) { owner.sendMessage("§cA Lucky Cache is already open."); return; }
        Location location = plugin.getConfig().getLocation(CONFIG + "location");
        if (location == null || location.getWorld() == null) { owner.sendMessage("§cSet the cache location first."); return; }
        Material prize = Material.matchMaterial(plugin.getConfig().getString(CONFIG + "prizeItem", "EMERALD"));
        if (prize == null || prize.isAir() || !prize.isItem()) { owner.sendMessage("§cChoose a valid Lucky Cache prizeItem in config.yml."); return; }
        int quantity = Math.max(1, Math.min(prize.getMaxStackSize(), plugin.getConfig().getInt(CONFIG + "prizeAmount", 5)));
        int minutes = Math.max(1, Math.min(60, plugin.getConfig().getInt(CONFIG + "minutes", 10)));
        active = new Event(location, new ItemStack(prize, quantity), System.currentTimeMillis() + minutes * 60_000L, new HashSet<>());
        String clue = plugin.getConfig().getString(CONFIG + "clue", "Look for the golden spark.");
        Bukkit.broadcast(Component.text("Lucky Cache · " + clue, NamedTextColor.GOLD));
        timer = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (active == null || System.currentTimeMillis() >= active.ends) {
                stop();
                Bukkit.broadcast(Component.text("The Lucky Cache has closed.", NamedTextColor.GRAY));
                return;
            }
            if (!MenuTheme.reducedMotion(plugin) && location.isChunkLoaded()) {
                location.getWorld().spawnParticle(Particle.WAX_ON, location.clone().add(.5, 1.1, .5), 3, .17, .1, .17, 0);
            }
        }, 0L, 40L);
    }

    public void stop() {
        active = null;
        if (timer != null) timer.cancel();
        timer = null;
    }

    @EventHandler(ignoreCancelled = true) public void interact(PlayerInteractEvent event) {
        Event current = active;
        if (current == null || System.currentTimeMillis() >= current.ends || event.getHand() != EquipmentSlot.HAND
                || event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null
                || !current.location.equals(event.getClickedBlock().getLocation())) return;
        event.setCancelled(true);
        Player player = event.getPlayer();
        if (current.attempted.contains(player.getUniqueId())) {
            player.sendActionBar(Component.text("You already opened this Lucky Cache.", NamedTextColor.GRAY));
            return;
        }
        View view = new View(current);
        view.inventory = Bukkit.createInventory(view, 27, MenuTheme.title("Lucky Cache"));
        MenuTheme.frame(view.inventory, Material.YELLOW_STAINED_GLASS_PANE);
        view.inventory.setItem(4, MenuTheme.item(Material.COMPASS, "Choose a seal", NamedTextColor.GOLD, "One free attempt", "One of the three seals reveals the prize."));
        for (int slot : OPTIONS) view.inventory.setItem(slot, MenuTheme.item(Material.CHEST, "Open this seal", NamedTextColor.YELLOW));
        player.openInventory(view.inventory);
    }

    @EventHandler public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof View view) || !(event.getWhoClicked() instanceof Player player)) return;
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (event.getClickedInventory() != view.inventory || !OPTIONS.contains(slot) || active != view.event
                || System.currentTimeMillis() >= view.event.ends || !view.event.attempted.add(player.getUniqueId())) return;
        int winner = 11 + 2 * ThreadLocalRandom.current().nextInt(3);
        boolean won = slot == winner;
        if (won) for (ItemStack leftover : player.getInventory().addItem(view.event.prize.clone()).values()) {
            player.getWorld().dropItem(player.getLocation(), leftover).setOwner(player.getUniqueId());
        }
        for (int option : OPTIONS) {
            view.inventory.setItem(option, MenuTheme.item(option == winner ? Material.EMERALD_BLOCK : Material.GRAY_DYE,
                    option == winner ? "Prize seal" : "Empty", option == winner ? NamedTextColor.GREEN : NamedTextColor.GRAY));
        }
        view.inventory.setItem(4, MenuTheme.item(won ? Material.EMERALD : Material.PAPER,
                won ? "Cache found" : "Seal opened", won ? NamedTextColor.GREEN : NamedTextColor.GRAY,
                won ? "Your prize has been delivered." : "Try again at the next Lucky Cache."));
        MenuTheme.sound(plugin, player, won ? Sound.BLOCK_AMETHYST_BLOCK_CHIME : Sound.BLOCK_CHEST_CLOSE, .65f, 1.15f);
    }

    @EventHandler public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof View) event.setCancelled(true);
    }

    private record Event(Location location, ItemStack prize, long ends, Set<UUID> attempted) {}
    private static final class View implements InventoryHolder {
        final Event event;
        Inventory inventory;
        View(Event event) { this.event = event; }
        @Override public Inventory getInventory() { return inventory; }
    }
}
