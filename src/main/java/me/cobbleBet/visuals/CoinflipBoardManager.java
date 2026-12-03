package me.cobbleBet.visuals;

import me.cobbleBet.Main;
import me.cobbleBet.gui.CoinflipController;
import me.cobbleBet.gui.MenuTheme;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.text.DecimalFormat;
import java.util.*;

public final class CoinflipBoardManager implements Listener {
    private static final DecimalFormat MONEY = new DecimalFormat("#,##0.##");
    private final Main plugin;
    private final NamespacedKey boardKey;
    private final Map<String, BoardView> boards = new LinkedHashMap<>();
    private List<CoinflipController.Listing> listings = List.of();

    public CoinflipBoardManager(Main plugin) {
        this.plugin = plugin;
        boardKey = new NamespacedKey(plugin, "coinflip_board");
    }

    public void load() {
        clearEntities();
        boards.clear();
        for (Map<?, ?> map : plugin.getDataStore().getMapList("physicalGames.coinflip.boards")) {
            try {
                World world = Bukkit.getWorld(String.valueOf(map.get("world")));
                Style style = Style.parse(String.valueOf(map.get("style")));
                if (world == null || style == null) continue;
                style = PremiumModels.loaded(style, Style.CLASSIC);
                double savedY=number(map.get("y"));
                int modelVersion=map.get("modelVersion") instanceof Number version?version.intValue():1;
                if(modelVersion==1)savedY=Math.floor(savedY)+.03;
                else if(modelVersion==2)savedY-=1.52;
                spawn(new Board(String.valueOf(map.get("id")),
                        new Location(world, number(map.get("x")), savedY, number(map.get("z")), (float)number(map.get("yaw")), 0),
                        style, modelName(String.valueOf(map.get("name")))));
            } catch (RuntimeException error) {
                plugin.getLogger().warning("Skipped an invalid Coinflip board: " + error.getMessage());
            }
        }
    }

    public void create(Player player, String styleName, String name) {
        Style style = Style.parse(styleName);
        if (style == null) { player.sendMessage("§cUnknown style. Choose: " + String.join(", ", styles())); return; }
        if (!PremiumModels.allowed(player, style.id)) return;
        String cleanName = modelName(name);
        plugin.modelEditor.begin(player, new me.cobbleBet.gui.BuilderDraft("coinflip", null, cleanName, .03, 0.85,
                location -> renderDraft(id -> new Board(id, location, style, cleanName)),
                location -> PremiumModels.allowed(player, style.id) && install(new Board(nextId(), location, style, cleanName), null), null));
    }

    public boolean moveHere(Player player, String id) {
        return plugin.modelEditor.move(player, "coinflip", id, true, 0);
    }

    public boolean moveThere(Player player, String id) {
        return plugin.modelEditor.move(player, "coinflip", id, false, 0);
    }

    public boolean rotateByDegrees(Player player, String id, float degrees) {
        return plugin.modelEditor.move(player, "coinflip", id, false, degrees);
    }

    public boolean changeStyle(Player player, String id, String styleName) {
        BoardView view = find(id); if (view == null) return missing(player, id);
        Style style = Style.parse(styleName);
        if (style == null) { player.sendMessage("§cUnknown style. Choose: " + String.join(", ", styles())); return false; }
        if (!PremiumModels.allowed(player, style.id)) return false;
        respawn(view, new Board(view.board.id, view.board.location.clone(), style, view.board.name));
        player.sendMessage("§aBoard §f" + view.board.id + " §anow uses §f" + style.id + "§a."); return true;
    }

    public boolean cycleStyle(Player player, String id) {
        BoardView view = find(id); if (view == null) return missing(player, id);
        if (!Main.premiumEnabled) { player.sendMessage("§6CobbleBet Plus is required to cycle model skins."); return false; }
        Style[] values = Style.values(); return changeStyle(player, id, values[(view.board.style.ordinal()+1)%values.length].id);
    }

    public boolean rename(Player player, String id, String name) {
        BoardView view = find(id); if (view == null) return missing(player, id);
        String clean = name == null ? "" : name.trim(); if (clean.isEmpty()) { player.sendMessage("§cEnter a board name."); return false; }
        respawn(view, new Board(view.board.id, view.board.location.clone(), view.board.style, clean.substring(0, Math.min(28,clean.length()))));
        player.sendMessage("§aRenamed board §f" + view.board.id + "§a."); return true;
    }

    public boolean remove(Player player, String id) {
        BoardView view = find(id); if (view == null) return missing(player, id);
        view.remove(); boards.remove(view.board.id); save();
        player.sendMessage("§aRemoved Coinflip board §f" + view.board.id + "§a."); return true;
    }

    public void updateListings(List<CoinflipController.Listing> next) { listings=List.copyOf(next);boards.values().forEach(BoardView::update); }
    public Set<String> styles(){return PremiumModels.styles("street", "royal", "copper");}
    public List<BoardSummary> summaries(){return boards.values().stream().map(view->view.board.summary()).toList();}
    public BoardSummary summary(String id){BoardView view=find(id);return view==null?null:view.board.summary();}
    public void clearAll() { plugin.tableAccess.clearGame("coinflip");clearEntities();boards.clear();}

    public me.cobbleBet.gui.BuilderDraft moveDraft(Player player, String id) {
        BoardView view = find(id);
        if (view == null) return null;
        Board source = view.board;
        return new me.cobbleBet.gui.BuilderDraft("coinflip", source.id, source.name, .03, 0.85,
                location -> renderDraft(previewId -> new Board(previewId, location, source.style, source.name)),
                location -> {
                    BoardView current = find(id);
                    if (current == null || !editable(player, current)) return false;
                    Board original = current.board;
                    return install(new Board(original.id, location, original.style, original.name), original);
                }, () -> {
                    BoardView current = find(id);
                    return current == null ? null : current.board.location.clone();
                });
    }

    private void renderDraft(java.util.function.Function<String, Board> model) {
        String temporaryId = nextId();
        try { spawn(model.apply(temporaryId)); }
        finally { boards.remove(temporaryId); }
    }

    private boolean install(Board model, Board previous) {
        try {
            spawn(model);
            save();
            if (previous != null) plugin.tableAccess.clear("coinflip", previous.id);
            return true;
        } catch (RuntimeException error) {
            BoardView failed = boards.remove(model.id);
            if (failed != null) failed.remove();
            if (previous != null) spawn(previous);
            plugin.getLogger().warning("Could not save coinflip placement: " + error.getMessage());
            return false;
        }
    }

    private void respawn(BoardView old,Board replacement){old.remove();boards.remove(old.board.id);spawn(replacement);save();}
    private boolean missing(Player player,String id){player.sendMessage("§cNo Coinflip board exists with ID §f"+id+"§c.");return false;}
    private BoardView find(String id){return id==null?null:boards.get(id.toLowerCase(Locale.ROOT));}
    private void clearEntities(){boards.values().forEach(BoardView::remove);}

    private static String modelName(String name) {
        if (name == null || name.isBlank() || name.equals("null") || name.equals("COINFLIP")) return "The Gilded Flip";
        return name.substring(0, Math.min(28, name.length()));
    }

    private void spawn(Board board) {
        World world=board.location.getWorld();if(world==null)return;
        BoardView duplicate=boards.remove(board.id);if(duplicate!=null){duplicate.remove();plugin.getLogger().warning("Removed a duplicate Coinflip model with ID "+board.id+".");}
        List<Entity> entities=new ArrayList<>();float face=board.location.getYaw()+180;

        // A freestanding brass-framed board with a single coin crest.
        entities.add(block(world,point(board.location,0,2.28,0),face,board.style.panel,3.72f,2.18f,.16f));
        entities.add(block(world,point(board.location,0,3.43,.01),face,board.style.frame,4.02f,.20f,.28f));
        entities.add(block(world,point(board.location,0,1.13,.01),face,board.style.frame,4.02f,.20f,.28f));
        entities.add(block(world,point(board.location,-1.91,2.28,.01),face,board.style.frame,.20f,2.50f,.28f));
        entities.add(block(world,point(board.location,1.91,2.28,.01),face,board.style.frame,.20f,2.50f,.28f));
        Material inlay = board.style == Style.CLASSIC ? Material.OXIDIZED_COPPER : board.style.post;
        entities.add(block(world, point(board.location, 0, 3.57, .01), face, inlay, 1.44f, .13f, .27f));
        entities.add(decoration(world, point(board.location, 0, 3.72, .16), face, board.style.icon, false));
        for(double side:new double[]{-1.28,1.28}){
            entities.add(block(world,point(board.location,side,.57,.04),face,board.style.post,.20f,1.14f,.20f));
            entities.add(block(world,point(board.location,side,.08,.04),face,board.style.frame,.72f,.16f,.54f));
            entities.add(block(world,point(board.location,side,.22,.04),face,inlay,.30f,.11f,.30f));
            entities.add(block(world,point(board.location,side,3.43,.16),face,inlay,.42f,.06f,.034f));
        }

        TextDisplay header=text(world,point(board.location,0,3.12,.19),face,Color.fromARGB(145,5,5,5),1.08f);entities.add(header);
        List<TextDisplay> rows=new ArrayList<>();
        for(int i=0;i<4;i++){
            Location at=point(board.location,0,2.72-i*.43,.20);
            TextDisplay row=text(world,at,face,board.style.textBackground,1f);entities.add(row);rows.add(row);
            Interaction hit=BuilderPreviewEntities.spawn(at,Interaction.class,e->{e.setInteractionWidth(3.15f);e.setInteractionHeight(.39f);e.setResponsive(true);e.setPersistent(true);e.getPersistentDataContainer().set(boardKey,PersistentDataType.STRING,board.id);});
            entities.add(hit);
        }
        TextDisplay footer=text(world,point(board.location,0,1.24,.19),face,Color.fromARGB(145,5,5,5),.78f);entities.add(footer);
        PhysicalModelEntityCleaner.mark(plugin,entities,"coinflip:"+board.id);
        BoardView view=new BoardView(board,header,rows,footer,entities);boards.put(board.id,view);view.update();
    }

    private BlockDisplay block(World world,Location center,float yaw,Material material,float width,float height,float depth){return BuilderPreviewEntities.spawn(center,BlockDisplay.class,e->{e.setBlock(material.createBlockData());e.setRotation(yaw,0);e.setPersistent(true);e.setViewRange(1.5f);e.setTransformation(new Transformation(new Vector3f(-width/2,-height/2,-depth/2),new Quaternionf(),new Vector3f(width,height,depth),new Quaternionf()));});}
    private ItemDisplay decoration(World world,Location target,float yaw,Material material,boolean left){return BuilderPreviewEntities.spawn(target,ItemDisplay.class,display->{display.setItemStack(new ItemStack(material));display.setBillboard(Display.Billboard.FIXED);display.setRotation(yaw,0);display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);display.setPersistent(true);display.setViewRange(1.5f);display.setTransformation(new Transformation(new Vector3f(),new Quaternionf().rotateZ((float)Math.toRadians(left?-9:9)),new Vector3f(.42f),new Quaternionf()));display.getPersistentDataContainer().set(boardKey,PersistentDataType.STRING,"model");});}
    private TextDisplay text(World world,Location location,float yaw,Color background,float scale){return BuilderPreviewEntities.spawn(location,TextDisplay.class,e->{e.setBillboard(Display.Billboard.FIXED);e.setRotation(yaw,0);e.setAlignment(TextDisplay.TextAlignment.CENTER);e.setBackgroundColor(background);e.setShadowed(true);e.setSeeThrough(false);e.setLineWidth(340);e.setPersistent(true);e.setTransformation(new Transformation(new Vector3f(),new Quaternionf(),new Vector3f(scale),new Quaternionf()));});}
    private Location point(Location origin,double right,double up,double forward){double r=Math.toRadians(origin.getYaw());return origin.clone().add(-Math.cos(r)*right+Math.sin(r)*forward,up,-Math.sin(r)*right-Math.cos(r)*forward);}
    private org.bukkit.util.Vector direction(float yaw){double r=Math.toRadians(yaw);return new org.bukkit.util.Vector(-Math.sin(r),0,Math.cos(r));}
    private double number(Object value){return value instanceof Number n?n.doubleValue():Double.parseDouble(String.valueOf(value));}
    private String nextId(){String id;do{id=UUID.randomUUID().toString().substring(0,6).toLowerCase(Locale.ROOT);}while(boards.containsKey(id));return id;}

    private void save(){List<Map<String,Object>> rows=new ArrayList<>();for(BoardView view:boards.values()){Board b=view.board;Map<String,Object> row=new LinkedHashMap<>();row.put("id",b.id);row.put("modelVersion",3);row.put("world",b.location.getWorld().getName());row.put("x",b.location.getX());row.put("y",b.location.getY());row.put("z",b.location.getZ());row.put("yaw",b.location.getYaw());row.put("style",b.style.id);row.put("name",b.name);rows.add(row);}plugin.getDataStore().set("physicalGames.coinflip.boards",rows);}

    public boolean repair(Player player, String id) {
        BoardView view = find(id);
        if (view == null) return missing(player, id);
        if (!editable(player, view)) return false;
        PhysicalModelEntityCleaner.removeModel(plugin, view.board.location, "coinflip", view.board.id);
        respawn(view, view.board);
        return true;
    }

    private boolean editable(Player player, BoardView view) {
        if (view.round == null) return true;
        player.sendMessage("§cWait for the current Coinflip reveal.");
        return false;
    }

    public void revealNearby(Player player, String round, String opponent, boolean won) {
        if (!plugin.getConfig().getBoolean("physicalSpectators.coinflip", true)) return;
        BoardView view = boards.values().stream()
                .filter(board -> board.board.location.getWorld().equals(player.getWorld()))
                .filter(board -> board.board.location.distanceSquared(player.getLocation()) <= 144)
                .min(Comparator.comparingDouble(board -> board.board.location.distanceSquared(player.getLocation())))
                .orElse(null);
        if (view == null || view.round != null) return;
        view.round = round;
        String winner = won ? player.getName() : opponent;
        String other = won ? opponent : player.getName();
        int[] ticks = {0, 2, 4, 6, 8, 10, 12, 14, 16, 18, 21, 24, 27, 30, 35, 40, 45};
        view.rows.get(0).text(Component.text(winner + "  vs  " + other, NamedTextColor.WHITE));
        view.rows.get(3).text(Component.text("Spectating · No stake", NamedTextColor.GRAY));
        boolean reducedMotion = MenuTheme.reducedMotion(plugin);
        if (!reducedMotion) for (int frame = 0; frame < ticks.length; frame++) {
            String left = frame % 2 == 0 ? winner : other;
            String right = frame % 2 == 0 ? other : winner;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (find(view.board.id) != view || !round.equals(view.round)) return;
                view.rows.get(1).text(Component.text(left + "   ◆   " + right, NamedTextColor.GRAY));
                view.rows.get(2).text(Component.text("WINNER  →  " + right, NamedTextColor.GOLD));
            }, ticks[frame]);
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (find(view.board.id) != view || !round.equals(view.round)) return;
            view.rows.get(1).text(Component.text(other, NamedTextColor.GRAY));
            view.rows.get(2).text(Component.text("WINNER  →  " + winner, NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
            for (Player spectator : view.board.location.getNearbyPlayers(12)) {
                MenuTheme.sound(plugin, spectator, Sound.BLOCK_AMETHYST_BLOCK_CHIME, .42f, 1.15f);
            }
        }, reducedMotion ? 1L : 50L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (find(view.board.id) == view && round.equals(view.round)) {
                view.round = null;
                view.update();
            }
        }, reducedMotion ? 65L : 115L);
    }

    @EventHandler(ignoreCancelled = true) public void interact(PlayerInteractEntityEvent event) {
        if (event.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) return;
        String id = event.getRightClicked().getPersistentDataContainer().get(boardKey, PersistentDataType.STRING);
        BoardView view = find(id);
        if (view == null) return;
        event.setCancelled(true);
        if (view.round != null) {
            event.getPlayer().sendActionBar(Component.text("Watching the current Coinflip reveal", NamedTextColor.GOLD));
        } else if (plugin.tableAccess.enter(event.getPlayer(), "coinflip", id, view.board.location, () -> false)) {
            plugin.coinflipController.openAt(event.getPlayer(), id);
        }
    }

    private final class BoardView {
        final Board board;final TextDisplay header;final List<TextDisplay> rows;final TextDisplay footer;final List<Entity> entities;
        String round;
        BoardView(Board board,TextDisplay header,List<TextDisplay> rows,TextDisplay footer,List<Entity> entities){this.board=board;this.header=header;this.rows=rows;this.footer=footer;this.entities=entities;}
        void update(){if(round!=null)return;header.text(Component.text(board.name,board.style.accent).decorate(TextDecoration.BOLD));for(int i=0;i<rows.size();i++){if(i<listings.size()){var flip=listings.get(i);rows.get(i).text(Component.text(flip.creatorName()+"  •  ",NamedTextColor.WHITE).append(Component.text(MONEY.format(flip.amount()),board.style.accent)));}else rows.get(i).text(Component.text(i==0?"No open Coinflips":"",NamedTextColor.GRAY));}footer.text(Component.empty());}
        void remove(){entities.forEach(entity->{if(entity!=null&&!entity.isDead())entity.remove();});}
    }
    private static final class Board {final String id;final Location location;final Style style;final String name;Board(String id,Location location,Style style,String name){this.id=id.toLowerCase(Locale.ROOT);this.location=location;this.style=style;this.name=name;}BoardSummary summary(){return new BoardSummary(id,name,style.id,location.getWorld().getName(),location.getBlockX(),location.getBlockY(),location.getBlockZ());}}
    public record BoardSummary(String id,String name,String style,String world,int x,int y,int z){public String locationText(){return world+" · "+x+", "+y+", "+z;}}
    private enum Style {
        STREET("street",Material.GRAY_CONCRETE,Material.POLISHED_BLACKSTONE,Material.DARK_OAK_LOG,Color.fromARGB(190,30,33,36),NamedTextColor.GOLD,Material.GOLD_NUGGET),
        CLASSIC("classic",Material.DARK_OAK_PLANKS,Material.STRIPPED_DARK_OAK_LOG,Material.DARK_OAK_LOG,Color.fromARGB(190,24,42,31),NamedTextColor.GREEN,Material.EMERALD),
        ROYAL("royal",Material.PURPLE_CONCRETE,Material.GILDED_BLACKSTONE,Material.POLISHED_BLACKSTONE,Color.fromARGB(190,43,29,63),NamedTextColor.LIGHT_PURPLE,Material.AMETHYST_SHARD),
        COPPER("copper",Material.WAXED_COPPER_BLOCK,Material.WAXED_CUT_COPPER,Material.DEEPSLATE_BRICK_WALL,Color.fromARGB(190,65,39,27),NamedTextColor.GOLD,Material.COPPER_INGOT);
        final String id;final Material panel,frame,post;final Color textBackground;final NamedTextColor accent;final Material icon;
        Style(String id,Material panel,Material frame,Material post,Color textBackground,NamedTextColor accent,Material icon){this.id=id;this.panel=panel;this.frame=frame;this.post=post;this.textBackground=textBackground;this.accent=accent;this.icon=icon;}
        static Style parse(String value){for(Style style:values())if(style.id.equalsIgnoreCase(value))return style;return null;}
    }
}
