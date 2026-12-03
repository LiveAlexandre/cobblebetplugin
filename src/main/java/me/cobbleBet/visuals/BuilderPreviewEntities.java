package me.cobbleBet.visuals;

import org.bukkit.Location;
import org.bukkit.entity.Entity;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Limits preview capture to the physical model factories. */
public final class BuilderPreviewEntities {
    private static final ThreadLocal<List<Entity>> CAPTURE = new ThreadLocal<>();
    private BuilderPreviewEntities() {}

    public static List<Entity> capture(Runnable renderer) {
        if (CAPTURE.get() != null) throw new IllegalStateException("Nested builder preview");
        List<Entity> entities = new ArrayList<>();
        CAPTURE.set(entities);
        try {
            renderer.run();
            return entities;
        } catch (RuntimeException error) {
            entities.forEach(Entity::remove);
            throw error;
        } finally { CAPTURE.remove(); }
    }

    static <T extends Entity> T spawn(Location location, Class<T> type, Consumer<T> setup) {
        List<Entity> preview = CAPTURE.get();
        if (preview == null) return location.getWorld().spawn(location, type, setup);
        return location.getWorld().spawn(location, type, entity -> {
            preview.add(entity);
            setup.accept(entity);
            entity.setVisibleByDefault(false);
            entity.setPersistent(false);
        });
    }
}
