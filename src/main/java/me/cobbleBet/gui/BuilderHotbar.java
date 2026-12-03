package me.cobbleBet.gui;

import me.cobbleBet.Main;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import java.util.ArrayList;
import java.util.List;

/** The escrow and replacement items are stored together in the player's save data. */
final class BuilderHotbar {
    private final NamespacedKey escrow, selected, tool;

    BuilderHotbar(Main plugin) {
        escrow = new NamespacedKey(plugin, "builder_hotbar");
        selected = new NamespacedKey(plugin, "builder_selected");
        tool = new NamespacedKey(plugin, "builder_tool");
    }

    void install(Player player) {
        restore(player);
        var data = player.getPersistentDataContainer();
        if (data.has(escrow, PersistentDataType.BYTE_ARRAY)) throw new IllegalStateException("Original hotbar recovery is pending.");
        ItemStack[] original = new ItemStack[9];
        for (int slot = 0; slot < 9; slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            original[slot] = item == null ? new ItemStack(Material.AIR) : item.clone();
        }
        byte[] bytes = ItemStack.serializeItemsAsBytes(original);
        data.set(escrow, PersistentDataType.BYTE_ARRAY, bytes);
        data.set(selected, PersistentDataType.INTEGER, player.getInventory().getHeldItemSlot());
        for (Tool control : Tool.values()) {
            ItemStack item = MenuTheme.item(control.material, control.label, control.color, control.hint, "Right-click or press your Drop key.");
            item.editMeta(meta -> meta.getPersistentDataContainer().set(tool, PersistentDataType.INTEGER, control.ordinal()));
            player.getInventory().setItem(control.ordinal(), item);
        }
        player.getInventory().setHeldItemSlot(0);
        player.saveData();
    }

    Tool control(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        Integer index = item.getItemMeta().getPersistentDataContainer().get(tool, PersistentDataType.INTEGER);
        return index != null && index >= 0 && index < Tool.values().length ? Tool.values()[index] : null;
    }

    enum Tool {
        AIM(Material.COMPASS, "Pick Spot", NamedTextColor.AQUA, "Aim at a surface to lock the preview. Use again to unlock."),
        LEFT(Material.ARROW, "Rotate Left", NamedTextColor.WHITE, "Turn 22.5°. Sneak to turn 90°."),
        RIGHT(Material.SPECTRAL_ARROW, "Rotate Right", NamedTextColor.WHITE, "Turn 22.5°. Sneak to turn 90°."),
        NUDGE(Material.PISTON, "Nudge", NamedTextColor.WHITE, "Look in the direction to move. Sneak to reverse."),
        PRECISION(Material.IRON_NUGGET, "Nudge Size", NamedTextColor.WHITE, "Switch between ½ block and ⅛ block."),
        ALIGN(Material.LODESTONE, "Align", NamedTextColor.WHITE, "Cycle through center, front, and back."),
        REVIEW(Material.SPYGLASS, "Placement Details", NamedTextColor.WHITE, "Show coordinates, rotation, and placement issues."),
        CONFIRM(Material.LIME_DYE, "Save Placement", NamedTextColor.GREEN, "Place the model at the locked spot."),
        CANCEL(Material.BARRIER, "Cancel", NamedTextColor.RED, "Discard the preview and restore your hotbar.");
        final Material material;
        final String label, hint;
        final NamedTextColor color;
        Tool(Material material, String label, NamedTextColor color, String hint) {
            this.material = material; this.label = label; this.color = color; this.hint = hint;
        }
    }

    private ItemStack[] original(Player player) {
        byte[] bytes = player.getPersistentDataContainer().get(escrow, PersistentDataType.BYTE_ARRAY);
        if (bytes == null) return null;
        ItemStack[] items = ItemStack.deserializeItemsFromBytes(bytes);
        if (items.length != 9) throw new IllegalStateException("Invalid builder hotbar backup.");
        return items;
    }

    void restore(Player player) {
        ItemStack[] items = original(player);
        if (items == null) return;
        var inventory = player.getInventory();
        List<ItemStack> displaced = new ArrayList<>();
        for (int slot = 0; slot < items.length; slot++) {
            ItemStack actual = inventory.getItem(slot);
            if (actual != null && !actual.getType().isAir() && control(actual) == null && !actual.equals(items[slot])) displaced.add(actual);
            inventory.setItem(slot, items[slot]);
        }
        finish(player);
        for (ItemStack item : displaced) for (ItemStack extra : inventory.addItem(item).values()) {
            player.getWorld().dropItem(player.getLocation(), extra).setOwner(player.getUniqueId());
        }
        player.saveData();
    }

    void death(PlayerDeathEvent event) {
        Player player = event.getEntity();
        ItemStack[] original = original(player);
        event.getDrops().removeIf(item -> control(item) != null);
        if (original == null) return;
        if (event.getKeepInventory()) {
            restore(player);
            return;
        }
        for (int slot = 0; slot < 9; slot++) {
            if (control(player.getInventory().getItem(slot)) != null) player.getInventory().clear(slot);
            ItemStack item = original[slot];
            if (item != null && !item.getType().isAir()) event.getDrops().add(item.clone());
        }
        finish(player);
    }

    private void finish(Player player) {
        var data = player.getPersistentDataContainer();
        int slot = data.getOrDefault(selected, PersistentDataType.INTEGER, 0);
        player.getInventory().setHeldItemSlot(Math.max(0, Math.min(8, slot)));
        data.remove(escrow);
        data.remove(selected);
    }
}
