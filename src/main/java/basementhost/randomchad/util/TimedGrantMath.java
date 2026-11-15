package basementhost.randomchad.util;

import java.util.regex.Pattern;

// Real-time deadlines use epoch milliseconds, independent of online time and server ticks.
public final class TimedGrantMath {
    private static final Pattern DURATION = Pattern.compile("(?i)(?:(\\d+)w)?(?:(\\d+)d)?(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s)?");
    private static final long[] UNIT_MILLIS = {604_800_000L, 86_400_000L, 3_600_000L, 60_000L, 1_000L};

    private TimedGrantMath() {
    }

    public static long parseDuration(String input) {
        if (input == null || input.isEmpty()) {
            throw new IllegalArgumentException("Missing duration.");
        }
        var match = DURATION.matcher(input);
        if (!match.matches()) {
            throw new IllegalArgumentException("Use a duration such as 7d, 2h30m or 30s.");
        }
        try {
            long result = 0;
            for (int index = 0; index < UNIT_MILLIS.length; index++) {
                String number = match.group(index + 1);
                if (number != null) {
                    result = Math.addExact(result, Math.multiplyExact(Long.parseLong(number), UNIT_MILLIS[index]));
                }
            }
            if (result <= 0) {
                throw new IllegalArgumentException("Duration must be positive.");
            }
            return result;
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("Duration is too large.", exception);
        }
    }

    public static boolean active(Long expiresAt, long now) {
        return expiresAt != null && expiresAt > now;
    }

    public static long deadline(Long existing, long now, long duration, boolean reset) {
        if (now < 0 || duration <= 0) {
            throw new IllegalArgumentException("Invalid grant time or duration.");
        }
        long base = reset || existing == null ? now : Math.max(now, existing);
        try {
            return Math.addExact(base, duration);
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("Deadline is too large.", exception);
        }
    }

    public static long remainingSeconds(Long expiresAt, long now) {
        if (!active(expiresAt, now)) {
            return 0;
        }
        long remaining = Math.subtractExact(expiresAt, now);
        return remaining / 1_000 + (remaining % 1_000 == 0 ? 0 : 1);
    }
}
