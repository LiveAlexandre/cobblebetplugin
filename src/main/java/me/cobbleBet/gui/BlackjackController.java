package me.cobbleBet.gui;

import com.google.gson.*;
import me.cobbleBet.Main;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.conversations.*;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

import java.text.DecimalFormat;
import java.util.*;

public final class BlackjackController implements Listener {
    @EventHandler public void guardDrag(org.bukkit.event.inventory.InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof MenuHolder) event.setCancelled(true);
    }

    private static final DecimalFormat MONEY=new DecimalFormat("#,##0.##");
    private final Main plugin;
    private final Map<UUID,State> states=new HashMap<>();
    private final Map<UUID,String> physicalTables=new HashMap<>();
    public BlackjackController(Main plugin){this.plugin=plugin;}

    public void open(Player player){plugin.tableAccess.bind(player,"blackjack",null);cancelPhysical(player.getUniqueId());if(!plugin.requireGameEnabled(player,"blackjack")||!request(player,"open",null))return;State state=states.get(player.getUniqueId());if(state!=null)state.physicalResult=false;if(state!=null&&state.started)renderTable(player,state);else openBetMenu(player);}
    public void openAt(Player player, String id) { open(player); plugin.tableAccess.bind(player, "blackjack", id); }
    public void openPhysical(Player player,String tableId){if(!plugin.requireGameEnabled(player,"blackjack")){plugin.blackjackTableManager.cancel(tableId,player.getUniqueId());return;}plugin.tableAccess.bind(player,"blackjack",tableId);physicalTables.put(player.getUniqueId(),tableId);if(plugin.gamblingIndicatorManager!=null)plugin.gamblingIndicatorManager.expectPhysicalReveal(player.getUniqueId(),"blackjack",48L);if(!request(player,"open",null)){cancelPhysical(player.getUniqueId());return;}State state=states.get(player.getUniqueId());if(state!=null&&state.started)showState(player,state);else openBetMenu(player);}
    public void openBetMenu(Player player){if(!plugin.requireGameEnabled(player,"blackjack"))return;MenuHolder holder=new MenuHolder(Kind.BET);Inventory inv=Bukkit.createInventory(holder, 27, MenuTheme.title("Blackjack · Place your bet"));holder.inventory=inv;fill(inv, Material.GREEN_STAINED_GLASS_PANE);double[] amounts={10,50,100,500,1000};int[] slots={10,11,12,13,14};for(int i=0;i<amounts.length;i++)inv.setItem(slots[i],item(Material.GOLD_INGOT,MONEY.format(amounts[i]),NamedTextColor.GOLD,WagerPreview.lines(plugin,"blackjack",amounts[i],12,"medium",1,"")));inv.setItem(16,item(Material.NAME_TAG,"Custom bet",NamedTextColor.AQUA,"Type an amount in chat."));inv.setItem(22,item(Material.BARRIER,"Close",NamedTextColor.RED));player.openInventory(inv);}
    public void start(Player player,String raw){if(!plugin.requireGameEnabled(player,"blackjack"))return;double bet;try{bet=Double.parseDouble(raw.replace(",",""));}catch(NumberFormatException e){player.sendMessage(Component.text("Enter a valid Blackjack bet.",NamedTextColor.RED));return;}if(!Double.isFinite(bet)||bet<.1||bet>1e12||Math.abs(bet*10-Math.round(bet*10))>.001){player.sendMessage(Component.text("Blackjack bets must be at least 0.1 and use one decimal place.",NamedTextColor.RED));return;}if(!plugin.tableAccess.allowWager(player,"blackjack",bet))return;plugin.tableAccess.quote(player,"blackjack",bet,12,"medium",1,"");State state=states.computeIfAbsent(player.getUniqueId(),key->new State());if(state.awaitingStart||state.started)return;state.stake=bet;state.result=null;state.outcome=null;state.winnings=0;state.physicalResult=false;state.awaitingStart=true;JsonObject extra=new JsonObject();extra.addProperty("bet",bet);extra.addProperty("clientSeed",UUID.randomUUID().toString());if(!request(player,"start",extra)){state.awaitingStart=false;cancelPhysical(player.getUniqueId());return;}player.closeInventory();player.sendActionBar(Component.text("Dealing your Blackjack hand…",NamedTextColor.GRAY));}
    public void action(Player player,String action){State state=states.get(player.getUniqueId());if(state==null||!state.started){player.sendMessage(Component.text("Start a Blackjack hand first.",NamedTextColor.RED));return;}if(state.nextActionAt>System.currentTimeMillis())return;if(action.equals("double")&&!plugin.tableAccess.allowWager(player,"blackjack",state.stake*2))return;if(!request(player,action,null))return;state.nextActionAt=System.currentTimeMillis()+5000;player.sendActionBar(Component.text(switch(action){case"hit"->"Drawing a card…";case"stand"->"Dealer is playing…";default->"Double down: one final card, then you automatically stand.";},NamedTextColor.GRAY));}

    private boolean request(Player player,String action,JsonObject extra){if(plugin.cobbleSocketClient==null||!plugin.cobbleSocketClient.isApproved()){player.sendMessage(Component.text("CobbleBet is reconnecting. Try again shortly.",NamedTextColor.RED));return false;}JsonObject json=extra==null?new JsonObject():extra;json.addProperty("type","blackjackAction");json.addProperty("action",action);json.addProperty("playerUUID",player.getUniqueId().toString());json.addProperty("playerName",player.getName());plugin.cobbleSocketClient.send(json.toString());return true;}

    public void accept(JsonObject message){
        if(!message.has("playerUUID")||!message.has("event"))return;
        UUID uuid;try{uuid=UUID.fromString(message.get("playerUUID").getAsString());}catch(RuntimeException e){return;}
        String event=message.get("event").getAsString();
        JsonObject data=message.has("data")&&message.get("data").isJsonObject()?message.getAsJsonObject("data"):new JsonObject();
        Bukkit.getScheduler().runTask(plugin,()->{
            Player player=Bukkit.getPlayer(uuid);if(player==null)return;
            State state=states.computeIfAbsent(uuid,key->new State());
            switch(event){
                case"error"->{state.nextActionAt=0;state.awaitingStart=false;player.sendMessage(Component.text(data.has("message")?data.get("message").getAsString():"Blackjack action failed.",NamedTextColor.RED));if(!state.started)cancelPhysical(uuid);}
                case"balance-update"->{if(data.has("balance"))state.balance=data.get("balance").getAsDouble();}
                case"blackjack-ready"->{if(data.has("balance"))state.balance=data.get("balance").getAsDouble();}
                case"game-state-update"->{state.nextActionAt=0;readState(state,data);state.started=data.has("started")&&data.get("started").getAsBoolean();if(!state.started&&System.currentTimeMillis()<state.settledUntil)return;showState(player,state);}
                case"game-over"->{state.nextActionAt=0;readState(state,data);state.started=false;state.awaitingStart=false;boolean won=data.has("won")&&data.get("won").getAsBoolean(),push=data.has("push")&&data.get("push").getAsBoolean();state.winnings=data.has("winnings")?data.get("winnings").getAsDouble():0;state.outcome=push?"push":won?"win":"loss";state.result=push?"PUSH — STAKE RETURNED":won?"YOU WIN — "+MONEY.format(state.winnings):"YOU LOSE — DEALER WINS";String table=physicalTables.remove(uuid);state.physicalResult=table!=null;state.settledUntil=System.currentTimeMillis()+3500;if(table!=null){player.closeInventory();List<Card> playerCards=List.copyOf(state.player),dealerCards=List.copyOf(state.dealer);int playerTotal=state.playerTotal,dealerTotal=state.dealerTotal;String result=state.result;Bukkit.getScheduler().runTaskLater(plugin,()->{plugin.blackjackTableManager.finish(table,uuid,playerCards,dealerCards,playerTotal,dealerTotal,result);if(player.isOnline())MenuTheme.sound(plugin,player,won?Sound.BLOCK_AMETHYST_BLOCK_CHIME:push?Sound.ITEM_BOOK_PAGE_TURN:Sound.BLOCK_NOTE_BLOCK_BASS,.74f,won?1.25f:.8f);},MenuTheme.reducedMotion(plugin)?1L:16L);}else{renderTable(player,state);MenuTheme.sound(plugin,player,won?Sound.BLOCK_AMETHYST_BLOCK_CHIME:push?Sound.ITEM_BOOK_PAGE_TURN:Sound.BLOCK_NOTE_BLOCK_BASS,.74f,won?1.25f:.8f);}}
                default->{}
            }
        });
    }

    private void readState(State state,JsonObject data){state.player=cards(data.getAsJsonArray("playerHand"));state.dealer=cards(data.getAsJsonArray("dealerHand"));state.playerTotal=data.has("playerTotal")?data.get("playerTotal").getAsInt():total(state.player);state.dealerTotal=data.has("dealerTotal")?data.get("dealerTotal").getAsInt():total(state.dealer);}
    private void showState(Player player,State state){state.awaitingStart=false;String table=physicalTables.get(player.getUniqueId());if(table!=null){player.closeInventory();plugin.blackjackTableManager.update(table,player.getUniqueId(),state.player,state.dealer,state.playerTotal,state.dealerTotal,state.started,state.result);}else renderTable(player,state);}

    private void renderTable(Player player, State state) {
        Inventory current = player.getOpenInventory().getTopInventory();
        boolean existing = current.getHolder() instanceof MenuHolder menu && menu.kind == Kind.TABLE;
        Inventory inv = current;
        if (!existing) {
            MenuHolder holder = new MenuHolder(Kind.TABLE);
            inv = Bukkit.createInventory(holder, 54, MenuTheme.title("Blackjack · Table"));
            holder.inventory = inv;
            fill(inv, Material.GREEN_STAINED_GLASS_PANE);
        }
        String dealerValue = state.started ? "?" : String.valueOf(state.dealerTotal);
        inv.setItem(8, item(Material.GOLD_NUGGET, "Wallet " + MONEY.format(state.balance), NamedTextColor.GOLD));
        inv.setItem(4, item(Material.CLOCK, "Dealer · " + dealerValue, NamedTextColor.GOLD,
                state.started ? "The second card is face down." : "Final total: " + state.dealerTotal));
        int[] dealerSlots = {10,11,12,13,14,15,16};
        int[] playerSlots = {37,38,39,40,41,42,43};
        for (int slot : dealerSlots) inv.setItem(slot, null);
        for (int slot : playerSlots) inv.setItem(slot, null);
        putCards(inv, state.dealer, dealerSlots, state.started);
        putCards(inv, state.player, playerSlots, false);
        boolean win = "win".equals(state.outcome), push = "push".equals(state.outcome);
        Material marker = state.started ? Material.GOLD_NUGGET : win ? Material.EMERALD : push ? Material.GOLD_INGOT : Material.PAPER;
        NamedTextColor color = state.started || push ? NamedTextColor.GOLD : win ? NamedTextColor.GREEN : NamedTextColor.GRAY;
        inv.setItem(22, item(marker, state.result == null ? "Choose your move" : state.result, color,
                "Stake: " + MONEY.format(state.stake),
                state.winnings > 0 ? "Returned: " + MONEY.format(state.winnings) : "Your total: " + state.playerTotal));
        inv.setItem(31, item(Material.PLAYER_HEAD, player.getName() + " · " + state.playerTotal, NamedTextColor.AQUA));
        inv.setItem(47, state.started ? item(Material.IRON_SWORD, "Hit", NamedTextColor.YELLOW, "Draw one card.") : null);
        inv.setItem(49, state.started ? item(Material.SHIELD, "Stand", NamedTextColor.AQUA, "Keep your hand.")
                : item(Material.EMERALD, "Play another hand", NamedTextColor.GREEN, "Choose your next stake."));
        inv.setItem(51, state.started ? item(Material.DIAMOND, "Double", NamedTextColor.LIGHT_PURPLE, "Double the stake, draw once, and stand.") : null);
        if (!existing) player.openInventory(inv);
        if (!state.started && state.outcome != null && state.dealer.size() > 1 && !MenuTheme.reducedMotion(plugin)) {
            Inventory view = inv;
            var hidden = view.getItem(11);
            view.setItem(11, item(Material.GRAY_DYE, "Revealing dealer card", NamedTextColor.GRAY));
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.getOpenInventory().getTopInventory() == view) {
                    view.setItem(11, hidden);
                    MenuTheme.sound(plugin, player, Sound.ITEM_BOOK_PAGE_TURN, .52f, 1.2f);
                }
            }, 7L);
        }
    }
    private void putCards(Inventory inv,List<Card> cards,int[] slots,boolean hideDealer){for(int i=0;i<cards.size()&&i<slots.length;i++){if(hideDealer&&i==1)inv.setItem(slots[i],item(Material.GRAY_DYE,"Face-down card",NamedTextColor.GRAY));else{Card card=cards.get(i);boolean red=card.suit.equals("♥")||card.suit.equals("♦");inv.setItem(slots[i],item(red?Material.MAP:Material.PAPER,card.rank+" "+card.suit,red?NamedTextColor.RED:NamedTextColor.WHITE));}}}
    private List<Card> cards(JsonArray array){List<Card> cards=new ArrayList<>();if(array!=null)for(JsonElement el:array)try{JsonObject card=el.getAsJsonObject();cards.add(new Card(card.get("rank").getAsString(),card.get("suit").getAsString()));}catch(RuntimeException ignored){}return cards;}
    private int total(List<Card> cards){int value=0,aces=0;for(Card card:cards){if(card.rank.equals("A")){value+=11;aces++;}else if(List.of("J","Q","K").contains(card.rank))value+=10;else try{value+=Integer.parseInt(card.rank);}catch(NumberFormatException ignored){}}while(value>21&&aces-->0)value-=10;return value;}

    @EventHandler public void click(InventoryClickEvent event){if(!(event.getWhoClicked() instanceof Player player)||!(event.getView().getTopInventory().getHolder() instanceof MenuHolder holder))return;event.setCancelled(true);if(event.getClickedInventory()!=event.getView().getTopInventory())return;int slot=event.getRawSlot();Bukkit.getScheduler().runTask(plugin,()->{if(player.getOpenInventory().getTopInventory()!=event.getInventory())return;if(holder.kind==Kind.BET){if(slot>=10&&slot<=14){double[] amounts={10,50,100,500,1000};start(player,String.valueOf(amounts[slot-10]));}else if(slot==16)custom(player);else if(slot==22)player.closeInventory();}else{State state=states.get(player.getUniqueId());if(state!=null&&state.started){if(slot==47)action(player,"hit");else if(slot==49)action(player,"stand");else if(slot==51)action(player,"double");}else if(slot==49)openBetMenu(player);}});}
    @EventHandler public void close(InventoryCloseEvent event){if(!(event.getPlayer() instanceof Player player)||!(event.getInventory().getHolder() instanceof MenuHolder holder)||holder.kind!=Kind.BET)return;Bukkit.getScheduler().runTask(plugin,()->{State state=states.get(player.getUniqueId());if(state!=null&&(state.started||state.awaitingStart))return;cancelPhysical(player.getUniqueId());});}
    private void custom(Player player){State state=states.computeIfAbsent(player.getUniqueId(),key->new State());state.awaitingStart=true;player.closeInventory();player.sendMessage(Component.text("Type your Blackjack bet in chat, or type cancel.",NamedTextColor.AQUA));new ConversationFactory(plugin).withLocalEcho(false).withTimeout(30).addConversationAbandonedListener(event->{if(!event.gracefulExit()){state.awaitingStart=false;Bukkit.getScheduler().runTask(plugin,()->cancelPhysical(player.getUniqueId()));}}).withFirstPrompt(new StringPrompt(){@Override public @NotNull String getPromptText(@NotNull ConversationContext context){return"";}@Override public Prompt acceptInput(@NotNull ConversationContext context,String input){state.awaitingStart=false;if(!input.equalsIgnoreCase("cancel"))Bukkit.getScheduler().runTask(plugin,()->start(player,input));else Bukkit.getScheduler().runTask(plugin,()->cancelPhysical(player.getUniqueId()));return END_OF_CONVERSATION;}}).buildConversation(player).begin();}
    private void cancelPhysical(UUID player){String table=physicalTables.remove(player);if(plugin.gamblingIndicatorManager!=null)plugin.gamblingIndicatorManager.cancelPhysicalReveal(player);if(table!=null)plugin.blackjackTableManager.cancel(table,player);}
    private void fill(Inventory inventory, Material accent) { MenuTheme.gameFrame(inventory, accent); }
    private ItemStack item(Material material, String name, NamedTextColor color, String... lore) { return MenuTheme.item(material, name, color, lore); }
    public record Card(String rank,String suit){} private static final class State{List<Card>player=List.of(),dealer=List.of();int playerTotal,dealerTotal;boolean started,awaitingStart,physicalResult;long settledUntil,nextActionAt;double balance,winnings,stake;String result,outcome;}
    private enum Kind{BET,TABLE} private static final class MenuHolder implements InventoryHolder{final Kind kind;Inventory inventory;MenuHolder(Kind kind){this.kind=kind;}@Override public @NotNull Inventory getInventory(){return inventory;}}
}
