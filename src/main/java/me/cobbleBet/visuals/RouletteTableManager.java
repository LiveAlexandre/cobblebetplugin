package me.cobbleBet.visuals;

import me.cobbleBet.Main;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.*;

public final class RouletteTableManager implements Listener {
    private static final float FOOTPRINT_SCALE = .76f;
    private static final double TABLE_DEPTH = 3.24 * FOOTPRINT_SCALE;
    private static final double WHEEL_RIGHT = -1.05;
    private static final double WHEEL_FORWARD = -.25;
    private static final double WHEEL_RADIUS = .70;
    private static final int POCKETS = 19;
    private static final double BET_RIGHT = .98;
    private static final float BET_WIDTH = 1.45f;
    private static final float BET_DEPTH = .34f;
    private static final double BET_LABEL_HEIGHT = .965;

    private final Main plugin;
    private final NamespacedKey key;
    private final Map<String, View> tables = new LinkedHashMap<>();
    private final Map<String, UUID> activePlayers = new HashMap<>();

    public RouletteTableManager(Main plugin) { this.plugin = plugin; this.key = new NamespacedKey(plugin, "roulette_table_action"); }

    public void load() {
        clearAll();
        List<?> rows = plugin.getDataStore().getMapList("physicalGames.roulette.tables");
        for (Object value : rows) {
            if (!(value instanceof Map<?, ?> row)) continue;
            try {
                World world = Bukkit.getWorld(String.valueOf(row.get("world")));
                Style style = Style.parse(String.valueOf(row.get("style")));
                if (world == null || style == null) continue;
                style = PremiumModels.loaded(style, Style.CLASSIC);
                Location location = new Location(world, number(row.get("x")), number(row.get("y")), number(row.get("z")), (float) number(row.get("yaw")), 0);
                String id = String.valueOf(row.get("id")), name = cleanName(String.valueOf(row.get("name")));
                boolean glowing = Boolean.parseBoolean(String.valueOf(row.get("glowing")));
                spawn(new Table(id, location, style, name, glowing));
            } catch (RuntimeException error) { plugin.getLogger().warning("Skipped invalid Roulette table: " + error.getMessage()); }
        }
    }

    public boolean create(Player player, String styleName, String name) {
        Style style = Style.parse(styleName);
        if (style == null) { player.sendMessage("§cUnknown Roulette style. Use: " + String.join(", ", styles())); return false; }
        if (!PremiumModels.allowed(player, style.id)) return false;
        String cleanName = cleanName(name);
        return plugin.modelEditor.begin(player, new me.cobbleBet.gui.BuilderDraft("roulette", null, cleanName, .03, TABLE_DEPTH,
                location -> renderDraft(id -> new Table(id, location, style, cleanName, false)),
                location -> PremiumModels.allowed(player, style.id) && install(new Table(nextId(), location, style, cleanName, false), null), null));
    }

    public boolean moveHere(Player player, String id) {
        return plugin.modelEditor.move(player, "roulette", id, true, 0);
    }
    public boolean moveThere(Player player, String id) {
        return plugin.modelEditor.move(player, "roulette", id, false, 0);
    }
    public boolean rotateByDegrees(Player player, String id, float degrees) {
        return plugin.modelEditor.move(player, "roulette", id, false, degrees);
    }
    public boolean changeStyle(Player player, String id, String styleName) { View view = available(player, id); Style style = Style.parse(styleName); if (view == null) return false; if (style == null) { player.sendMessage("§cUnknown Roulette style."); return false; } if (!PremiumModels.allowed(player, style.id)) return false; replace(view, new Table(view.table.id, view.table.location, style, view.table.name, view.table.glowing)); return true; }
    public boolean toggleGlow(Player player, String id) { View view = available(player, id); if (view == null) return false; replace(view, new Table(view.table.id, view.table.location, view.table.style, view.table.name, !view.table.glowing)); return true; }
    public boolean rename(Player player, String id, String name) { View view = available(player, id); if (view == null) return false; replace(view, new Table(view.table.id, view.table.location, view.table.style, cleanName(name), view.table.glowing)); return true; }
    public boolean remove(Player player, String id) { View view = available(player, id); if (view == null) return false; view.remove(); tables.remove(view.table.id); activePlayers.remove(view.table.id); save(); return true; }

    public Set<String> styles() { return PremiumModels.styles("royal", "modern", "nether"); }
    public List<TableSummary> summaries() { return tables.values().stream().map(view -> view.table.summary()).toList(); }
    public TableSummary summary(String id) { View view = find(id); return view == null ? null : view.table.summary(); }
    public void clearAll() { plugin.tableAccess.clearGame("roulette"); tables.values().forEach(View::remove); tables.clear(); activePlayers.clear(); }

    public me.cobbleBet.gui.BuilderDraft moveDraft(Player player, String id) {
        View view = find(id);
        if (view == null) return null;
        Table source = view.table;
        return new me.cobbleBet.gui.BuilderDraft("roulette", source.id, source.name, .03, TABLE_DEPTH,
                location -> renderDraft(previewId -> new Table(previewId, location, source.style, source.name, source.glowing)),
                location -> {
                    View current = find(id);
                    if (current == null || !(available(player, id) != null)) return false;
                    Table original = current.table;
                    return install(new Table(original.id, location, original.style, original.name, original.glowing), original);
                }, () -> {
                    View current = find(id);
                    return current == null ? null : current.table.location.clone();
                });
    }

    private void renderDraft(java.util.function.Function<String, Table> model) {
        String temporaryId = nextId();
        try { spawn(model.apply(temporaryId)); }
        finally { tables.remove(temporaryId); }
    }

    private boolean install(Table model, Table previous) {
        try {
            spawn(model);
            save();
            if (previous != null) plugin.tableAccess.clear("roulette", previous.id);
            return true;
        } catch (RuntimeException error) {
            View failed = tables.remove(model.id);
            if (failed != null) failed.remove();
            if (previous != null) spawn(previous);
            plugin.getLogger().warning("Could not save roulette placement: " + error.getMessage());
            return false;
        }
    }

    public void animate(String id, UUID player, int result, String color, boolean won, double payout, String selection) {
        View view = find(id);
        if (view == null || !player.equals(activePlayers.get(id))) return;
        clearDynamic(view);
        int generation = ++view.animationGeneration;
        ItemDisplay ball = item(view.table, wheelPoint(view.table, 0, 1.02), Material.SNOWBALL, .18f);
        boolean spectators = plugin.getConfig().getBoolean("physicalSpectators.roulette", true);
        boolean reducedMotion = me.cobbleBet.gui.MenuTheme.reducedMotion(plugin);
        if (!spectators) {
            ball.setVisibleByDefault(false);
            Player owner = Bukkit.getPlayer(player);
            if (owner != null) owner.showEntity(plugin, ball);
        }
        view.dynamic.add(ball);
        view.status.text(Component.text("NO MORE BETS\nTHE WHEEL IS SPINNING", NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        new BukkitRunnable() {
            int step;
            @Override public void run() {
                if (view.animationGeneration != generation || ball.isDead()) { cancel(); return; }
                if (reducedMotion) step = 44;
                double progress = step / 44.0;
                double eased = 1 - Math.pow(1 - Math.min(1, progress), 2.4);
                double finalAngle = (winningPocket(result, color) / (double) POCKETS) * Math.PI * 2;
                double angle = Math.PI * 10 * eased + finalAngle * eased;
                ball.teleport(wheelPoint(view.table, angle, 1.02));
                Player owner = Bukkit.getPlayer(player);
                if (!reducedMotion && owner != null && step % 4 == 0) me.cobbleBet.gui.MenuTheme.sound(plugin, owner, Sound.BLOCK_NOTE_BLOCK_HAT, .3f, 1.3f - (float) progress * .45f);
                if (step++ < 44) return;
                cancel();
                String resultText = result + "  " + color.toUpperCase(Locale.ROOT);
                view.status.text(Component.text(spectators ? "WINNING POCKET\n" + resultText : "Round settled", rouletteColor(color)).decorate(TextDecoration.BOLD));
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (view.animationGeneration != generation) return;
                    String payoutText = won ? "YOU WIN  " + format(payout) : "YOU LOST";
                    if (owner != null) {
                        owner.sendActionBar(Component.text(resultText + " · " + payoutText, won ? NamedTextColor.GREEN : NamedTextColor.RED));
                        me.cobbleBet.gui.MenuTheme.sound(plugin, owner, won ? Sound.BLOCK_AMETHYST_BLOCK_CHIME : Sound.BLOCK_NOTE_BLOCK_BASS, .7f, won ? 1.2f : .72f);
                    }
                }, 10L);
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (view.animationGeneration == generation) { activePlayers.remove(id); reset(view); }
                }, 130L);
            }
        }.runTaskTimer(plugin, 0L, 2L);
    }

    public void cancel(String id, UUID player) { if (player.equals(activePlayers.get(id))) { activePlayers.remove(id); View view = find(id); if (view != null) reset(view); } }

    private void spawn(Table table) {
        if (table.location.getWorld() == null) return;
        View duplicate = tables.remove(table.id); if (duplicate != null) { duplicate.remove(); plugin.getLogger().warning("Removed a duplicate Roulette model with ID " + table.id + "."); }
        float face = table.location.getYaw() + 180;
        List<Entity> structure = new ArrayList<>();
        structure.add(block(table, point(table.location, 0, .68, 0), face, table.style.base, 4.30f, .22f, 3.20f));
        structure.add(block(table, point(table.location, 0, .825, 0), face, table.style.felt, 4.02f, .07f, 2.92f));
        structure.add(block(table, point(table.location, 0, .89, -1.53), face, table.style.rail, 4.34f, .15f, .18f));
        structure.add(block(table, point(table.location, 0, .89, 1.53), face, table.style.rail, 4.34f, .15f, .18f));
        structure.add(block(table, point(table.location, -2.08, .89, 0), face, table.style.rail, .18f, .15f, 2.90f));
        structure.add(block(table, point(table.location, 2.08, .89, 0), face, table.style.rail, .18f, .15f, 2.90f));
        for (double right : new double[]{-1.78, 1.78}) for (double forward : new double[]{-1.22, 1.22})
            structure.add(block(table, point(table.location, right, .31, forward), face, table.style.leg, .24f, .72f, .24f));

        for (int pocket = 0; pocket < POCKETS; pocket++) {
            double angle = pocket * Math.PI * 2 / POCKETS;
            Material material = pocket == 0 ? Material.LIME_CONCRETE
                    : pocket % 2 == 1 ? Material.RED_CONCRETE : Material.BLACK_CONCRETE;
            structure.add(block(table, wheelPoint(table, angle, .925),
                    face + (float) Math.toDegrees(angle), material, .18f, .055f, .18f));
        }
        structure.add(block(table, point(table.location, WHEEL_RIGHT, .95, WHEEL_FORWARD), face,
                Material.POLISHED_BLACKSTONE, .34f, .11f, .34f));

        structure.add(block(table, point(table.location, BET_RIGHT, .89, -.30), face,
                Material.BLACK_CONCRETE, 1.57f, .035f, 1.30f));
        for (BetZone zone : BetZone.values()) {
            structure.add(block(table, point(table.location, BET_RIGHT, .925, zone.forward), face,
                    zone.material, BET_WIDTH, .025f, BET_DEPTH));
            structure.add(flatLabel(table, point(table.location, BET_RIGHT, BET_LABEL_HEIGHT, zone.forward),
                    face, .17f * FOOTPRINT_SCALE, zone.label, zone.textColor));
        }

        if (!table.name.equals("Roulette")) {
            TextDisplay title = text(table, point(table.location, 0, .66, 1.70), face, .45f);
            title.text(Component.text(table.name, table.style.accent).decorate(TextDecoration.BOLD));
            structure.add(title);
        }
        TextDisplay status = text(table, point(table.location, 0, .38, 1.72), face, .34f);
        structure.add(status);
        for (double side : new double[]{-.55, .55}) {
            structure.add(interaction(point(table.location, side, .25, 0), (float) TABLE_DEPTH, 1.35f, "open:" + table.id));
        }
        View view = new View(table, status, structure);
        tables.put(table.id, view);
        reset(view);
    }

    private void reset(View view) {
        clearDynamic(view); view.animationGeneration++;
        view.status.text(Component.text("Right-click to play", NamedTextColor.WHITE));
    }

    public boolean repair(Player player, String id) {
        View view = available(player, id);
        if (view == null) return false;
        PhysicalModelEntityCleaner.removeModel(plugin, view.table.location, "roulette", view.table.id);
        replace(view, view.table);
        return true;
    }

    @EventHandler(ignoreCancelled = true) public void interact(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        String value = event.getRightClicked().getPersistentDataContainer().get(key, PersistentDataType.STRING);
        if (value == null || !value.startsWith("open:")) return;
        event.setCancelled(true);
        String id = value.substring(5); View view = find(id); if (view == null) return;
        Player player = event.getPlayer(); UUID active = activePlayers.get(id);
        if (player.getUniqueId().equals(active)) return;
        if (!plugin.tableAccess.enter(player, "roulette", id, view.table.location, () -> activePlayers.containsKey(id))) return;
        if (active == null) {
            if (activePlayers.containsValue(player.getUniqueId())) { player.sendMessage("§cYou are already using another Roulette table."); return; }
            activePlayers.put(id, player.getUniqueId()); plugin.rouletteController.openPhysical(player, id, aimedChoice(id, player));
        } else if (!active.equals(player.getUniqueId())) {
            boolean watching = plugin.getConfig().getBoolean("physicalSpectators.roulette", true);
            player.sendActionBar(Component.text(watching ? "Watching the Roulette table · No stake" : "This Roulette table is in use.",
                    watching ? NamedTextColor.GOLD : NamedTextColor.GRAY));
        }
    }

    public String aimedChoice(String id, Player player) {
        View view = find(id);
        if (view == null || !view.table.location.getWorld().equals(player.getWorld())) return null;
        Location eye = player.getEyeLocation(), origin = view.table.location;
        var gaze = eye.getDirection();
        if (Math.abs(gaze.getY()) < .01) return null;
        double distance = (origin.getY() + BET_LABEL_HEIGHT - eye.getY()) / gaze.getY();
        if (distance <= 0 || distance > 5) return null;
        var point = eye.toVector().add(gaze.multiply(distance)).subtract(origin.toVector());
        double angle = Math.toRadians(origin.getYaw());
        double right = (-Math.cos(angle) * point.getX() - Math.sin(angle) * point.getZ()) / FOOTPRINT_SCALE;
        double forward = (Math.sin(angle) * point.getX() - Math.cos(angle) * point.getZ()) / FOOTPRINT_SCALE;
        if (Math.abs(right - BET_RIGHT) > BET_WIDTH / 2) return null;
        for (BetZone zone : BetZone.values()) {
            if (Math.abs(forward - zone.forward) <= BET_DEPTH / 2) return zone.choice;
        }
        return null;
    }

    @EventHandler public void quit(PlayerQuitEvent event) { UUID player = event.getPlayer().getUniqueId(); for (String id : new ArrayList<>(activePlayers.keySet())) if (player.equals(activePlayers.get(id))) cancel(id, player); }

    private Location wheelPoint(Table table, double angle, double up) { return point(table.location, WHEEL_RIGHT + Math.sin(angle) * WHEEL_RADIUS, up, WHEEL_FORWARD + Math.cos(angle) * WHEEL_RADIUS); }
    private Interaction interaction(Location at, float width, float height, String value) { return BuilderPreviewEntities.spawn(at, Interaction.class, entity -> { entity.setInteractionWidth(width); entity.setInteractionHeight(height); entity.setResponsive(true); entity.setPersistent(true); entity.getPersistentDataContainer().set(key, PersistentDataType.STRING, value); PhysicalModelEntityCleaner.mark(plugin, entity, "roulette:" + value); }); }
    private BlockDisplay block(Table table, Location at, float yaw, Material material, float width, float height, float depth) { return BuilderPreviewEntities.spawn(at, BlockDisplay.class, entity -> { entity.setBlock(material.createBlockData()); display(entity, table); entity.setRotation(yaw, 0); entity.setTransformation(new Transformation(new Vector3f(-width * FOOTPRINT_SCALE / 2, -height / 2, -depth * FOOTPRINT_SCALE / 2), new Quaternionf(), new Vector3f(width * FOOTPRINT_SCALE, height, depth * FOOTPRINT_SCALE), new Quaternionf())); }); }
    private ItemDisplay item(Table table, Location at, Material material, float scale) { return BuilderPreviewEntities.spawn(at, ItemDisplay.class, entity -> { entity.setItemStack(new ItemStack(material)); display(entity, table); entity.setBillboard(Display.Billboard.FIXED); entity.setRotation(table.location.getYaw() + 180, 0); entity.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.GROUND); entity.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(scale), new Quaternionf())); }); }
    private TextDisplay text(Table table, Location at, float yaw, float scale) { return BuilderPreviewEntities.spawn(at, TextDisplay.class, entity -> { display(entity, table); entity.setBillboard(Display.Billboard.FIXED); entity.setRotation(yaw, 0); entity.setAlignment(TextDisplay.TextAlignment.CENTER); entity.setLineWidth(420); entity.setShadowed(true); entity.setSeeThrough(false); entity.setBackgroundColor(Color.fromARGB(155, 8, 10, 9)); entity.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(scale), new Quaternionf())); }); }
    private TextDisplay flatText(Table table, Location at, float yaw, float scale) { return BuilderPreviewEntities.spawn(at, TextDisplay.class, entity -> { display(entity, table); entity.setBillboard(Display.Billboard.FIXED); entity.setRotation(yaw, -90); entity.setAlignment(TextDisplay.TextAlignment.CENTER); entity.setLineWidth(520); entity.setShadowed(true); entity.setSeeThrough(true); entity.setDefaultBackground(false); entity.setBackgroundColor(Color.fromARGB(0,0,0,0)); entity.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(scale), new Quaternionf())); }); }
    private TextDisplay flatLabel(Table table, Location at, float yaw, float scale, String label, NamedTextColor color) { TextDisplay display = flatText(table, at, yaw, scale); display.text(Component.text(label, color).decorate(TextDecoration.BOLD)); return display; }
    private NamedTextColor rouletteColor(String color) { return "red".equalsIgnoreCase(color) ? NamedTextColor.RED : "green".equalsIgnoreCase(color) ? NamedTextColor.GREEN : NamedTextColor.WHITE; }
    private int winningPocket(int result, String color) { if (result == 0 || "green".equalsIgnoreCase(color)) return 0; int pair = Math.floorMod(result * 5, 9); return "red".equalsIgnoreCase(color) ? 1 + pair * 2 : 2 + pair * 2; }
    private void display(Display display, Table table) { display.setPersistent(true); display.setViewRange(1.5f); display.setGlowing(table.glowing); PhysicalModelEntityCleaner.mark(plugin, display, "roulette:" + table.id); if (table.glowing) display.setGlowColorOverride(table.style.glow); }

    private View available(Player player, String id) { View view = find(id); if (view == null) { player.sendMessage("§cNo Roulette table exists with ID §f" + id + "§c."); return null; } if (activePlayers.containsKey(view.table.id)) { player.sendMessage("§cWait for the active Roulette spin to finish first."); return null; } return view; }
    private void replace(View old, Table table) { plugin.tableAccess.clear("roulette", old.table.id); old.remove(); tables.remove(old.table.id); spawn(table); save(); }
    private View find(String id) { return id == null ? null : tables.get(id.toLowerCase(Locale.ROOT)); }
    private void clearDynamic(View view) { view.animationGeneration++; view.dynamic.forEach(this::removeEntity); view.dynamic.clear(); }
    private void removeEntity(Entity entity) { if (entity != null && !entity.isDead()) entity.remove(); }
    private Location point(Location origin, double right, double up, double forward) { double radians = Math.toRadians(origin.getYaw()); return origin.clone().add((-Math.cos(radians) * right + Math.sin(radians) * forward) * FOOTPRINT_SCALE, up, (-Math.sin(radians) * right - Math.cos(radians) * forward) * FOOTPRINT_SCALE); }
    private org.bukkit.util.Vector direction(float yaw) { double radians = Math.toRadians(yaw); return new org.bukkit.util.Vector(-Math.sin(radians), 0, Math.cos(radians)); }
    private double number(Object value) { return value instanceof Number n ? n.doubleValue() : Double.parseDouble(String.valueOf(value)); }
    private String cleanName(String name) { return name == null || name.isBlank() || name.equals("null") || name.equalsIgnoreCase("Roulette") || name.equals("Obsidian Wheel") ? "Roulette" : name.substring(0, Math.min(28, name.length())); }
    private String nextId() { String id; do { id = UUID.randomUUID().toString().substring(0, 6).toLowerCase(Locale.ROOT); } while (tables.containsKey(id)); return id; }
    private String format(double value) { return new java.text.DecimalFormat("#,##0.##").format(value); }

    private void save() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (View view : tables.values()) { Table table = view.table; Map<String, Object> row = new LinkedHashMap<>(); row.put("id", table.id); row.put("world", table.location.getWorld().getName()); row.put("x", table.location.getX()); row.put("y", table.location.getY()); row.put("z", table.location.getZ()); row.put("yaw", table.location.getYaw()); row.put("style", table.style.id); row.put("name", table.name); row.put("glowing", table.glowing); rows.add(row); }
        plugin.getDataStore().set("physicalGames.roulette.tables", rows);
    }

    private static final class View { final Table table; final TextDisplay status; final List<Entity> structure, dynamic = new ArrayList<>(); int animationGeneration; View(Table table, TextDisplay status, List<Entity> structure) { this.table = table; this.status = status; this.structure = structure; } void remove() { animationGeneration++; structure.forEach(entity -> { if (entity != null && !entity.isDead()) entity.remove(); }); dynamic.forEach(entity -> { if (entity != null && !entity.isDead()) entity.remove(); }); } }
    private record Table(String id, Location location, Style style, String name, boolean glowing) { Table { id = id.toLowerCase(Locale.ROOT); } TableSummary summary() { return new TableSummary(id, name, style.id, glowing, location.getYaw(), location.getWorld().getName(), location.getBlockX(), location.getBlockY(), location.getBlockZ()); } }
    public record TableSummary(String id, String name, String style, boolean glowing, float yaw, String world, int x, int y, int z) { public String locationText() { return world + " · " + x + ", " + y + ", " + z; } }
    private enum BetZone {
        RED("red", "RED", -.72, Material.RED_CONCRETE, NamedTextColor.WHITE),
        BLACK("black", "BLACK", -.30, Material.BLACK_CONCRETE, NamedTextColor.WHITE),
        ZERO("green", "ZERO", .12, Material.LIME_CONCRETE, NamedTextColor.DARK_GREEN);

        final String choice, label;
        final double forward;
        final Material material;
        final NamedTextColor textColor;

        BetZone(String choice, String label, double forward, Material material, NamedTextColor textColor) {
            this.choice = choice;
            this.label = label;
            this.forward = forward;
            this.material = material;
            this.textColor = textColor;
        }
    }

    private enum Style {
        CLASSIC("classic", Material.DARK_OAK_PLANKS, Material.POLISHED_BLACKSTONE, Material.GREEN_CONCRETE, Material.DARK_OAK_LOG, NamedTextColor.WHITE, Color.YELLOW),
        ROYAL("royal", Material.PURPLE_CONCRETE, Material.GILDED_BLACKSTONE, Material.BLUE_CONCRETE, Material.POLISHED_BLACKSTONE, NamedTextColor.LIGHT_PURPLE, Color.PURPLE),
        MODERN("modern", Material.SMOOTH_QUARTZ, Material.IRON_BLOCK, Material.CYAN_CONCRETE, Material.QUARTZ_PILLAR, NamedTextColor.AQUA, Color.AQUA),
        NETHER("nether", Material.CRIMSON_PLANKS, Material.POLISHED_BLACKSTONE_BRICKS, Material.RED_NETHER_BRICKS, Material.CRIMSON_HYPHAE, NamedTextColor.RED, Color.RED);
        final String id; final Material base, rail, felt, leg; final NamedTextColor accent; final Color glow;
        Style(String id, Material base, Material rail, Material felt, Material leg, NamedTextColor accent, Color glow) { this.id = id; this.base = base; this.rail = rail; this.felt = felt; this.leg = leg; this.accent = accent; this.glow = glow; }
        static Style parse(String value) { for (Style style : values()) if (style.id.equalsIgnoreCase(value)) return style; return null; }
    }
}
