package me.cobbleBet.gui;

import me.cobbleBet.Main;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;

import java.util.Arrays;

public final class MenuTheme {
    private MenuTheme() {}

    public static Component title(String name) {
        return Component.text(name, NamedTextColor.DARK_GRAY).decorate(TextDecoration.BOLD);
    }

    public static ItemStack item(Material material, String label, NamedTextColor color, String... detail) {
        ItemStack stack = new ItemStack(material);
        stack.editMeta(meta -> {
            meta.displayName(Component.text(label, color).decoration(TextDecoration.ITALIC, false)
                    .decoration(TextDecoration.BOLD, !label.isBlank()));
            if (detail.length > 0) meta.lore(Arrays.stream(detail)
                    .map(line -> Component.text(line, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)).toList());
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        });
        return stack;
    }

    public static void frame(Inventory inventory, Material accent) {
        ItemStack border = item(Material.BLACK_STAINED_GLASS_PANE, " ", NamedTextColor.GRAY);
        ItemStack trim = item(accent, " ", NamedTextColor.GRAY);
        int size = inventory.getSize();
        for (int slot = 0; slot < size; slot++) {
            if (slot < 9 || slot >= size - 9 || slot % 9 == 0 || slot % 9 == 8) {
                inventory.setItem(slot, slot % 9 == 0 || slot % 9 == 8 ? trim : border);
            }
        }
    }

    public static void gameFrame(Inventory inventory, Material accent) {
        frame(inventory, Material.GRAY_STAINED_GLASS_PANE);
        ItemStack trim = item(accent, " ", NamedTextColor.GRAY);
        inventory.setItem(0, trim);
        inventory.setItem(8, trim);
        inventory.setItem(inventory.getSize() - 9, trim);
        inventory.setItem(inventory.getSize() - 1, trim);
    }

    public static ItemStack choice(Material material, String label, boolean selected, String hint) {
        ItemStack choice = item(material, label, selected ? NamedTextColor.GREEN : NamedTextColor.WHITE,
                selected ? "Selected" : hint);
        if (selected) choice.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
        return choice;
    }

    public static boolean reducedMotion(Main plugin) {
        return plugin.getConfig().getBoolean("gamblingVisuals.reducedMotion", false);
    }

    public static void sound(Main plugin, Player player, Sound sound, float volume, float pitch) {
        if (!plugin.getConfig().getBoolean("gamblingVisuals.sounds", true)) return;
        float level = (float) Math.max(0, Math.min(1, plugin.getConfig().getDouble("gamblingVisuals.volume", 0.8)));
        if (level > 0) player.playSound(player.getLocation(), sound, volume * level, pitch);
    }
}
