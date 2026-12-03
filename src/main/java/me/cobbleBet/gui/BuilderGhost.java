package me.cobbleBet.gui;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.*;

/** Owner-only display geometry. Interaction entities are used as marker locations and removed. */
final class BuilderGhost {
    private final Location origin;
    private final List<Part> displays = new ArrayList<>();
    private final List<Vector> controls = new ArrayList<>();
    private final List<Vector> samples = new ArrayList<>();
    private final Set<UUID> ghostIds = new HashSet<>();

    BuilderGhost(Location origin, List<Entity> entities, Player owner, org.bukkit.plugin.Plugin plugin) {
        this.origin = origin.clone();
        for (Entity entity : entities) {
            Location at = entity.getLocation();
            Vector offset = at.toVector().subtract(origin.toVector());
            if (entity instanceof Interaction) controls.add(offset.clone().add(new Vector(0, .15, 0)));
            if (!(entity instanceof Display display)) { entity.remove(); continue; }
            ghostIds.add(display.getUniqueId());
            if (display instanceof TextDisplay text) {
                text.setTextOpacity((byte) 175);
                text.setSeeThrough(true);
            }
            if (display instanceof BlockDisplay block) sampleBlock(block, at, offset);
            if (display instanceof ItemDisplay) samples.add(offset.clone());
            display.setTeleportDuration(2);
            display.setGlowing(true);
            display.setGlowColorOverride(Color.AQUA);
            owner.showEntity(plugin, display);
            displays.add(new Part(display, offset, at.getYaw(), at.getPitch()));
        }
    }

    private void sampleBlock(BlockDisplay block, Location at, Vector offset) {
        var transform = block.getTransformation();
        Vector3f scale = transform.getScale();
        int xSteps = steps(scale.x), ySteps = steps(scale.y), zSteps = steps(scale.z);
        Quaternionf yaw = new Quaternionf().rotateY((float) Math.toRadians(-at.getYaw()));
        for (int x = 0; x < xSteps; x++) for (int y = 0; y < ySteps; y++) for (int z = 0; z < zSteps; z++) {
            Vector3f point = new Vector3f((x + .5f) / xSteps, (y + .5f) / ySteps, (z + .5f) / zSteps);
            point.rotate(transform.getRightRotation()).mul(scale).rotate(transform.getLeftRotation()).add(transform.getTranslation()).rotate(yaw);
            samples.add(offset.clone().add(new Vector(point.x, point.y, point.z)));
        }
    }

    private static int steps(float length) { return Math.max(1, Math.min(16, (int) Math.ceil(Math.abs(length) * 4))); }

    boolean usable() { return !displays.isEmpty() && displays.stream().allMatch(part -> part.display.isValid()); }

    void move(Location destination, boolean blocked) {
        double angle = angle(destination);
        float yaw = destination.getYaw() - origin.getYaw();
        for (Part part : displays) {
            Location at = point(destination, part.offset, angle);
            at.setYaw(part.yaw + yaw);
            at.setPitch(part.pitch);
            if (!at.equals(part.display.getLocation())) part.display.teleport(at);
            part.display.setGlowColorOverride(blocked ? Color.RED : Color.AQUA);
        }
    }

    String blocking(Location destination, String game, String id, NamespacedKey marker) {
        World world = destination.getWorld();
        if (world == null) return "Choose a world location.";
        double angle = angle(destination);
        Map<BlockKey, Boolean> tested = new HashMap<>();
        double radius = 0;
        for (Vector sample : samples) {
            Location point = point(destination, sample, angle);
            radius = Math.max(radius, Math.hypot(sample.getX(), sample.getZ()));
            if (point.getY() < world.getMinHeight() || point.getY() >= world.getMaxHeight()
                    || !world.getWorldBorder().isInside(point)) return "The model extends outside the world.";
            BlockKey key = new BlockKey(point.getBlockX(), point.getBlockY(), point.getBlockZ());
            if (!world.isChunkLoaded(key.x >> 4, key.z >> 4)) return "Part of the model is in an unloaded chunk.";
            if (tested.computeIfAbsent(key, pos -> !world.getBlockAt(pos.x, pos.y, pos.z).isPassable())) {
                return "Model intersects a block at " + key.x + ", " + key.y + ", " + key.z + ".";
            }
        }
        for (Entity nearby : world.getNearbyEntities(destination, radius + 1, 7, radius + 1)) {
            if (ghostIds.contains(nearby.getUniqueId())) continue;
            String model = nearby.getPersistentDataContainer().get(marker, org.bukkit.persistence.PersistentDataType.STRING);
            if (model == null || belongs(model, game, id)) continue;
            Location at = nearby.getLocation();
            if (tested.containsKey(new BlockKey(at.getBlockX(), at.getBlockY(), at.getBlockZ()))) return "Another physical game overlaps this model.";
        }
        return null;
    }

    private static boolean belongs(String marker, String game, String id) {
        if (id == null) return false;
        String[] parts = marker.split(":");
        return parts.length >= 2 && parts[0].equals(game)
                && (parts[1].equals(id) || parts.length >= 3 && parts[2].equals(id));
    }

    boolean showControls(Player owner, Location destination, double depth, double heightOffset) {
        double angle = angle(destination);
        var dust = new Particle.DustOptions(Color.YELLOW, 1f);
        for (Vector control : controls) owner.spawnParticle(Particle.DUST, point(destination, control, angle), 1, dust);
        // The build anchor can sit above the floor on models such as Plinko.
        Location standing = point(destination, new Vector(0, .12 - heightOffset, -depth / 2 - .65), Math.toRadians(-destination.getYaw()));
        for (double offset : new double[]{-.25, 0, .25}) owner.spawnParticle(Particle.DUST,
                standing.clone().add(Math.cos(angle) * offset, 0, Math.sin(angle) * offset), 1, dust);
        return standing.getBlock().isPassable() && standing.clone().add(0, 1, 0).getBlock().isPassable();
    }

    private double angle(Location target) { return Math.toRadians(origin.getYaw() - target.getYaw()); }
    private static Location point(Location destination, Vector offset, double angle) {
        return destination.clone().add(offset.clone().rotateAroundY(angle));
    }
    void remove() { displays.forEach(part -> part.display.remove()); }

    private record Part(Display display, Vector offset, float yaw, float pitch) {}
    private record BlockKey(int x, int y, int z) {}
}
