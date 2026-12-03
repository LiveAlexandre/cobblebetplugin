package me.cobbleBet.commands;

import me.cobbleBet.Main;
import me.cobbleBet.economy.EconomyManager;
import me.cobbleBet.players.PlayerWallet;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.*;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import com.google.gson.JsonObject;

public class WalletCommand implements CommandExecutor, TabCompleter {

    private final MiniMessage mm = MiniMessage.miniMessage();

    private EconomyManager eco() {
        return Main.getInstance().getEconomyManager();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {

        if (!(sender instanceof Player player)) {
            sender.sendMessage("Players only.");
            return true;
        }

        if (args.length == 0) {
            Main.getInstance().menuController.openWallet(player);
            return true;
        }

        switch (args[0].toLowerCase()) {

            case "help" -> sendHelp(player);
            case "history" -> Main.getInstance().walletReceipts.open(player);
            case "balance", "bal" -> sendBalance(player);
            case "withdraw" -> handleWithdraw(player, args);
            case "deposit" -> handleDeposit(player, args);
            case "link" -> requestLinkCode(player);
            case "set" -> handleSet(player, args);

            default -> player.sendMessage(error("Unknown subcommand. Use /wallet help"));
        }

        return true;
    }

    private void requestLinkCode(Player player) {
        Main plugin = Main.getInstance();
        if (plugin.cobbleSocketClient == null || !plugin.cobbleSocketClient.isApproved()) {
            player.sendMessage(error("CobbleBet is reconnecting. Try again in a moment."));
            return;
        }
        Long pendingUntil = plugin.pendingAccountLinkRequests.get(player.getUniqueId());
        if (pendingUntil != null && pendingUntil > System.currentTimeMillis()) {
            player.sendMessage(mm.deserialize("<gray>Your link code is already being requested…</gray>"));
            return;
        }
        JsonObject request = new JsonObject();
        request.addProperty("type", "requestAccountLinkCode");
        request.addProperty("playerUUID", player.getUniqueId().toString());
        request.addProperty("playerName", player.getName());
        long deadline = System.currentTimeMillis() + 8_000;
        plugin.pendingAccountLinkRequests.put(player.getUniqueId(), deadline);
        try {
            plugin.cobbleSocketClient.send(request.toString());
            player.sendMessage(mm.deserialize("<gray>Creating your secure account link code…</gray>"));
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!plugin.pendingAccountLinkRequests.remove(player.getUniqueId(), deadline)) return;
                plugin.getLogger().warning("The CobbleBet account-link service did not answer /wallet link for " + player.getName() + ". Ensure the website backend is running the matching release.");
                if (player.isOnline()) player.sendMessage(error("Account linking is temporarily unavailable. Please try again later."));
            }, 20L * 8);
        } catch (RuntimeException error) {
            plugin.pendingAccountLinkRequests.remove(player.getUniqueId(), deadline);
            player.sendMessage(error("The link request could not be sent. Try again in a moment."));
        }
    }

    // =========================
    // BALANCE
    // =========================
    private void sendBalance(Player player) {

        PlayerWallet wallet = Main.getWallet(player.getUniqueId());

        StringBuilder sb = new StringBuilder();
        sb.append("<gradient:#00ffcc:#0066ff><bold>Wallet</bold></gradient>\n");

        // =========================
        // ITEM BALANCES
        // =========================
        for (Map.Entry<Material, Double> entry : wallet.getItemBalances().entrySet()) {

            Material mat = entry.getKey();
            double amount = entry.getValue();

            if (amount <= 0) continue;

            boolean isActive =
                    Main.economyType.equalsIgnoreCase("item")
                            && mat == Main.economyItem;

            if (isActive) {
                sb.append("<yellow>")
                        .append(mat.name())
                        .append(": ")
                        .append(amount)
                        .append("</yellow>\n");
            } else {
                sb.append("<gray>")
                        .append(mat.name())
                        .append(": ")
                        .append(amount)
                        .append("</gray>\n");
            }
        }

        // =========================
        // VAULT BALANCE
        // =========================
        double vault = wallet.getVaultBalance();

        if (Main.economyType.equalsIgnoreCase("vault")) {
            sb.append("<yellow>" + Main.vaultCurrencyName + ": ")
                    .append(vault)
                    .append("</yellow>\n");
        } else {
            sb.append("<gray>" + Main.vaultCurrencyName + ": ")
                    .append(vault)
                    .append("</gray>\n");
        }

        player.sendMessage(mm.deserialize(sb.toString()));
    }

    // =========================
    // WITHDRAW
    // =========================
    private void handleWithdraw(Player player, String[] args) {

        if (args.length < 2) {
            player.sendMessage(error("Usage: /wallet withdraw <amount>"));
            return;
        }

        if (args[1].equalsIgnoreCase("all")) {
            if (!eco().withdrawAll(player)) player.sendMessage(error("Your CobbleBet wallet is empty."));
            else player.sendMessage(success("Withdrew your full wallet balance."));
            return;
        }
        double amount = parseAmount(player, args[1]); if (amount <= 0) return;

        if (!eco().withdraw(player, amount)) {

            player.sendMessage(error(
                    Main.economyType.equalsIgnoreCase("item")
                            ? "Not enough items or inventory issue."
                            : "Not enough balance."
            ));
            return;
        }

        player.sendMessage(success("Withdrawn " + amount));
    }

    // =========================
    // DEPOSIT
    // =========================
    private void handleDeposit(Player player, String[] args) {

        if (args.length < 2) {
            player.sendMessage(error("Usage: /wallet deposit <amount>"));
            return;
        }

        if (args[1].equalsIgnoreCase("all")) {
            if (!eco().depositAll(player)) player.sendMessage(error("There are no available funds to deposit, or your wallet is full."));
            else player.sendMessage(success("Deposited all available funds."));
            return;
        }
        double amount = parseAmount(player, args[1]); if (amount <= 0) return;
        if(eco().getBalance(player) + amount > Main.maximumBalance) {
            player.sendMessage(error(
                    "The server's max Wallet balance is: " + Main.maximumBalance
            ));
            return;
        }

        if (!eco().deposit(player, amount)) {

            player.sendMessage(error(
                    Main.economyType.equalsIgnoreCase("item")
                            ? "You don't have enough items."
                            : "Deposit failed."
            ));
            return;
        }

        player.sendMessage(success("Deposited " + amount));
    }

    // =========================
    // SET (ADMIN)
    // =========================
    private void handleSet(Player player, String[] args) {

        if (Main.isPermissionRequired("walletAdmin") && !player.hasPermission("cobblebet.wallet.admin")) {
            player.sendMessage(error("No permission."));
            return;
        }

        if (args.length < 3) {
            player.sendMessage(error("Usage: /wallet set <player> <amount>"));
            return;
        }

        Player target = Bukkit.getPlayer(args[1]);

        if (target == null) {
            player.sendMessage(error("Player not found."));
            return;
        }

        double amount = parseAmount(player, args[2]);
        if (amount < 0) return;

        eco().setBalance(target, amount);

        player.sendMessage(success("Set " + target.getName() + "'s balance to " + amount));
        target.sendMessage(success("Your balance has been set to " + amount));
    }

    // =========================
    // HELP
    // =========================
    private void sendHelp(Player player) {

        String help = "<gradient:#00ffcc:#0066ff><bold>Wallet Help</bold></gradient>\n"
                + "<gray>/wallet</gray> Open your wallet\n"
                + "<gray>/wallet deposit <amount|all></gray>\n"
                + "<gray>/wallet withdraw <amount|all></gray>\n"
                + "<gray>/wallet link</gray> <dark_gray>Link this server to your CobbleBet account</dark_gray>";
        if (!Main.isPermissionRequired("walletAdmin") || player.hasPermission("cobblebet.wallet.admin"))
            help += "\n<gray>/wallet set <player> <amount></gray> <red>(Admin)</red>";
        player.sendMessage(mm.deserialize(help));
    }

    // =========================
    // UTILS
    // =========================
    private double parseAmount(Player player, String input) {

        try {
            double amount = Double.parseDouble(input);

            if (amount <= 0) {
                player.sendMessage(error("Amount must be positive."));
                return -1;
            }

            return amount;

        } catch (NumberFormatException e) {
            player.sendMessage(error("Invalid number."));
            return -1;
        }
    }

    private Component error(String msg) {
        return mm.deserialize(
                "<gradient:#ff4d4d:#cc0000><bold>Error</bold></gradient> <gray>" + msg
        );
    }

    private Component success(String msg) {
        return mm.deserialize(
                "<gradient:#00ff88:#00ccff><bold>Success</bold></gradient> <gray>" + msg
        );
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {

        if (args.length == 1) {
            List<String> options = new ArrayList<>(List.of("balance", "deposit", "withdraw", "history", "link", "help"));
            if (!Main.isPermissionRequired("walletAdmin") || sender.hasPermission("cobblebet.wallet.admin")) options.add("set");
            return options;
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("set")) {

            List<String> names = new ArrayList<>();

            for (Player p : Bukkit.getOnlinePlayers()) {
                names.add(p.getName());
            }

            return names;
        }

        if (args.length == 2 && (args[0].equalsIgnoreCase("deposit") || args[0].equalsIgnoreCase("withdraw"))) return List.of("all", "16", "32", "64");

        return List.of();
    }
}
