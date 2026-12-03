package me.cobbleBet.gui;

import me.cobbleBet.Main;
import java.util.Locale;

public final class WagerPreview {
    private WagerPreview() {}

    public static String money(double amount) {
        return String.format(Locale.US, "%,.1f", amount);
    }

    public static double factor(Main plugin, String game) {
        double edge = plugin.getConfig().getDouble("websiteCustomization.gameRules." + game + ".percent");
        return Double.isFinite(edge) ? 1 - Math.min(50, Math.max(0, edge)) / 100 : 1;
    }

    public static double payout(double amount) {
        return Math.floor((amount + 1e-9) * 10) / 10;
    }

    public static double[] plinko(String risk, int rows, double factor) {
        double[] profile = switch (risk) {
            case "low" -> new double[]{.65, 3, 2.4};
            case "high" -> new double[]{.03, 50, 4.2};
            default -> new double[]{.15, 12, 3.2};
        };
        double[] multipliers = new double[rows + 1];
        double expected = 0, probability = Math.scalb(1, -rows);
        for (int slot = 0; slot <= rows; slot++) {
            double distance = Math.abs(slot - rows / 2.0) / (rows / 2.0);
            multipliers[slot] = profile[0] + (profile[1] - profile[0]) * Math.pow(distance, profile[2]);
            expected += multipliers[slot] * probability;
            probability *= (rows - slot) / (double) (slot + 1);
        }
        for (int slot = 0; slot <= rows; slot++) multipliers[slot] *= factor / expected;
        return multipliers;
    }

    public static String[] lines(Main plugin, String game, double stake, int option, String risk, int balls, String selection) {
        double factor = factor(plugin, game);
        String total = "Total at risk: " + money(stake * balls);
        return switch (game) {
            case "coinflip" -> new String[]{total, "50% chance · winner receives " + money(payout(stake * 2 * factor))};
            case "roulette" -> {
                boolean color = selection.equals("red") || selection.equals("black");
                yield new String[]{total, (color ? "18 / 37 pockets" : "1 / 37 pockets") + " · returns "
                        + money(payout(stake * (color ? 37.0 / 18 : 37) * factor))};
            }
            case "mines" -> new String[]{total, "First tile: " + (25 - option) + " / 25 safe",
                    "Cash out after one safe tile: " + money(payout(stake * 25 / (25 - option) * factor))};
            case "blackjack" -> new String[]{total, "Win returns " + money(payout(stake * 2 * factor)) + " · tie returns the stake",
                    "Double adds another " + money(stake) + " to the wager"};
            case "plinko" -> {
                double[] slots = plinko(risk, option, factor);
                yield new String[]{total, "Per ball: " + money(payout(stake * slots[option / 2])) + "–"
                        + money(payout(stake * slots[0])), "Edge pocket odds per side: 1 in " + (1 << option)};
            }
            default -> new String[]{total};
        };
    }
}
