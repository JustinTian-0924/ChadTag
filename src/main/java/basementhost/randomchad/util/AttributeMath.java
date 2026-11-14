package basementhost.randomchad.util;

import basementhost.randomchad.model.AttributeLimit;
import basementhost.randomchad.model.AttributeTotals;

// Pure arithmetic, independent of Bukkit, so the build can verify the gameplay rules offline.
public final class AttributeMath {
    private AttributeMath() {
    }

    public static Calculation calculate(double base, double reference, AttributeTotals totals, AttributeLimit limit) {
        double requested = totals.flat() + base * (totals.basePercent() / 100)
                + reference * (totals.totalPercent() / 100);
        if (!Double.isFinite(base) || !Double.isFinite(reference) || !Double.isFinite(requested)) {
            throw new IllegalArgumentException("Non-finite attribute calculation.");
        }
        double upper = Math.min(limit.maxIncrease(), percentCap(reference, limit.maxIncreasePercent()));
        double lower = Math.min(limit.maxDecrease(), percentCap(reference, limit.maxDecreasePercent()));
        return new Calculation(requested, Math.max(-lower, Math.min(upper, requested)));
    }

    private static double percentCap(double reference, double percent) {
        return Double.isInfinite(percent) ? Double.POSITIVE_INFINITY : Math.abs(reference) * (percent / 100);
    }

    // Vanilla processes additions, then additive percentages, then multiplicative modifiers.
    // Solving for our own addition gives a final delta after the external equipment/potion modifiers.
    public static double nativeAddition(double base, double additions, double scalarSum,
                                        double totalMultiplier, double target) {
        double scale = (1 + scalarSum) * totalMultiplier;
        double raw = (base + additions) * scale;
        if (!Double.isFinite(scale) || Math.abs(scale) < 1.0e-12 || !Double.isFinite(raw)) {
            throw new IllegalArgumentException("External attribute multipliers cannot be inverted.");
        }
        double addition = (target - raw) / scale;
        if (!Double.isFinite(addition)) {
            throw new IllegalArgumentException("Non-finite native attribute modifier.");
        }
        return addition;
    }

    public static boolean close(double first, double second) {
        return Double.isFinite(first) && Double.isFinite(second)
                && Math.abs(first - second) <= 1.0e-9 * Math.max(1, Math.max(Math.abs(first), Math.abs(second)));
    }

    public record Calculation(double requested, double allowed) {
    }
}
