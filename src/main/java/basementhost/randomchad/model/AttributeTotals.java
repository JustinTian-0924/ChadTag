package basementhost.randomchad.model;

public record AttributeTotals(double flat, double basePercent, double totalPercent) {
    public static AttributeTotals empty() {
        return new AttributeTotals(0, 0, 0);
    }

    public AttributeTotals plus(BonusMode mode, double value) {
        return switch (mode) {
            case FLAT -> new AttributeTotals(flat + value, basePercent, totalPercent);
            case BASE_PERCENT -> new AttributeTotals(flat, basePercent + value, totalPercent);
            case TOTAL_PERCENT -> new AttributeTotals(flat, basePercent, totalPercent + value);
        };
    }
}
