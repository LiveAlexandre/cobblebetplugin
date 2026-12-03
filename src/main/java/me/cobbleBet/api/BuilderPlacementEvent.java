package me.cobbleBet.api;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/** Fired on the server thread before a physical model is placed, moved, or restored. */
public final class BuilderPlacementEvent extends Event implements Cancellable {
    private static final HandlerList HANDLERS = new HandlerList();
    private final Player player;
    private final String game, modelId;
    private final Location destination;
    private boolean cancelled;

    public BuilderPlacementEvent(Player player, String game, String modelId, Location destination) {
        this.player = player;
        this.game = game;
        this.modelId = modelId;
        this.destination = destination.clone();
    }

    public Player getPlayer() { return player; }
    public String getGame() { return game; }
    /** Null when placing a new model. */
    public String getModelId() { return modelId; }
    public Location getDestination() { return destination.clone(); }
    @Override public boolean isCancelled() { return cancelled; }
    @Override public void setCancelled(boolean value) { cancelled = value; }
    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
