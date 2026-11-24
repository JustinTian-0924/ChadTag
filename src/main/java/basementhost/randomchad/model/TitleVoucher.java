package basementhost.randomchad.model;

import java.util.UUID;

// A zero duration grants a permanent title. The duration of a timed voucher starts at redemption.
public record TitleVoucher(UUID id, String tagId, long durationMillis, UUID reservedBy, boolean redeemed) {
    public TitleVoucher {
        if (id == null || !TagDefinition.isValidId(tagId) || durationMillis < 0 || (redeemed && reservedBy == null)) {
            throw new IllegalArgumentException("Invalid title voucher record.");
        }
    }

    public TitleVoucher reserve(UUID playerId) {
        return new TitleVoucher(id, tagId, durationMillis, playerId, false);
    }

    public TitleVoucher complete() {
        return new TitleVoucher(id, tagId, durationMillis, reservedBy, true);
    }
}
