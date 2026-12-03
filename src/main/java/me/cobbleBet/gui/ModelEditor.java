package me.cobbleBet.gui;

import me.cobbleBet.Main;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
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

import java.util.function.BooleanSupplier;
import java.util.function.Function;

public final class ModelEditor implements Listener {
    private final Main plugin;
    private final NamespacedKey marker;

    public ModelEditor(Main plugin) {
        this.plugin = plugin;
        marker = new NamespacedKey(plugin, "physical_model");
        Bukkit.getScheduler().runTaskTimer(plugin, this::drawPreviews, 5L, 5L);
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
        if (operations(plugin, player, game, id) == null) {
            player.sendMessage(Component.text("No saved model matches that game and ID.", NamedTextColor.RED));
            return;
        }
        View view = new View(game, id);
        view.inventory = Bukkit.createInventory(view, 27, MenuTheme.title("Physical game · Edit model"));
        MenuTheme.frame(view.inventory, Material.GRAY_STAINED_GLASS_PANE);
        view.inventory.setItem(4, MenuTheme.item(Material.ARMOR_STAND, game + " · " + id, NamedTextColor.GOLD));
        view.inventory.setItem(10, MenuTheme.item(Material.COMPASS, "Move to your feet", NamedTextColor.WHITE, "Stand where you want the model first."));
        view.inventory.setItem(11, MenuTheme.item(Material.SPYGLASS, "Place where you look", NamedTextColor.AQUA, "Close the menu and right-click the destination block.", "Sneak and left-click to cancel."));
        view.inventory.setItem(13, MenuTheme.item(Material.IRON_NUGGET, "Rotate left", NamedTextColor.WHITE, "22.5 degrees"));
        view.inventory.setItem(14, MenuTheme.item(Material.GOLD_NUGGET, "Rotate right", NamedTextColor.WHITE, "22.5 degrees"));
        view.inventory.setItem(16, MenuTheme.item(Material.ANVIL, "Repair this model", NamedTextColor.GREEN, "Rebuild this model in place, keeping its settings."));
        view.inventory.setItem(22, MenuTheme.item(Material.WRITABLE_BOOK, "Table rules" + (Main.premiumEnabled ? "" : " · Plus"), NamedTextColor.GOLD,
                "Set public, VIP, or practice access", "Set a minimum and maximum stake"));
        player.openInventory(view.inventory);
    }

    private final java.util.Map<java.util.UUID, Placement> placements = new java.util.HashMap<>();

    public static boolean isPreviewing(Player player) {
        ModelEditor editor = Main.getInstance().modelEditor;
        return editor != null && editor.placements.containsKey(player.getUniqueId()) && Main.premiumEnabled;
    }

    public void previewNew(Player player, String game) {
        game = game.toLowerCase(java.util.Locale.ROOT);
        if (!java.util.Set.of("coinflip", "blackjack", "roulette", "mines", "plinko").contains(game)) {
            player.sendMessage("§eChoose coinflip, blackjack, roulette, mines, or plinko.");
            return;
        }
        if (!Main.premiumEnabled) { player.sendMessage("§eBuild previews require CobbleBet Plus."); return; }
        startPlacement(player, game, null, true);
    }

    private void startPlacement(Player player, String game, String id, boolean ghost) {
        placements.put(player.getUniqueId(), new Placement(game, id, System.currentTimeMillis() + 30_000, ghost));
        player.closeInventory();
        player.sendActionBar(Component.text("Right-click to place · Sneak + left-click to cancel", NamedTextColor.GOLD));
    }

    private void drawPreviews() {
        placements.entrySet().removeIf(entry -> {
            Player player = Bukkit.getPlayer(entry.getKey());
            Placement request = entry.getValue();
            if (player == null || request.until < System.currentTimeMillis() || !canEdit(player)) return true;
            if (!request.ghost || !Main.premiumEnabled) return false;
            var block = player.getTargetBlockExact(30, org.bukkit.FluidCollisionMode.NEVER);
            if (block == null) return false;
            var origin = block.getLocation().add(.5, 1.04, .5);
            float yaw = Math.round((float) Math.toDegrees(Math.atan2(-(player.getX() - origin.getX()), player.getZ() - origin.getZ())) / 22.5f) * 22.5f;
            double angle = Math.toRadians(yaw);
            double width = switch (request.game) { case "mines", "plinko" -> 4.8; default -> 4.3; };
            double depth = switch (request.game) { case "coinflip", "plinko" -> 1.2; default -> 3.3; };
            double height = switch (request.game) { case "coinflip" -> 4; case "plinko" -> 5.9; default -> 1.1; };
            var dust = new org.bukkit.Particle.DustOptions(org.bukkit.Color.AQUA, .8f);
            for (double y : new double[]{0, height}) {
                for (int i = 0; i <= 8; i++) {
                    double t = i / 8.0 - .5;
                    for (int side : new int[]{-1, 1}) {
                        dot(player, origin, angle, width * t, y, side * depth / 2, dust);
                        dot(player, origin, angle, side * width / 2, y, depth * t, dust);
                    }
                }
            }
            for (int i = 1; i < 5; i++) {
                for (int x : new int[]{-1, 1}) for (int z : new int[]{-1, 1}) dot(player, origin, angle, x * width / 2, height * i / 5, z * depth / 2, dust);
            }
            dot(player, origin, angle, 0, .06, depth / 2 + .8, new org.bukkit.Particle.DustOptions(org.bukkit.Color.YELLOW, 1.4f));
            return false;
        });
    }

    private void dot(Player player, org.bukkit.Location origin, double angle, double right, double up, double forward, org.bukkit.Particle.DustOptions dust) {
        player.spawnParticle(org.bukkit.Particle.DUST, origin.getX() - Math.cos(angle) * right + Math.sin(angle) * forward,
                origin.getY() + up, origin.getZ() - Math.sin(angle) * right - Math.cos(angle) * forward, 1, 0, 0, 0, 0, dust);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void place(org.bukkit.event.player.PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Player player = event.getPlayer();
        Placement placement = placements.get(player.getUniqueId());
        if (placement == null) return;
        if (!canEdit(player) || System.currentTimeMillis() > placement.until) {
            placements.remove(player.getUniqueId());
            return;
        }
        if (event.getAction().isLeftClick() && player.isSneaking()) {
            placements.remove(player.getUniqueId());
            event.setCancelled(true);
            player.sendActionBar(Component.text("Placement cancelled.", NamedTextColor.GRAY));
        } else if (event.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) {
            event.setCancelled(true);
            if (placement.id == null) {
                if (!Main.premiumEnabled) { placements.remove(player.getUniqueId()); player.sendMessage("§eBuild previews require CobbleBet Plus."); return; }
                if (createAtTarget(player, placement.game)) {
                    placements.remove(player.getUniqueId());
                    success(player, "Model placed.");
                }
                return;
            }
            Operations model = operations(plugin, player, placement.game, placement.id);
            if (model != null && model.target.getAsBoolean()) {
                placements.remove(player.getUniqueId());
                success(player, "Model placed.");
            }
        }
    }

    @EventHandler public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof View view) || !(event.getWhoClicked() instanceof Player player)) return;
        event.setCancelled(true);
        if (event.getClickedInventory() != view.inventory || !canEdit(player)) return;
        int slot = event.getRawSlot();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!canEdit(player) || player.getOpenInventory().getTopInventory() != view.inventory) return;
            Operations model = operations(plugin, player, view.game, view.id);
            if (model == null) return;
            if (slot == 22) {
                if (!Main.premiumEnabled) { player.sendMessage("§eCustom table rules require CobbleBet Plus."); return; }
                player.closeInventory();
                String command = "/cobble table " + view.game + " " + view.id + " ";
                player.sendMessage(Component.text("Choose a table mode: ", NamedTextColor.GOLD)
                        .append(ruleButton(command, "public")).append(Component.space())
                        .append(ruleButton(command, "vip")).append(Component.space())
                        .append(ruleButton(command, "practice")));
                return;
            }
            if (slot == 11) {
                startPlacement(player, view.game, view.id, Main.premiumEnabled);
                return;
            }
            boolean done = switch (slot) {
                case 10 -> model.move.getAsBoolean();
                case 13 -> model.rotate.apply(-22.5f);
                case 14 -> model.rotate.apply(22.5f);
                case 16 -> model.repair.getAsBoolean();
                default -> false;
            };
            if (done) success(player, slot == 16 ? "Model repaired." : "Model updated.");
        });
    }

    private static Component ruleButton(String command, String mode) {
        return Component.text("[" + mode + "]", NamedTextColor.AQUA)
                .clickEvent(net.kyori.adventure.text.event.ClickEvent.suggestCommand(command + mode + " "));
    }

    private boolean createAtTarget(Player player, String game) {
        return switch (game) {
            case "coinflip" -> plugin.coinflipBoardManager.createPreviewed(player);
            case "blackjack" -> plugin.blackjackTableManager.createPreviewed(player);
            case "mines" -> plugin.minesFieldManager.createPreviewed(player);
            case "plinko" -> plugin.plinkoBoardManager.createPreviewed(player);
            case "roulette" -> plugin.rouletteTableManager.createPreviewed(player);
            default -> false;
        };
    }

    @EventHandler public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof View) event.setCancelled(true);
    }

    private void success(Player player, String message) {
        player.sendActionBar(Component.text(message, NamedTextColor.GREEN));
        MenuTheme.sound(plugin, player, Sound.BLOCK_NOTE_BLOCK_CHIME, .55f, 1.25f);
    }

    private static boolean canEdit(Player player) {
        return player.hasPermission("cobblebet.admin");
    }

    private static Operations operations(Main plugin, Player player, String game, String id) {
        return switch (game) {
            case "coinflip" -> plugin.coinflipBoardManager.summary(id) == null ? null : new Operations(
                    () -> plugin.coinflipBoardManager.moveHere(player, id), () -> plugin.coinflipBoardManager.moveThere(player, id),
                    angle -> plugin.coinflipBoardManager.rotateByDegrees(player, id, angle), () -> plugin.coinflipBoardManager.repair(player, id));
            case "blackjack" -> plugin.blackjackTableManager.summary(id) == null ? null : new Operations(
                    () -> plugin.blackjackTableManager.moveHere(player, id), () -> plugin.blackjackTableManager.moveThere(player, id),
                    angle -> plugin.blackjackTableManager.rotateByDegrees(player, id, angle), () -> plugin.blackjackTableManager.repair(player, id));
            case "mines" -> plugin.minesFieldManager.summary(id) == null ? null : new Operations(
                    () -> plugin.minesFieldManager.editable(player, id) && plugin.minesFieldManager.moveHere(player, id),
                    () -> plugin.minesFieldManager.editable(player, id) && plugin.minesFieldManager.moveThere(player, id),
                    angle -> plugin.minesFieldManager.editable(player, id) && plugin.minesFieldManager.rotateByDegrees(player, id, angle),
                    () -> plugin.minesFieldManager.repair(player, id));
            case "plinko" -> plugin.plinkoBoardManager.summary(id) == null ? null : new Operations(
                    () -> plugin.plinkoBoardManager.moveHere(player, id), () -> plugin.plinkoBoardManager.moveThere(player, id),
                    angle -> plugin.plinkoBoardManager.rotateByDegrees(player, id, angle), () -> plugin.plinkoBoardManager.repair(player, id));
            case "roulette" -> plugin.rouletteTableManager.summary(id) == null ? null : new Operations(
                    () -> plugin.rouletteTableManager.moveHere(player, id), () -> plugin.rouletteTableManager.moveThere(player, id),
                    angle -> plugin.rouletteTableManager.rotateByDegrees(player, id, angle), () -> plugin.rouletteTableManager.repair(player, id));
            default -> null;
        };
    }

    private record Operations(BooleanSupplier move, BooleanSupplier target, Function<Float, Boolean> rotate, BooleanSupplier repair) {}
    private record Placement(String game, String id, long until, boolean ghost) {}
    private static final class View implements InventoryHolder {
        final String game, id;
        Inventory inventory;
        View(String game, String id) { this.game = game; this.id = id; }
        @Override public Inventory getInventory() { return inventory; }
    }
}
