package me.cobbleBet.gui;

import org.bukkit.Location;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** A placement recipe from the same manager that owns the saved physical game. */
public record BuilderDraft(
        String game, String id, String name, double heightOffset, double depth,
        Consumer<Location> render, Predicate<Location> place, Supplier<Location> current
) {
    public boolean moving() { return current != null; }
}
