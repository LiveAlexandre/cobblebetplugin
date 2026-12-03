package me.cobbleBet.gui;

import me.cobbleBet.Main;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.*;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import java.util.*;
import java.util.function.BooleanSupplier;

public final class TableAccess implements Listener {
    private static final Set<String> GAMES = Set.of("coinflip", "blackjack", "mines", "roulette", "plinko");
    private static final Rule PUBLIC = new Rule("public", "", .1, 1e12);
    private final Main plugin;
    private final TablePractice practice;
    private final NamespacedKey marker;
    private final Map<String, Queue> queues = new HashMap<>();
    private final Map<UUID, Map<String, Quote>> quotes = new HashMap<>();
    private final Map<UUID, Map<String, String>> tables = new HashMap<>();

    public TableAccess(Main plugin) {
        this.plugin = plugin;
        this.practice = new TablePractice(plugin);
        marker = new NamespacedKey(plugin, "physical_model");
        Bukkit.getPluginManager().registerEvents(practice, plugin);
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 10L, 10L);
    }

    private Rule rule(String game, String id) {
        if (!Main.premiumEnabled || id == null) return PUBLIC;
        String path = "tableRules." + game + "." + id + ".";
        var config = plugin.getConfig();
        return new Rule(config.getString(path + "mode", "public"), config.getString(path + "permission", ""),
                config.getDouble(path + "min", .1), config.getDouble(path + "max", 1e12));
    }

    public boolean allowWager(Player player, String game, String id, double total) {
        Rule rule = rule(game, id);
        if (!eligible(player, rule)) return false;
        if (rule.mode.equals("practice")) {
            player.sendMessage("§eThis layout is practice-only. Use the physical table to start.");
            return false;
        }
        if (total + 1e-8 < rule.min || total > rule.max + 1e-8) {
            player.sendMessage("§cThis table accepts a total stake of " + WagerPreview.money(rule.min) + "–" + WagerPreview.money(rule.max) + ".");
            return false;
        }
        return true;
    }

    public void bind(Player player, String game, String id) {
        var byGame = tables.computeIfAbsent(player.getUniqueId(), ignored -> new HashMap<>());
        if (id == null) byGame.remove(game); else byGame.put(game, id);
    }

    public boolean allowWager(Player player, String game, double total) {
        return allowWager(player, game, tables.getOrDefault(player.getUniqueId(), Map.of()).get(game), total);
    }

    private boolean eligible(Player player, Rule rule) {
        if (Main.isPermissionRequired("gamble") && !player.hasPermission("cobblebet.gamble")) {
            player.sendMessage("§cYou don't have permission to use this table.");
            return false;
        }
        if (rule.mode.equals("permission") && !player.hasPermission(rule.permission)) {
            player.sendMessage("§cThis table is restricted to players with " + rule.permission + ".");
            return false;
        }
        return true;
    }

    public boolean enter(Player player, String game, String id, Location location, BooleanSupplier occupied) {
        Rule rule = rule(game, id);
        if (!eligible(player, rule)) return false;
        if (rule.mode.equals("practice")) { practice.open(player, game); return false; }
        if (!plugin.requireGameEnabled(player, game)) return false;
        String key = game + ":" + id;
        Queue queue = queues.get(key);
        if (queue != null) offer(queue);
        UUID uuid = player.getUniqueId();
        if (!occupied.getAsBoolean() && (queue == null || queue.reserved == null || queue.reserved.equals(uuid))) {
            if (queue != null) {
                queue.waiting.remove(uuid);
                if (uuid.equals(queue.reserved)) queue.reserved = null;
            }
            return true;
        }
        if (queue == null) {
            queue = new Queue(location.clone(), occupied);
            queues.put(key, queue);
        }
        if (queue.waiting.size() >= 20 && !queue.waiting.contains(uuid)) {
            player.sendActionBar(Component.text("This table’s queue is full.", NamedTextColor.GRAY));
            return false;
        }
        Queue selected = queue;
        if (!uuid.equals(selected.reserved) && !selected.waiting.contains(uuid)) {
            leave(uuid);
            queues.put(key, selected);
            selected.waiting.add(uuid);
            player.sendMessage(Component.text("Queued for " + game + " · Position " + selected.waiting.size() + " ", NamedTextColor.GOLD)
                    .append(Component.text("[Leave queue]", NamedTextColor.GRAY).clickEvent(ClickEvent.runCommand("/cobble queue leave"))));
        } else {
            player.sendActionBar(Component.text("You’re already in this table’s queue.", NamedTextColor.GOLD));
        }
        return false;
    }

    public void leave(Player player) {
        leave(player.getUniqueId());
        player.sendActionBar(Component.text("Table queue cleared.", NamedTextColor.GRAY));
    }

    private void leave(UUID uuid) {
        for (Queue queue : queues.values()) {
            queue.waiting.remove(uuid);
            if (uuid.equals(queue.reserved)) queue.reserved = null;
        }
    }

    private Player nearby(UUID uuid, Location origin) {
        Player player = Bukkit.getPlayer(uuid);
        return player != null && player.getWorld().equals(origin.getWorld())
                && player.getLocation().distanceSquared(origin) <= 144 ? player : null;
    }

    private void offer(Queue queue) {
        long now = System.currentTimeMillis();
        if (queue.reserved != null && (now >= queue.until || nearby(queue.reserved, queue.origin) == null)) queue.reserved = null;
        if (queue.reserved != null || queue.occupied.getAsBoolean()) return;
        while (!queue.waiting.isEmpty()) {
            UUID uuid = queue.waiting.removeFirst();
            Player player = nearby(uuid, queue.origin);
            if (player == null) continue;
            queue.reserved = uuid;
            queue.until = now + 12_000;
            player.sendMessage("§aYour table is ready. Right-click it within 12 seconds.");
            MenuTheme.sound(plugin, player, Sound.BLOCK_NOTE_BLOCK_CHIME, .65f, 1.2f);
            return;
        }
    }

    public void clear(String game, String id) {
        queues.remove(game + ":" + id);
    }

    public void clearGame(String game) {
        queues.keySet().removeIf(key -> key.startsWith(game + ":"));
    }

    public void quote(Player player, String game, double stake, int option, String risk, int balls, String selection) {
        quotes.computeIfAbsent(player.getUniqueId(), ignored -> new HashMap<>()).put(game, new Quote(stake, option, risk, balls, selection));
    }

    private void tick() {
        queues.values().forEach(this::offer);
        queues.values().removeIf(queue -> queue.waiting.isEmpty() && queue.reserved == null);
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!player.isSneaking() || ModelEditor.isPreviewing(player)) continue;
            var trace = player.getWorld().rayTrace(player.getEyeLocation(), player.getEyeLocation().getDirection(), 5,
                    FluidCollisionMode.NEVER, true, 0, entity -> entity instanceof Interaction
                            && entity.getPersistentDataContainer().has(marker, PersistentDataType.STRING));
            if (trace == null || trace.getHitEntity() == null) continue;
            String[] parts = Objects.requireNonNull(trace.getHitEntity().getPersistentDataContainer().get(marker, PersistentDataType.STRING)).split(":");
            if (parts.length < 2 || !GAMES.contains(parts[0])) continue;
            String game = parts[0];
            String id = parts[1].matches("[a-f0-9]{6}") ? parts[1] : parts.length > 2 ? parts[2] : "";
            Rule rule = rule(game, id);
            if (rule.mode.equals("practice")) {
                player.sendActionBar(Component.text("Practice table · No stake or wallet rewards", NamedTextColor.AQUA));
                continue;
            }
            Quote quote = quotes.getOrDefault(player.getUniqueId(), Map.of()).get(game);
            if (quote == null) quote = new Quote(10, game.equals("mines") ? 3 : 12, "medium", 1, "red");
            String selection = quote.selection;
            if (game.equals("roulette")) {
                selection = plugin.rouletteTableManager.aimedChoice(id, player);
                if (selection == null) selection = quote.selection;
            }
            String[] lines = WagerPreview.lines(plugin, game, quote.stake, quote.option, quote.risk, quote.balls, selection);
            String label = game.equals("roulette") ? "Roulette · " + selection : game;
            player.sendActionBar(Component.text(label + " · " + WagerPreview.money(quote.stake * quote.balls)
                    + " stake · " + lines[game.equals("mines") ? 2 : 1], NamedTextColor.GOLD));
        }
    }

    public void configure(Player player, String[] args) {
        if (!Main.premiumEnabled) { player.sendMessage("§eCustom table rules require CobbleBet Plus."); return; }
        if (args.length < 4 || !GAMES.contains(args[1]) || !args[2].matches("[a-f0-9]{6}") || !exists(args[1], args[2])) {
            player.sendMessage("§e/cobble table <game> <id> <public|vip|practice> [min max] [permission]");
            return;
        }
        String game = args[1], id = args[2], mode = args[3];
        if (!Set.of("public", "vip", "practice").contains(mode)) { player.sendMessage("§cChoose public, vip, or practice."); return; }
        double min = .1, max = 1e12;
        try {
            if (args.length >= 5) min = Double.parseDouble(args[4]);
            if (args.length >= 6) max = Double.parseDouble(args[5]);
            if (!Double.isFinite(min) || !Double.isFinite(max) || min < .1 || max < min || max > 1e12) throw new NumberFormatException();
        } catch (NumberFormatException error) {
            player.sendMessage("§cEnter a valid minimum and maximum stake (0.1 to 1 trillion).");
            return;
        }
        String permission = args.length >= 7 ? args[6] : "cobblebet.table." + game + "." + id;
        if (!permission.matches("[a-z0-9_.-]{3,96}")) { player.sendMessage("§cEnter a valid permission node."); return; }
        String path = "tableRules." + game + "." + id + ".";
        plugin.getConfig().set(path + "mode", mode.equals("vip") ? "permission" : mode);
        plugin.getConfig().set(path + "permission", permission);
        plugin.getConfig().set(path + "min", min);
        plugin.getConfig().set(path + "max", max);
        plugin.saveConfig();
        clear(game, id);
        player.sendMessage("§aUpdated " + game + " " + id + " · " + mode + (mode.equals("vip") ? " · " + permission : ""));
    }

    private boolean exists(String game, String id) {
        return switch (game) {
            case "coinflip" -> plugin.coinflipBoardManager.summary(id) != null;
            case "blackjack" -> plugin.blackjackTableManager.summary(id) != null;
            case "mines" -> plugin.minesFieldManager.summary(id) != null;
            case "roulette" -> plugin.rouletteTableManager.summary(id) != null;
            case "plinko" -> plugin.plinkoBoardManager.summary(id) != null;
            default -> false;
        };
    }

    @EventHandler public void quit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        quotes.remove(uuid);
        tables.remove(uuid);
        leave(uuid);
    }

    private record Rule(String mode, String permission, double min, double max) {}
    private record Quote(double stake, int option, String risk, int balls, String selection) {}
    private static final class Queue {
        final Location origin;
        final BooleanSupplier occupied;
        final LinkedList<UUID> waiting = new LinkedList<>();
        UUID reserved;
        long until;
        Queue(Location origin, BooleanSupplier occupied) { this.origin = origin; this.occupied = occupied; }
    }
}
