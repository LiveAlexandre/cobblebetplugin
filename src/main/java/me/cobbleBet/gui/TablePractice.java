package me.cobbleBet.gui;

import me.cobbleBet.Main;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.*;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/** Practice inventories never create a game session or touch a wallet. */
public final class TablePractice implements Listener {
    private static final int[] TILES = {11,12,13,14,15,20,21,22,23,24,29,30,31,32,33,38,39,40,41,42,47,48,49,50,51};
    private final Main plugin;

    public TablePractice(Main plugin) { this.plugin = plugin; }

    public void open(Player player, String game) {
        View view = new View(game);
        view.inventory = Bukkit.createInventory(view, 54, MenuTheme.title("Practice · " + game));
        reset(view);
        player.openInventory(view.inventory);
    }

    private void reset(View view) {
        view.inventory.clear();
        MenuTheme.frame(view.inventory, Material.CYAN_STAINED_GLASS_PANE);
        view.done = false;
        view.inventory.setItem(4, MenuTheme.item(Material.EXPERIENCE_BOTTLE, "Practice round", NamedTextColor.AQUA, "No stake or wallet rewards"));
        view.inventory.setItem(53, MenuTheme.item(Material.ARROW, "Reset practice", NamedTextColor.WHITE));
        switch (view.game) {
            case "mines" -> {
                view.mines.clear();
                view.revealed.clear();
                while (view.mines.size() < 3) view.mines.add(random(25));
                for (int slot : TILES) view.inventory.setItem(slot, MenuTheme.item(Material.CYAN_STAINED_GLASS_PANE, "Reveal tile", NamedTextColor.AQUA));
                view.inventory.setItem(45, MenuTheme.item(Material.EMERALD, "Practice cash out", NamedTextColor.GREEN, "Three hidden mines"));
            }
            case "blackjack" -> {
                view.hand.clear(); view.dealer.clear();
                for (int i = 0; i < 2; i++) { view.hand.add(draw()); view.dealer.add(draw()); }
                blackjack(view, false);
            }
            case "roulette" -> {
                view.inventory.setItem(20, MenuTheme.item(Material.RED_CONCRETE, "Red", NamedTextColor.RED, "18 of 37 pockets"));
                view.inventory.setItem(22, MenuTheme.item(Material.BLACK_CONCRETE, "Black", NamedTextColor.WHITE, "18 of 37 pockets"));
                view.inventory.setItem(24, MenuTheme.item(Material.LIME_CONCRETE, "Zero", NamedTextColor.GREEN, "1 of 37 pockets"));
            }
            case "plinko" -> view.inventory.setItem(22, MenuTheme.item(Material.SNOWBALL, "Drop a practice ball", NamedTextColor.LIGHT_PURPLE, "12 rows · medium risk"));
            case "coinflip" -> view.inventory.setItem(22, MenuTheme.item(Material.GOLD_NUGGET, "Flip", NamedTextColor.GOLD, "50% chance"));
        }
    }

    @EventHandler public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof View view) || !(event.getWhoClicked() instanceof Player player)) return;
        event.setCancelled(true);
        if (event.getClickedInventory() != view.inventory) return;
        if (!Main.premiumEnabled) return;
        int slot = event.getRawSlot();
        if (slot == 53) { reset(view); return; }
        if (view.done) return;
        switch (view.game) {
            case "coinflip" -> { if (slot == 22) finish(view, player, random(2) == 0 ? "Heads · You won" : "Tails · Try another flip"); }
            case "roulette" -> {
                if (slot != 20 && slot != 22 && slot != 24) return;
                int number = random(37);
                boolean red = Set.of(1,3,5,7,9,12,14,16,18,19,21,23,25,27,30,32,34,36).contains(number);
                String color = number == 0 ? "Zero" : red ? "Red" : "Black";
                boolean won = number == 0 ? slot == 24 : red ? slot == 20 : slot == 22;
                finish(view, player, number + " · " + color + (won ? " · You won" : " · No win"));
            }
            case "plinko" -> {
                if (slot != 22) return;
                int pocket = 0;
                for (int row = 0; row < 12; row++) {
                    pocket += random(2);
                    int rail = Math.min(6, (int) Math.round(pocket * 6.0 / (row + 1)));
                    view.inventory.setItem(10 + (row / 3) * 9 + rail, MenuTheme.item(Material.SNOWBALL, "Practice path", NamedTextColor.WHITE));
                }
                finish(view, player, "Pocket " + pocket + " · " + WagerPreview.money(WagerPreview.plinko("medium", 12, 1)[pocket]) + "×");
            }
            case "mines" -> {
                if (slot == 45 && !view.revealed.isEmpty()) {
                    finish(view, player, "Cashed out · " + view.revealed.size() + " safe tiles");
                    return;
                }
                for (int index = 0; index < TILES.length; index++) {
                    if (TILES[index] != slot || !view.revealed.add(index)) continue;
                    if (view.mines.contains(index)) {
                        for (int mine : view.mines) view.inventory.setItem(TILES[mine], MenuTheme.item(Material.TNT, "Mine", NamedTextColor.RED));
                        finish(view, player, "You hit a mine");
                    } else {
                        view.inventory.setItem(slot, MenuTheme.item(Material.EMERALD, "Safe", NamedTextColor.GREEN));
                        if (view.revealed.size() == 22) finish(view, player, "You cleared the field");
                    }
                    break;
                }
            }
            case "blackjack" -> {
                if (slot != 20 && slot != 24) return;
                if (slot == 20) {
                    view.hand.add(draw());
                    blackjack(view, false);
                    if (score(view.hand) > 21) finish(view, player, "Bust · " + score(view.hand));
                } else {
                    while (score(view.dealer) < 17) view.dealer.add(draw());
                    blackjack(view, true);
                    int dealer = score(view.dealer), hand = score(view.hand);
                    finish(view, player, dealer > 21 || hand > dealer ? "You won" : hand == dealer ? "Tie" : "Dealer won");
                }
            }
        }
    }

    private static void blackjack(View view, boolean reveal) {
        view.inventory.setItem(13, MenuTheme.item(Material.PAPER, "Dealer", NamedTextColor.GOLD,
                reveal ? view.dealer.toString() + " · " + score(view.dealer) : view.dealer.getFirst() + " and a hidden card"));
        view.inventory.setItem(31, MenuTheme.item(Material.PAPER, "Your hand · " + score(view.hand), NamedTextColor.AQUA, view.hand.toString(), "Ace counts as 1 or 11"));
        view.inventory.setItem(20, MenuTheme.item(Material.IRON_SWORD, "Hit", NamedTextColor.WHITE));
        view.inventory.setItem(24, MenuTheme.item(Material.SHIELD, "Stand", NamedTextColor.WHITE));
    }

    private static int draw() { return Math.min(10, random(13) + 1); }
    private static int random(int max) { return ThreadLocalRandom.current().nextInt(max); }
    private static int score(List<Integer> cards) {
        int sum = cards.stream().mapToInt(Integer::intValue).sum();
        return cards.contains(1) && sum <= 11 ? sum + 10 : sum;
    }

    private void finish(View view, Player player, String result) {
        view.done = true;
        view.inventory.setItem(4, MenuTheme.item(Material.PAPER, result, NamedTextColor.GOLD, "Practice · No wallet changes"));
        MenuTheme.sound(plugin, player, Sound.BLOCK_AMETHYST_BLOCK_CHIME, .45f, 1.1f);
    }

    @EventHandler public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof View) event.setCancelled(true);
    }

    private static final class View implements InventoryHolder {
        final String game;
        final Set<Integer> mines = new HashSet<>(), revealed = new HashSet<>();
        final List<Integer> hand = new ArrayList<>(), dealer = new ArrayList<>();
        Inventory inventory;
        boolean done;
        View(String game) { this.game = game; }
        @Override public Inventory getInventory() { return inventory; }
    }
}
