package me.cobbleBet.gui;

import me.cobbleBet.Main;
import me.cobbleBet.api.BuilderPlacementEvent;
import me.cobbleBet.visuals.BuilderPreviewEntities;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.*;

final class WorldBuilder implements Listener {
    private static final long SESSION_MS = 180_000, UNDO_MS = 30_000;
    private static final double REACH = 16;
    private static final int MAX_SESSIONS = 8;
    private final Main plugin;
    private final BuilderHotbar hotbar;
    private final NamespacedKey marker;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Map<UUID, Undo> undos = new HashMap<>();

    WorldBuilder(Main plugin) {
        this.plugin = plugin;
        hotbar = new BuilderHotbar(plugin);
        marker = new NamespacedKey(plugin, "physical_model");
        Bukkit.getPluginManager().registerEvents(this, plugin);
        for (Player player : Bukkit.getOnlinePlayers()) restore(player);
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 3L, 4L);
    }

    boolean active(Player player) { return sessions.containsKey(player.getUniqueId()); }

    boolean begin(Player player, BuilderDraft draft, Location initial) {
        if (!player.hasPermission("cobblebet.admin")) {
            player.sendMessage("§cThe builder requires CobbleBet admin permission.");
            return false;
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || !player.hasPermission("cobblebet.admin")) return;
            if (!active(player) && sessions.size() >= MAX_SESSIONS) { player.sendMessage("§cThe builder is full. Try again shortly."); return; }
            finish(player);
            Location original = draft.moving() ? draft.current().get() : null;
            if (draft.moving() && original == null) { player.sendMessage("§cThe model was removed."); return; }
            if (initial != null && !initial.getWorld().equals(player.getWorld())) {
                player.sendMessage("§cStand in the model’s world to edit it here.");
                return;
            }
            try {
                player.closeInventory();
                hotbar.install(player);
                sessions.put(player.getUniqueId(), new Session(draft, original, initial, player.getLocation().getYaw(), player.getWorld().getUID()));
                player.sendMessage(Component.text("Builder · " + draft.name(), NamedTextColor.GOLD)
                        .append(Component.text("  Right-click to lock your anchor. Select a tool and press Q to use it.", NamedTextColor.WHITE)));
            } catch (RuntimeException error) {
                restore(player);
                player.sendMessage("§cCould not start the builder.");
                plugin.getLogger().warning("Builder start failed: " + error.getMessage());
            }
        });
        return true;
    }

    private BuilderGhost render(Player player, BuilderDraft draft, Location location) {
        List<Entity> entities = BuilderPreviewEntities.capture(() -> draft.render().accept(location.clone()));
        for (Entity entity : entities) {
            entity.getPersistentDataContainer().remove(marker);
            entity.setPersistent(false);
            entity.setVisibleByDefault(false);
        }
        try { return new BuilderGhost(location, entities, player, plugin); }
        catch (RuntimeException error) {
            entities.forEach(Entity::remove);
            throw error;
        }
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (UUID uuid : List.copyOf(sessions.keySet())) {
            Player player = Bukkit.getPlayer(uuid);
            Session session = sessions.get(uuid);
            if (session == null) continue;
            if (player == null) {
                if (session.ghost != null) session.ghost.remove();
                sessions.remove(uuid);
                continue;
            }
            if (now > session.until || !player.hasPermission("cobblebet.admin") || !player.getWorld().getUID().equals(session.world)) {
                finish(player);
                player.sendActionBar(Component.text("Builder closed · Hotbar restored", NamedTextColor.GRAY));
                continue;
            }
            try { updatePreview(player, session); }
            catch (RuntimeException error) {
                finish(player);
                player.sendMessage("§cThe preview closed because the model could not be rendered.");
                plugin.getLogger().warning("Builder preview failed: " + error.getMessage());
            }
        }
        undos.values().removeIf(undo -> now > undo.until);
    }

    private void updatePreview(Player player, Session session) {
        Location destination = destination(player, session);
        if (destination == null || !usableLocation(player, destination)) {
            if (session.ghost != null) { session.ghost.remove(); session.ghost = null; }
            player.sendActionBar(Component.text("Aim at a nearby surface · Q on Cancel to exit", NamedTextColor.GRAY));
            return;
        }
        if (session.ghost == null || !session.ghost.usable()) {
            if (session.ghost != null) session.ghost.remove();
            session.ghost = render(player, session.draft, destination);
            if (!session.ghost.usable()) throw new IllegalStateException("No builder display entities were created.");
        }
        if (!destination.equals(session.lastPose) || System.currentTimeMillis() >= session.checkAgain) {
            session.blocker = session.ghost.blocking(destination, session.draft.game(), session.draft.id(), marker);
            session.ghost.move(destination, session.blocker != null);
            session.lastPose = destination;
            session.checkAgain = System.currentTimeMillis() + 800;
        }
        boolean access = session.ghost.showControls(player, destination, session.draft.depth(), session.draft.heightOffset());
        if (session.blocker != null) player.sendActionBar(Component.text(session.blocker, NamedTextColor.RED));
        else if (!access) player.sendActionBar(Component.text("Check player clearance by the yellow marker", NamedTextColor.YELLOW));
        else player.sendActionBar(Component.text(session.locked == null ? "Aim · Right-click to lock" : "Anchor locked · Select a tool and press Q", NamedTextColor.AQUA));
    }

    private static boolean usableLocation(Player player, Location destination) {
        World world = player.getWorld();
        if (!world.equals(destination.getWorld()) || player.getLocation().distanceSquared(destination) > (REACH + 2) * (REACH + 2)
                || destination.getY() < world.getMinHeight() || destination.getY() >= world.getMaxHeight()) return false;
        int x = destination.getBlockX(), z = destination.getBlockZ();
        for (int chunkX = (x - 4) >> 4; chunkX <= (x + 4) >> 4; chunkX++) {
            for (int chunkZ = (z - 4) >> 4; chunkZ <= (z + 4) >> 4; chunkZ++) {
                if (!world.isChunkLoaded(chunkX, chunkZ)) return false;
            }
        }
        return true;
    }

    private static Location center(Block block, double offset) {
        double surface = block.getBoundingBox().getMaxY();
        if (surface <= block.getY()) surface = block.getY() + 1;
        return new Location(block.getWorld(), block.getX() + .5, surface + offset, block.getZ() + .5);
    }

    private Location destination(Player player, Session session) {
        Location base = session.locked;
        if (base == null) {
            Block block = player.getTargetBlockExact((int) REACH, FluidCollisionMode.NEVER);
            if (block == null) return null;
            base = center(block, session.draft.heightOffset());
        }
        double angle = Math.toRadians(session.yaw);
        double axis = session.alignment == 0 ? 0 : (session.alignment == 1 ? -1 : 1) * session.draft.depth() / 2;
        Location placement = base.clone().add(Math.sin(angle) * axis, 0, -Math.cos(angle) * axis).add(session.offset);
        placement.setYaw(session.yaw);
        placement.setPitch(0);
        return placement;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void interact(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        Session session = sessions.get(player.getUniqueId());
        if (session == null) return;
        boolean permitted = event.useInteractedBlock() != org.bukkit.event.Event.Result.DENY;
        event.setCancelled(true);
        if (event.getHand() == EquipmentSlot.HAND && event.getAction() == Action.RIGHT_CLICK_BLOCK && permitted
                && event.getClickedBlock() != null && player.hasPermission("cobblebet.admin")) {
            session.locked = center(event.getClickedBlock(), session.draft.heightOffset());
            session.offset.zero();
            session.until = System.currentTimeMillis() + SESSION_MS;
            MenuTheme.sound(plugin, player, Sound.BLOCK_NOTE_BLOCK_HAT, .35f, 1.3f);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void targetEntity(PlayerInteractEntityEvent event) {
        if (active(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void drop(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        Session session = sessions.get(player.getUniqueId());
        BuilderHotbar.Tool tool = hotbar.control(event.getItemDrop().getItemStack());
        if (session == null && tool == null) return;
        event.setCancelled(true);
        if (session == null || tool == null || !player.hasPermission("cobblebet.admin") || session.queued) return;
        session.queued = true;
        // Bukkit first needs to return the cancelled drop to its original slot.
        Bukkit.getScheduler().runTask(plugin, () -> {
            session.queued = false;
            if (sessions.get(player.getUniqueId()) != session || !player.isOnline() || !player.hasPermission("cobblebet.admin")) return;
            execute(player, session, tool);
        });
    }

    private void execute(Player player, Session session, BuilderHotbar.Tool tool) {
        session.until = System.currentTimeMillis() + SESSION_MS;
        switch (tool) {
            case AIM -> { session.locked = null; session.offset.zero(); }
            case LEFT, RIGHT -> session.yaw += (tool == BuilderHotbar.Tool.LEFT ? -1 : 1) * (player.isSneaking() ? 90 : 22.5f);
            case NUDGE -> {
                if (session.locked == null) { message(player, "Right-click a surface before nudging."); return; }
                Vector gaze = player.getEyeLocation().getDirection();
                double delta = session.step * (player.isSneaking() ? -1 : 1);
                if (Math.abs(gaze.getY()) >= .55) session.offset.setY(session.offset.getY() + Math.signum(gaze.getY()) * delta);
                else if (Math.abs(gaze.getX()) > Math.abs(gaze.getZ())) session.offset.setX(session.offset.getX() + Math.signum(gaze.getX()) * delta);
                else session.offset.setZ(session.offset.getZ() + Math.signum(gaze.getZ()) * delta);
            }
            case PRECISION -> {
                session.step = session.step == .5 ? .125 : .5;
                message(player, "Nudge precision: " + (session.step == .5 ? "½ block" : "⅛ block"));
            }
            case ALIGN -> {
                session.alignment = (session.alignment + 1) % 3;
                message(player, "Anchor alignment: " + switch (session.alignment) { case 1 -> "front"; case 2 -> "back"; default -> "center"; });
            }
            case REVIEW -> review(player, session);
            case CONFIRM -> confirm(player, session);
            case CANCEL -> { finish(player); message(player, "Placement cancelled. Your hotbar was restored."); }
        }
    }

    private void review(Player player, Session session) {
        Location at = destination(player, session);
        if (at == null) { message(player, "Aim at a nearby surface."); return; }
        message(player, String.format(Locale.ROOT, "%s · %.3f, %.3f, %.3f · Facing %.1f°",
                session.draft.name(), at.getX(), at.getY(), at.getZ(), Location.normalizeYaw(at.getYaw())));
        if (session.blocker != null) player.sendMessage("§c" + session.blocker);
        if (session.locked == null) message(player, "Right-click to lock the anchor, then use Confirm.");
    }

    private void confirm(Player player, Session session) {
        if (session.locked == null) { message(player, "Right-click a surface to lock the anchor first."); return; }
        Location location = destination(player, session);
        if (location == null || !usableLocation(player, location)) { message(player, "Move within range of your anchor."); return; }
        if (session.draft.moving() && !Objects.equals(session.original, session.draft.current().get())) {
            finish(player);
            message(player, "This model changed while you were editing it. Open a new preview.");
            return;
        }
        if (session.ghost == null || !session.ghost.usable()) { message(player, "Wait for the model preview to load."); return; }
        String blocked = session.ghost.blocking(location, session.draft.game(), session.draft.id(), marker);
        if (blocked != null) { player.sendMessage("§c" + blocked); return; }
        if (!anchorStillInReach(session, player)) return;
        if (!allowed(player, session.draft, location)) return;
        if (!session.draft.place().test(location.clone())) { message(player, "Placement wasn’t saved. Your preview is still open."); return; }
        finish(player);
        MenuTheme.sound(plugin, player, Sound.BLOCK_NOTE_BLOCK_CHIME, .55f, 1.25f);
        if (session.original == null) {
            message(player, session.draft.name() + " placed.");
        } else {
            String token = UUID.randomUUID().toString();
            undos.put(player.getUniqueId(), new Undo(token, session.draft, session.original, location, System.currentTimeMillis() + UNDO_MS));
            player.sendMessage(Component.text("Model moved. ", NamedTextColor.GREEN).append(Component.text("[Undo]", NamedTextColor.GOLD)
                    .clickEvent(ClickEvent.runCommand("/cobble builder undo " + token))));
        }
    }

    private static boolean anchorStillInReach(Session session, Player player) {
        Location anchor = session.locked;
        if (!usableLocation(player, anchor)) {
            message(player, "Move closer to the locked anchor.");
            return false;
        }
        return true;
    }

    private static boolean allowed(Player player, BuilderDraft draft, Location location) {
        BuilderPlacementEvent event = new BuilderPlacementEvent(player, draft.game(), draft.id(), location);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) message(player, "A server protection rule denied this placement.");
        return !event.isCancelled();
    }

    void undo(Player player, String token) {
        Undo undo = undos.get(player.getUniqueId());
        if (!player.hasPermission("cobblebet.admin") || undo == null || !undo.token.equals(token) || undo.until < System.currentTimeMillis()
                || !Objects.equals(undo.destination, undo.draft.current().get()) || !usableLocation(player, undo.original)) {
            message(player, "Undo expired, the model changed, or the original location is out of reach.");
            return;
        }
        BuilderGhost ghost = render(player, undo.draft, undo.original);
        try {
            if (!ghost.usable()) { message(player, "Could not validate the original placement."); return; }
            String blocked = ghost.blocking(undo.original, undo.draft.game(), undo.draft.id(), marker);
            if (blocked != null) { player.sendMessage("§c" + blocked); return; }
            if (allowed(player, undo.draft, undo.original) && undo.draft.place().test(undo.original.clone())) {
                undos.remove(player.getUniqueId());
                message(player, "Original placement restored.");
            }
        } finally { ghost.remove(); }
    }

    private static void message(Player player, String text) { player.sendMessage(Component.text(text, NamedTextColor.AQUA)); }

    private void finish(Player player) {
        Session session = sessions.remove(player.getUniqueId());
        if (session != null && session.ghost != null) session.ghost.remove();
        restore(player);
    }
    private void restore(Player player) {
        try { hotbar.restore(player); }
        catch (RuntimeException error) {
            plugin.getLogger().severe("Could not restore builder hotbar for " + player.getUniqueId() + ": " + error.getMessage());
            player.sendMessage("§cYour builder hotbar backup is still saved. Contact a server admin before moving items.");
        }
    }
    void close() {
        for (Player player : Bukkit.getOnlinePlayers()) finish(player);
        sessions.clear();
        undos.clear();
    }

    @EventHandler public void join(PlayerJoinEvent event) { restore(event.getPlayer()); }
    @EventHandler public void quit(PlayerQuitEvent event) { finish(event.getPlayer()); undos.remove(event.getPlayer().getUniqueId()); }
    @EventHandler public void world(PlayerChangedWorldEvent event) { if (active(event.getPlayer())) finish(event.getPlayer()); }
    @EventHandler(priority = EventPriority.HIGHEST) public void death(PlayerDeathEvent event) {
        Session session = sessions.remove(event.getEntity().getUniqueId());
        if (session != null && session.ghost != null) session.ghost.remove();
        hotbar.death(event);
    }
    @EventHandler public void inventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player && active(player)) event.setCancelled(true);
    }
    @EventHandler public void inventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && active(player)) event.setCancelled(true);
    }
    @EventHandler public void inventoryOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player && active(player)) event.setCancelled(true);
    }
    @EventHandler public void pickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && active(player)) event.setCancelled(true);
    }
    @EventHandler public void swap(PlayerSwapHandItemsEvent event) { if (active(event.getPlayer())) event.setCancelled(true); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void command(PlayerCommandPreprocessEvent event) {
        if (!active(event.getPlayer())) return;
        event.setCancelled(true);
        if (event.getMessage().trim().matches("(?i)/(?:cobble|cobblebet) builder cancel")) {
            finish(event.getPlayer());
            message(event.getPlayer(), "Placement cancelled. Your hotbar was restored.");
        } else message(event.getPlayer(), "Finish or cancel the builder before running commands.");
    }
    @EventHandler public void breakBlock(BlockBreakEvent event) { if (active(event.getPlayer())) event.setCancelled(true); }
    @EventHandler public void damage(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player player && active(player)) event.setCancelled(true);
    }

    private static final class Session {
        final BuilderDraft draft;
        final Location original;
        final UUID world;
        final Vector offset = new Vector();
        Location locked, lastPose;
        BuilderGhost ghost;
        String blocker;
        long until = System.currentTimeMillis() + SESSION_MS, checkAgain;
        double step = .5;
        float yaw;
        int alignment;
        boolean queued;
        Session(BuilderDraft draft, Location original, Location initial, float yaw, UUID world) {
            this.draft = draft; this.original = original; this.locked = initial; this.world = world;
            this.yaw = initial != null ? initial.getYaw() : original != null ? original.getYaw() : Math.round(yaw / 22.5f) * 22.5f;
        }
    }
    private record Undo(String token, BuilderDraft draft, Location original, Location destination, long until) {}
}
