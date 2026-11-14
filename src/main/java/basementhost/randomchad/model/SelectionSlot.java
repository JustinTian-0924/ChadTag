package basementhost.randomchad.model;

import java.util.Locale;

public enum SelectionSlot {
    PREFIX_DISPLAY(TagPosition.PREFIX, false),
    PREFIX_ATTRIBUTES(TagPosition.PREFIX, true),
    SUFFIX_DISPLAY(TagPosition.SUFFIX, false),
    SUFFIX_ATTRIBUTES(TagPosition.SUFFIX, true);

    private final TagPosition position;
    private final boolean attributes;

    SelectionSlot(TagPosition position, boolean attributes) {
        this.position = position;
        this.attributes = attributes;
    }

    public TagPosition position() {
        return position;
    }

    public boolean isAttributes() {
        return attributes;
    }

    public boolean matches(TagPosition position, SelectionMode mode) {
        return this.position == position && (attributes ? mode.includesAttributes() : mode.includesDisplay());
    }

    public String key() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
