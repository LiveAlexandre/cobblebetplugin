package me.cobbleBet.gui;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import me.cobbleBet.Main;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.conversations.ConversationFactory;
import org.bukkit.conversations.Prompt;
import org.bukkit.conversations.StringPrompt;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.scheduler.BukkitRunnable;
import org.jetbrains.annotations.NotNull;

import java.text.DecimalFormat;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

public final class CoinflipController implements Listener {
    private static final int[] LISTING_SLOTS = {10,11,12,13,14,15,16,19,20,21,22,23,24,25,28,29,30,31,32,33,34};
    private static final int[] CIRCLE_SLOTS = {12,13,14,24,33,41,40,39,29,20};
    private static final int[] REEL_SLOTS = {19,20,21,22,23,24,25};
    private static final DecimalFormat MONEY = new DecimalFormat("#,##0.##");
    private final Main plugin;
    private final List<Listing> listings = new CopyOnWriteArrayList<>();
    private final Map<UUID, View> openViews = new HashMap<>();
    private final Map<UUID, Rematch> invitations = new HashMap<>();
    private final Set<String> invitedRounds = new HashSet<>();
    private String currency = "Coins";
    private double maximumAmount = 1_000_000_000_000D;

    public CoinflipController(Main plugin) { this.plugin = plugin; }

    public void requestLobby() {
        if (plugin.cobbleSocketClient == null || !plugin.cobbleSocketClient.isApproved()) return;
        JsonObject request = new JsonObject(); request.addProperty("type", "coinflipAction"); request.addProperty("action", "list");
        plugin.cobbleSocketClient.send(request.toString());
    }

    public void acceptLobby(JsonObject json) {
        List<Listing> next = new ArrayList<>();
        if (json.has("listings") && json.get("listings").isJsonArray()) {
            for (var element : json.getAsJsonArray("listings")) {
                try {
                    JsonObject row = element.getAsJsonObject();
                    next.add(new Listing(row.get("id").getAsString(), row.get("creatorName").getAsString(),
                            row.has("creatorUUID") && !row.get("creatorUUID").isJsonNull() ? row.get("creatorUUID").getAsString() : "",
                            row.get("amount").getAsDouble(), row.get("payout").getAsDouble(), row.get("createdAt").getAsLong()));
                } catch (RuntimeException ignored) {}
            }
        }
        listings.clear(); listings.addAll(next);
        if (json.has("currency")) currency = json.get("currency").getAsString();
        if (json.has("maximumAmount") && json.get("maximumAmount").getAsDouble() > 0) maximumAmount = json.get("maximumAmount").getAsDouble();
        Bukkit.getScheduler().runTask(plugin, () -> {
            for (var entry : new ArrayList<>(openViews.entrySet())) {
                Player player = Bukkit.getPlayer(entry.getKey());
                if (player != null && entry.getValue().kind == Kind.LOBBY) renderLobby(player, entry.getValue().page);
            }
            if (plugin.coinflipBoardManager != null) plugin.coinflipBoardManager.updateListings(listings);
        });
    }

    public void openLobby(Player player, int page) {
        if (!plugin.requireGameEnabled(player, "coinflip")) return;
        requestLobby();
        renderLobby(player, page);
    }

    public void openAt(Player player, String id) {
        plugin.tableAccess.bind(player, "coinflip", id);
        openLobby(player, 0);
    }

    private void renderLobby(Player player, int requestedPage) {
        int pages = Math.max(1, (int)Math.ceil(listings.size() / (double)LISTING_SLOTS.length));
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        MenuHolder holder = new MenuHolder(Kind.LOBBY, page, null, false);
        Inventory inv = Bukkit.createInventory(holder, 45, MenuTheme.title("Coinflip Lobby")); holder.inventory = inv;
        fill(inv, Material.YELLOW_STAINED_GLASS_PANE);
        inv.setItem(4, item(Material.PLAYER_HEAD, "Open matches", NamedTextColor.WHITE,
                listings.size() + " listed on this server"));
        inv.setItem(8, item(Material.GOLD_NUGGET, "Wallet " + money(plugin.getEconomyManager().getBalance(player)), NamedTextColor.GOLD));
        int start = page * LISTING_SLOTS.length;
        for (int i = 0; i < LISTING_SLOTS.length && start + i < listings.size(); i++) {
            Listing listing = listings.get(start + i);
            holder.visibleListings.put(LISTING_SLOTS[i], listing.id);
            inv.setItem(LISTING_SLOTS[i], listingItem(player, listing));
        }
        if (listings.isEmpty()) inv.setItem(22, item(Material.CLOCK, "No open Coinflips", NamedTextColor.GRAY,
                "Create one and wait for a challenger."));
        inv.setItem(36, item(Material.EMERALD, "Challenge a player", NamedTextColor.GREEN,
                "Post a stake for another player to match."));
        if (page > 0) inv.setItem(39, item(Material.ARROW, "Previous page", NamedTextColor.WHITE));
        inv.setItem(40, item(Material.SUNFLOWER, "Refresh", NamedTextColor.YELLOW, listings.size() + " open on this server"));
        if (page + 1 < pages) inv.setItem(41, item(Material.ARROW, "Next page", NamedTextColor.WHITE));
        inv.setItem(42, item(Material.NETHER_STAR, "Flip against the server", NamedTextColor.AQUA,
                "50% win chance · 15% off the matched pot"));
        inv.setItem(44, item(Material.BARRIER, "Close", NamedTextColor.RED));
        player.openInventory(inv);
        openViews.put(player.getUniqueId(), new View(Kind.LOBBY, page));
    }

    public void openCreateMenu(Player player) { openStakeMenu(player, false); }

    private void openStakeMenu(Player player, boolean server) {
        if (!plugin.requireGameEnabled(player, "coinflip")) return;
        MenuHolder holder = new MenuHolder(server ? Kind.SERVER : Kind.CREATE, 0, null, false);
        Inventory inv = Bukkit.createInventory(holder, 27, MenuTheme.title(server ? "Coinflip · Server" : "Create a Coinflip")); holder.inventory = inv;
        fill(inv, Material.BLACK_STAINED_GLASS_PANE);
        double[] values = {10, 50, 100, 500, 1000};
        int[] slots = {10,11,12,13,14};
        for (int i=0;i<values.length;i++) inv.setItem(slots[i], item(Material.GOLD_NUGGET, money(values[i]), NamedTextColor.GOLD,
                server ? new String[] {"50% win chance", "Winner receives: " + money(Math.floor(Math.round(values[i] * 10) * 17 / 10.0) / 10),
                        "15% cut on the matched pot"} : WagerPreview.lines(plugin, "coinflip", values[i], 12, "medium", 1, "")));
        inv.setItem(16, item(Material.NAME_TAG, "Custom amount", NamedTextColor.AQUA,
                server ? "50% win chance · 15% cut on the matched pot" : "Type any amount in chat.", "Maximum: " + money(maximumAmount)));
        inv.setItem(22, item(Material.ARROW, "Back to lobby", NamedTextColor.GRAY));
        openViews.put(player.getUniqueId(), new View(holder.kind, 0));
        player.openInventory(inv);
    }

    public void create(Player player, String rawAmount) { submitStake(player, rawAmount, false); }

    private void submitStake(Player player, String rawAmount, boolean server) {
        if (!plugin.requireGameEnabled(player, "coinflip")) return;
        double amount;
        try { amount = Double.parseDouble(rawAmount.replace(",", "")); }
        catch (NumberFormatException error) { player.sendMessage(Component.text("Enter a valid Coinflip amount.", NamedTextColor.RED)); return; }
        if (!Double.isFinite(amount) || amount < .1 || amount > maximumAmount || Math.abs(amount * 10 - Math.round(amount * 10)) > .001) {
            player.sendMessage(Component.text("Choose an amount from 0.1 to " + money(maximumAmount) + ".", NamedTextColor.RED)); return;
        }
        send(player, server ? "server" : "create", null, amount);
    }

    public void confirm(Player player, String id, boolean cancel) {
        if (!cancel && !plugin.requireGameEnabled(player, "coinflip")) return;
        Listing listing = listings.stream().filter(row -> row.id.equals(id)).findFirst().orElse(null);
        if (listing == null) { player.sendMessage(Component.text("That Coinflip is no longer open.", NamedTextColor.RED)); requestLobby(); return; }
        MenuHolder holder = new MenuHolder(Kind.CONFIRM, 0, id, cancel);
        Inventory inv = Bukkit.createInventory(holder, 27, MenuTheme.title(cancel ? "Cancel Coinflip?" : "Match Coinflip?")); holder.inventory = inv;
        fill(inv, Material.GRAY_STAINED_GLASS_PANE);
        inv.setItem(13, listingItem(player, listing));
        inv.setItem(11, item(Material.LIME_CONCRETE, cancel ? "Cancel and refund" : "Match for " + money(listing.amount), NamedTextColor.GREEN,
                cancel ? "Your reserved stake will be returned." : "Win chance: 50%",
                cancel ? "Click to confirm." : "Winner receives: " + money(listing.payout)));
        inv.setItem(15, item(Material.RED_CONCRETE, "Go back", NamedTextColor.RED));
        openViews.put(player.getUniqueId(), new View(Kind.CONFIRM, 0));
        player.openInventory(inv);
    }

    private void send(Player player, String action, String id, double amount) {
        if (!action.equals("cancel") && !plugin.requireGameEnabled(player, "coinflip")) return;
        if (!action.equals("cancel")) {
            double stake = (action.equals("create") || action.equals("server")) ? amount : listings.stream().filter(listing -> listing.id.equals(id)).mapToDouble(Listing::amount).findFirst().orElse(0);
            if (stake <= 0 || !plugin.tableAccess.allowWager(player, "coinflip", stake)) return;
            if (!action.equals("server")) plugin.tableAccess.quote(player, "coinflip", stake, 12, "medium", 1, "");
        }
        if (plugin.cobbleSocketClient == null || !plugin.cobbleSocketClient.isApproved()) {
            player.sendMessage(Component.text("CobbleBet is reconnecting. Try again shortly.", NamedTextColor.RED)); return;
        }
        JsonObject request = new JsonObject(); request.addProperty("type", "coinflipAction"); request.addProperty("action", action);
        request.addProperty("playerUUID", player.getUniqueId().toString()); request.addProperty("playerName", player.getName());
        if (id != null) request.addProperty("id", id); if (amount > 0) request.addProperty("amount", amount);
        plugin.cobbleSocketClient.send(request.toString());
        player.closeInventory();
        player.sendActionBar(Component.text(action.equals("create") ? "Listing your Coinflip…" : action.equals("join") ? "Matching Coinflip…" : action.equals("server") ? "Flipping against the server…" : "Cancelling Coinflip…", NamedTextColor.GRAY));
    }

    private void customPrompt(Player player, boolean server) {
        player.closeInventory();
        player.sendMessage(Component.text("Type your Coinflip stake in chat, or type cancel.", NamedTextColor.AQUA));
        new ConversationFactory(plugin).withLocalEcho(false).withTimeout(30).withFirstPrompt(new StringPrompt() {
            @Override public @NotNull String getPromptText(@NotNull org.bukkit.conversations.ConversationContext context) { return ""; }
            @Override public Prompt acceptInput(@NotNull org.bukkit.conversations.ConversationContext context, String input) {
                if (!input.equalsIgnoreCase("cancel")) Bukkit.getScheduler().runTask(plugin, () -> submitStake(player, input, server));
                else player.sendMessage(Component.text("Coinflip creation cancelled.", NamedTextColor.GRAY));
                return END_OF_CONVERSATION;
            }
        }).buildConversation(player).begin();
    }

    @EventHandler public void click(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || !(event.getView().getTopInventory().getHolder() instanceof MenuHolder holder)) return;
        event.setCancelled(true); if (event.getClickedInventory() != event.getView().getTopInventory()) return;
        if (!event.isLeftClick() && !event.isRightClick()) return;
        int slot = event.getRawSlot();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.getOpenInventory().getTopInventory() == holder.inventory) handleClick(player, holder, slot);
        });
    }

    private void handleClick(Player player, MenuHolder holder, int slot) {
        if (holder.kind == Kind.LOBBY) {
            if (slot == 36) openCreateMenu(player); else if (slot == 40) openLobby(player, holder.page); else if (slot == 42) openStakeMenu(player, true); else if (slot == 44) player.closeInventory();
            else if (slot == 39 && holder.page > 0) renderLobby(player, holder.page - 1); else if (slot == 41) renderLobby(player, holder.page + 1);
            else {
                String id = holder.visibleListings.get(slot);
                listings.stream().filter(listing -> listing.id.equals(id)).findFirst().ifPresent(listing -> confirm(player, listing.id, listing.isMine(player)));
            }
        } else if (holder.kind == Kind.CREATE || holder.kind == Kind.SERVER) {
            boolean server = holder.kind == Kind.SERVER;
            if (slot >= 10 && slot <= 14) { double[] values={10,50,100,500,1000}; submitStake(player, String.valueOf(values[slot-10]), server); }
            else if (slot == 16) customPrompt(player, server); else if (slot == 22) openLobby(player, 0);
        } else if (holder.kind == Kind.CONFIRM) {
            if (slot == 11) send(player, holder.cancel ? "cancel" : "join", holder.id, -1);
            else if (slot == 15) openLobby(player, 0);
        } else if (holder.kind == Kind.REVEAL && holder.finished) {
            if (slot == 49) openLobby(player, 0);
            if (slot == 51 && holder.rematch != null) {
                invite(player, holder.rematch);
                holder.rematch = null;
                holder.inventory.setItem(51, null);
            }
        }
    }

    @EventHandler public void drag(org.bukkit.event.inventory.InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof MenuHolder) event.setCancelled(true);
    }

    private void invite(Player player, Rematch rematch) {
        Player opponent = Bukkit.getPlayer(rematch.opponent);
        if (!plugin.requireGameEnabled(player, "coinflip") || opponent == null || rematch.until < System.currentTimeMillis()) {
            player.sendMessage(Component.text("That rematch has expired or your opponent is offline.", NamedTextColor.RED));
            return;
        }
        if (invitations.containsKey(opponent.getUniqueId()) || !invitedRounds.add(rematch.round)) {
            player.sendMessage(Component.text("There is already a rematch invitation.", NamedTextColor.GRAY));
            return;
        }
        Rematch invite = new Rematch(rematch.round, player.getUniqueId(), rematch.stake, rematch.until);
        invitations.put(opponent.getUniqueId(), invite);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            invitations.remove(opponent.getUniqueId(), invite);
            invitedRounds.remove(rematch.round);
        }, 1200L);
        player.sendMessage(Component.text("Rematch invitation sent to " + opponent.getName() + ".", NamedTextColor.GOLD));
        opponent.sendMessage(Component.text(player.getName() + " invited you to a rematch for " + money(invite.stake) + ". ", NamedTextColor.GOLD)
                .append(Component.text("[Accept]", NamedTextColor.GREEN).clickEvent(ClickEvent.runCommand("/coinflip rematch " + invite.round)))
                .append(Component.text("  [Decline]", NamedTextColor.GRAY).clickEvent(ClickEvent.runCommand("/coinflip decline " + invite.round))));
    }

    public void answerRematch(Player player, String round, boolean accept) {
        Rematch invite = invitations.get(player.getUniqueId());
        if (invite == null || !invite.round.equals(round) || invite.until < System.currentTimeMillis()) {
            player.sendMessage(Component.text("That invitation has expired.", NamedTextColor.GRAY));
            return;
        }
        invitations.remove(player.getUniqueId(), invite);
        Player opponent = Bukkit.getPlayer(invite.opponent);
        if (!accept) {
            if (opponent != null) opponent.sendMessage(Component.text(player.getName() + " declined the rematch.", NamedTextColor.GRAY));
            player.sendMessage(Component.text("Rematch declined.", NamedTextColor.GRAY));
            return;
        }
        if (opponent == null || !plugin.requireGameEnabled(player, "coinflip") || !plugin.requireGameEnabled(opponent, "coinflip")
                || Main.isPermissionRequired("gamble") && !opponent.hasPermission("cobblebet.gamble")
                || !plugin.tableAccess.allowWager(player, "coinflip", invite.stake)
                || !plugin.tableAccess.allowWager(opponent, "coinflip", invite.stake)
                || plugin.cobbleSocketClient == null || !plugin.cobbleSocketClient.isApproved()) {
            player.sendMessage(Component.text("The rematch is unavailable right now.", NamedTextColor.RED));
            return;
        }
        JsonObject request = new JsonObject();
        request.addProperty("type", "coinflipAction");
        request.addProperty("action", "rematch");
        request.addProperty("id", invite.round);
        request.addProperty("playerUUID", player.getUniqueId().toString());
        request.addProperty("playerName", player.getName());
        request.addProperty("opponentUUID", opponent.getUniqueId().toString());
        request.addProperty("opponentName", opponent.getName());
        request.addProperty("amount", invite.stake);
        try {
            plugin.cobbleSocketClient.send(request.toString());
            player.sendActionBar(Component.text("Checking both wallets…", NamedTextColor.GOLD));
        } catch (RuntimeException error) {
            player.sendMessage(Component.text("The rematch could not be sent.", NamedTextColor.RED));
        }
    }

    @EventHandler public void close(InventoryCloseEvent event) {
        if (event.getInventory().getHolder() instanceof MenuHolder holder && holder.kind != Kind.REVEAL) openViews.remove(event.getPlayer().getUniqueId());
    }

    public void actionResult(JsonObject json) {
        if (!json.has("playerUUID")) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player player;
            try { player = Bukkit.getPlayer(UUID.fromString(json.get("playerUUID").getAsString())); } catch (RuntimeException e) { return; }
            if (player == null) return;
            boolean success = json.has("success") && json.get("success").getAsBoolean();
            String message = json.has("message") ? json.get("message").getAsString() : "Coinflip updated.";
            player.sendMessage(Component.text(message, success ? NamedTextColor.GREEN : NamedTextColor.RED));
            if (success) requestLobby();
        });
    }

    public void reveal(Player player, boolean won, double amount, String opponent, UUID opponentId, double stake, String round) {
        boolean circle = !"reel".equalsIgnoreCase(plugin.getConfig().getString("websiteCustomization.gameRules.coinflip.spinStyle", "circle"));
        int[] track = circle ? CIRCLE_SLOTS : REEL_SLOTS;
        int winnerIndex = 3;
        MenuHolder holder = new MenuHolder(Kind.REVEAL, 0, null, false);
        Inventory inv = Bukkit.createInventory(holder, 54, MenuTheme.title("Coinflip · Reveal")); holder.inventory=inv;
        fill(inv, Material.YELLOW_STAINED_GLASS_PANE);
        ItemStack selfHead = head(player, player.getName(), NamedTextColor.WHITE);
        ItemStack otherHead = opponentId == null ? item(Material.NETHER_STAR, opponent, NamedTextColor.AQUA)
                : head(Bukkit.getOfflinePlayer(opponentId), opponent, NamedTextColor.WHITE);
        if (opponentId != null && stake > 0 && round.matches("[a-f0-9-]{12,40}")) {
            holder.rematch = new Rematch(round, opponentId, stake, System.currentTimeMillis() + 60_000);
        }
        if (!round.isBlank()) plugin.coinflipBoardManager.revealNearby(player, round, opponent, won);
        inv.setItem(4, item(Material.CLOCK, "Revealing winner", NamedTextColor.GOLD, player.getName() + " vs " + opponent));
        if (circle) {
            inv.setItem(23, item(Material.GOLD_INGOT, "WINNER  →", NamedTextColor.GOLD));
        } else {
            inv.setItem(13, item(Material.GOLD_INGOT, "▼  WINNER  ▼", NamedTextColor.GOLD));
            inv.setItem(31, item(Material.GOLD_INGOT, "▲  WINNER  ▲", NamedTextColor.GOLD));
        }
        player.openInventory(inv);
        new BukkitRunnable() {
            int tick, step; long next;
            @Override public void run() {
                if (!player.isOnline() || player.getOpenInventory().getTopInventory().getHolder() != holder) { cancel(); return; }
                tick++; if (tick < next) return;
                step++;
                if (MenuTheme.reducedMotion(plugin)) step = 18;
                if (step < 18) {
                    for (int i=0;i<track.length;i++) inv.setItem(track[i], (i + step) % 2 == 0 ? selfHead : otherHead);
                    MenuTheme.sound(plugin, player, Sound.BLOCK_NOTE_BLOCK_HAT, .32f, 1.3f - step * .024f);
                    next = tick + (step < 9 ? 2 : step < 14 ? 3 : 5);
                }
                if (step >= 18) {
                    ItemStack winner = won ? selfHead : otherHead, loser = won ? otherHead : selfHead;
                    String winnerName = won ? player.getName() : opponent;
                    for (int i = 0; i < track.length; i++) {
                        if (i == winnerIndex) {
                            ItemStack result = winner.clone();
                            result.editMeta(meta -> meta.displayName(Component.text(winnerName, won ? NamedTextColor.GREEN : NamedTextColor.RED)
                                    .decoration(TextDecoration.ITALIC, false)));
                            inv.setItem(track[i], result);
                        } else inv.setItem(track[i], Math.abs(i - winnerIndex) % 2 == 0 ? winner : loser);
                    }
                    if (circle) {
                        inv.setItem(23, item(Material.GOLD_BLOCK, "WINNER  →", NamedTextColor.GOLD));
                    } else {
                        inv.setItem(13, item(Material.GOLD_BLOCK, "▼  " + winnerName + " WINS  ▼", NamedTextColor.GOLD));
                        inv.setItem(31, item(Material.GOLD_BLOCK, "▲  RESULT  ▲", NamedTextColor.GOLD));
                    }
                    inv.setItem(49, item(won ? Material.EMERALD_BLOCK : Material.REDSTONE_BLOCK,
                            won ? "You won • payout " + money(amount) : "You lost • stake " + money(amount), won ? NamedTextColor.GREEN : NamedTextColor.RED,
                            "Opponent: " + opponent, "Click to return."));
                    inv.setItem(4, item(Material.GOLD_INGOT, winnerName + " wins", NamedTextColor.GOLD));
                    if (holder.rematch != null) inv.setItem(51, item(Material.REPEATER, "Rematch", NamedTextColor.AQUA, "Same opponent and stake", "Both players must agree."));
                    holder.finished = true;
                    MenuTheme.sound(plugin, player, won ? Sound.BLOCK_AMETHYST_BLOCK_CHIME : Sound.BLOCK_NOTE_BLOCK_BASS, .8f, won ? 1.2f : .7f);
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 0, 1);
    }

    private ItemStack listingItem(Player viewer, Listing listing) {
        OfflinePlayer owner;
        try { owner = listing.creatorUUID.isBlank() ? Bukkit.getOfflinePlayer(listing.creatorName) : Bukkit.getOfflinePlayer(UUID.fromString(listing.creatorUUID)); }
        catch (IllegalArgumentException ignored) { owner = Bukkit.getOfflinePlayer(listing.creatorName); }
        ItemStack head = head(owner, listing.creatorName, NamedTextColor.AQUA);
        ItemMeta meta=head.getItemMeta(); meta.lore(List.of(Component.text("Stake: " + money(listing.amount), NamedTextColor.GOLD),
                Component.text("Win chance: 50%", NamedTextColor.AQUA),
                Component.text("Winner receives: " + money(listing.payout), NamedTextColor.GREEN),
                Component.text(listing.isMine(viewer) ? "Click to cancel and refund" : "Click to match", listing.isMine(viewer) ? NamedTextColor.RED : NamedTextColor.YELLOW)));
        head.setItemMeta(meta); return head;
    }
    private ItemStack head(OfflinePlayer owner, String name, NamedTextColor color) { ItemStack stack=new ItemStack(Material.PLAYER_HEAD); SkullMeta meta=(SkullMeta)stack.getItemMeta(); meta.setOwningPlayer(owner); meta.displayName(Component.text(name,color).decoration(TextDecoration.ITALIC,false)); stack.setItemMeta(meta); return stack; }
    private ItemStack item(Material material, String name, NamedTextColor color, String... lore) { return MenuTheme.item(material, name, color, lore); }
    private void fill(Inventory inventory, Material accent) { MenuTheme.gameFrame(inventory, accent); }
    private int indexOfSlot(int slot){for(int i=0;i<LISTING_SLOTS.length;i++)if(LISTING_SLOTS[i]==slot)return i;return -1;}
    private String money(double amount){return MONEY.format(amount)+" "+currency;}
    public List<Listing> getListings(){return List.copyOf(listings);}

    public record Listing(String id,String creatorName,String creatorUUID,double amount,double payout,long createdAt){public boolean isMine(Player player){return player.getUniqueId().toString().equalsIgnoreCase(creatorUUID);}}
    private enum Kind { LOBBY, CREATE, SERVER, CONFIRM, REVEAL }
    private record View(Kind kind,int page){}
    private record Rematch(String round, UUID opponent, double stake, long until) {}
    private static final class MenuHolder implements InventoryHolder { final Kind kind;final int page;final String id;final boolean cancel;final Map<Integer,String> visibleListings=new HashMap<>();Inventory inventory;boolean finished;Rematch rematch;MenuHolder(Kind kind,int page,String id,boolean cancel){this.kind=kind;this.page=page;this.id=id;this.cancel=cancel;}@Override public @NotNull Inventory getInventory(){return inventory;}}
}
