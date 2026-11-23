package basementhost.randomchad.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

// Both maps keep catalog order so filters can preserve it.
public record TagCatalog(Map<String, TagCategory> categories, Map<String, TagDefinition> definitions) {
    public TagCatalog {
        categories = Collections.unmodifiableMap(new LinkedHashMap<>(categories));
        definitions = Collections.unmodifiableMap(new LinkedHashMap<>(definitions));
    }
}
