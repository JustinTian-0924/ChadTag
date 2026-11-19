package basementhost.randomchad.model;

public enum AttributeRefreshTrigger {
    EQUIPMENT("equipment"), POTION("potion"), SPRINT("sprint"), GAME_MODE("game-mode"), WORLD_CHANGE("world-change");

    private final String key;

    AttributeRefreshTrigger(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }
}
