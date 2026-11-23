package basementhost.randomchad.gui;

import basementhost.randomchad.model.TagPosition;

// A null category shows all titles. An empty ID shows uncategorized titles.
public record CatalogView(TagPosition position, MenuFilter filter, CatalogSort sort, String categoryId, int page) {
    public static CatalogView initial(TagPosition position) {
        return new CatalogView(position, MenuFilter.ALL, CatalogSort.STATUS, null, 0);
    }

    public boolean includesCategory(String category) {
        return categoryId == null || categoryId.equals(category);
    }

    public CatalogView withPage(int page) {
        return new CatalogView(position, filter, sort, categoryId, page);
    }

    public CatalogView withNextFilter() {
        return new CatalogView(position, filter.next(), sort, categoryId, 0);
    }

    public CatalogView withCategory(String categoryId) {
        return new CatalogView(position, filter, sort, categoryId, 0);
    }

    public CatalogView withNextSort() {
        return new CatalogView(position, filter, sort.next(), categoryId, 0);
    }

    public CatalogView withPosition(TagPosition position) {
        return new CatalogView(position, filter, sort, null, 0);
    }
}
