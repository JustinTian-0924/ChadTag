package basementhost.randomchad.model;

// Missing limits are unlimited. Percentage limits also include flat and base-percentage contributions.
public record AttributeLimit(double maxIncrease, double maxIncreasePercent, double maxDecrease, double maxDecreasePercent) {
    public AttributeLimit {
        for (double value : new double[]{maxIncrease, maxIncreasePercent, maxDecrease, maxDecreasePercent}) {
            if (Double.isNaN(value) || value < 0) {
                throw new IllegalArgumentException("Attribute limits must be non-negative.");
            }
        }
    }

    public static AttributeLimit unlimited() {
        return new AttributeLimit(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY);
    }

    public static AttributeLimit movementDefault() {
        return new AttributeLimit(Double.POSITIVE_INFINITY, 20, Double.POSITIVE_INFINITY, 100);
    }
}
