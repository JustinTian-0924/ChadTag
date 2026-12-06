package basementhost.randomchad.command;

import basementhost.randomchad.ChadTag;
import basementhost.randomchad.lang.LanguageManager;
import basementhost.randomchad.manager.PlayerTagManager;
import basementhost.randomchad.model.AttributeBonus;
import basementhost.randomchad.model.AttributeReport;
import basementhost.randomchad.model.PlayerTagData;
import basementhost.randomchad.model.SelectionMode;
import basementhost.randomchad.model.SelectionSlot;
import basementhost.randomchad.model.TagDefinition;
import basementhost.randomchad.model.TagPosition;
import basementhost.randomchad.storage.MariaDbConfigStore.SyncResult;
import basementhost.randomchad.util.TimedGrantMath;
import basementhost.randomchad.util.TimedTagText;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

public final class ChadTagCommand implements CommandExecutor, TabCompleter {
    private static final String ADMIN = "chadtag.admin";
    private static final int PAGE_SIZE = 8;
    private final ChadTag plugin;

    public ChadTagCommand(ChadTag plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("chadtag.use")) {
            send(sender, "command.no-permission");
            return true;
        }
        try {
            if (args.length == 0) {
                if (sender instanceof Player player) {
                    plugin.getGuiManager().openHome(player);
                    return true;
                }
                send(sender, "command.info", Map.of("version", plugin.getPluginMeta().getVersion(),
                        "count", Integer.toString(plugin.getTagManager().all().size())));
                send(sender, "command.usage");
                return true;
            }
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "help" -> help(sender, args);
                case "gui" -> gui(sender, args);
                case "colors" -> {
                    arity(args, 1, 1);
                    plugin.getGuiManager().openNameColors(player(sender));
                }
                case "chatcolors" -> {
                    arity(args, 1, 1);
                    plugin.getGuiManager().openChatColors(player(sender));
                }
                case "list" -> list(sender, args);
                case "view" -> view(sender, args);
                case "status" -> status(sender, args);
                case "attributes" -> attributes(sender, args);
                case "equip" -> equip(sender, args);
                case "clear" -> clear(sender, args);
                case "grant" -> grant(sender, args);
                case "granttemp" -> grantTemporary(sender, args);
                case "revoke" -> revoke(sender, args);
                case "revoketemp" -> revokeTemporary(sender, args);
                case "voucher" -> voucher(sender, args);
                case "config" -> configSync(sender, args);
                case "reload" -> reload(sender, args);
                default -> send(sender, "command.usage");
            }
        } catch (CommandProblem exception) {
            send(sender, exception.key, exception.values);
        } catch (IOException exception) {
            commandFailure(sender, exception);
        }
        return true;
    }

    private void help(CommandSender sender, String[] args) {
        arity(args, 1, 1);
        for (String key : List.of("gui", "colors", "chatcolors", "browse", "select", "clear", "status", "attributes")) {
            send(sender, "command.help." + key);
        }
        if (sender.hasPermission(ADMIN)) {
            send(sender, "command.help.admin");
            send(sender, "command.help.temporary");
            send(sender, "voucher.usage");
            send(sender, "config-sync.usage");
        }
    }

    private void gui(CommandSender sender, String[] args) throws IOException {
        arity(args, 1, 2);
        Player player = player(sender);
        if (args.length == 1) {
            plugin.getGuiManager().openHome(player);
        } else {
            plugin.getGuiManager().openCatalog(player, position(args[1]));
        }
    }

    private void list(CommandSender sender, String[] args) throws IOException {
        arity(args, 1, 3);
        Player player = player(sender);
        TagPosition position = args.length >= 2 && !args[1].equalsIgnoreCase("all") ? position(args[1]) : null;
        int page = 1;
        if (args.length == 3) {
            try {
                page = Integer.parseInt(args[2]);
            } catch (NumberFormatException exception) {
                throw problem("command.page-invalid");
            }
        }
        List<TagDefinition> tags = plugin.getTagManager().all().stream()
                .filter(tag -> tag.enabled() && (position == null || tag.position() == position)).toList();
        int pages = Math.max(1, (tags.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page < 1 || page > pages) {
            throw problem("command.page-invalid");
        }
        PlayerTagData data = players().reconcile(player);
        send(sender, "command.list-header", Map.of("page", Integer.toString(page), "pages", Integer.toString(pages)));
        if (tags.isEmpty()) {
            send(sender, "command.list-empty");
        }
        for (TagDefinition tag : tags.subList((page - 1) * PAGE_SIZE, Math.min(page * PAGE_SIZE, tags.size()))) {
            sender.sendMessage(lang().getMessage("command.list-entry", Map.of("id", tag.id(), "name", tag.name()),
                    Map.of("position", localized("common.position." + tag.position().key()),
                            "state", localized("common.unlock." + players().unlockSource(player, tag, data)))));
        }
    }

    private void view(CommandSender sender, String[] args) throws IOException {
        arity(args, 2, 2);
        TagDefinition tag = tag(args[1]);
        sender.sendMessage(lang().getMessage("command.view-header", Map.of("id", tag.id(), "name", tag.name()),
                Map.of("display", lang().render(tag.display()), "position", localized("common.position." + tag.position().key()))));
        var category = plugin.getTagManager().category(tag.category());
        sender.sendMessage(lang().getMessage("common.category.label", Map.of(), Map.of("category",
                category == null ? localized("common.category.uncategorized") : Component.text(category.name()))));
        for (String line : tag.description()) {
            sender.sendMessage(lang().render(line));
        }
        send(sender, "command.unlock-hint", Map.of("hint", tag.unlockHint()));
        if (sender instanceof Player player) {
            PlayerTagData data = players().reconcile(player);
            sender.sendMessage(lang().getMessage("command.unlock-state", Map.of(),
                    Map.of("state", localized("common.unlock." + players().unlockSource(player, tag, data)))));
            TimedTagText.details(lang(), data, tag.id()).forEach(sender::sendMessage);
        }
        for (AttributeBonus bonus : tag.attributes()) {
            sender.sendMessage(lang().getMessage("command.attribute-entry",
                    Map.of("attribute", bonus.attribute().asString(), "value", Double.toString(bonus.value())),
                    Map.of("mode", localized("common.bonus." + bonus.mode().key()))));
        }
    }

    private void status(CommandSender sender, String[] args) throws IOException {
        arity(args, 1, 2);
        if (args.length == 2) {
            admin(sender);
            withTarget(sender, args[1], target -> showStatus(sender, target));
        } else {
            showStatus(sender, player(sender));
        }
    }

    private void showStatus(CommandSender sender, OfflinePlayer target) throws IOException {
        finish(sender, players().statusData(target), data -> renderStatus(sender, target, data));
    }

    private void renderStatus(CommandSender sender, OfflinePlayer target, PlayerTagData data) {
        Player online = target.getPlayer();
        String name = target.getName() != null ? target.getName() : data.lastName();
        send(sender, "command.status-header", Map.of("player", name == null ? target.getUniqueId().toString() : name));
        for (SelectionSlot slot : SelectionSlot.values()) {
            String id = data.selections().get(slot);
            TagDefinition tag = id == null ? null : plugin.getTagManager().find(id);
            Component value = id == null ? localized("common.none")
                    : Component.text((tag == null ? id : tag.name()) + " (" + id + ")");
            sender.sendMessage(lang().getMessage("command.status-entry", Map.of(),
                    Map.of("slot", localized("common.slot." + slot.key()), "value", value)));
        }
        send(sender, "command.temporary-header");
        if (data.temporaryGrants().isEmpty()) {
            send(sender, "command.temporary-empty");
        }
        for (String id : data.temporaryGrants().keySet().stream().sorted().toList()) {
            TagDefinition tag = plugin.getTagManager().find(id);
            send(sender, "command.temporary-entry", Map.of("id", id, "name", tag == null ? id : tag.name()));
            TimedTagText.details(lang(), data, id).forEach(sender::sendMessage);
        }
        if (online == null) {
            send(sender, "command.offline-status");
            return;
        }
        Component preview = plugin.getNameColorManager().preview(online, data);
        sender.sendMessage(lang().getMessage("command.preview", Map.of(), Map.of("preview", preview)));
        send(sender, "command.attributes-hint");
    }

    private void equip(CommandSender sender, String[] args) throws IOException {
        arity(args, 3, 3);
        Player player = player(sender);
        TagDefinition tag = tag(args[1]);
        SelectionMode mode = mode(args[2]);
        finish(sender, players().equip(player, tag, mode), ignored -> {
            sender.sendMessage(lang().getMessage("command.equipped", Map.of("id", tag.id(), "name", tag.name()),
                    Map.of("mode", localized("common.mode." + mode.key()))));
            if (mode.includesAttributes()) {
                send(sender, "command.attributes-hint");
            }
        }, error -> titleChangeError(sender, error));
    }

    private void titleChangeError(CommandSender sender, Throwable error) {
        if (error instanceof IllegalArgumentException
                && ("locked".equals(error.getMessage()) || "no-attributes".equals(error.getMessage()))) {
            send(sender, "command." + error.getMessage());
        } else {
            commandFailure(sender, error);
        }
    }

    private void attributes(CommandSender sender, String[] args) throws IOException {
        arity(args, 1, 2);
        Player player;
        if (args.length == 2) {
            admin(sender);
            player = target(args[1]).getPlayer();
            if (player == null) {
                throw problem("command.attributes-online-only");
            }
        } else {
            player = player(sender);
        }
        players().reconcile(player);
        send(sender, "command.attributes-header", Map.of("player", player.getName()));
        List<AttributeReport> reports = plugin.getAttributeManager().reports(player);
        if (reports.isEmpty()) {
            send(sender, "command.attributes-empty");
        } else {
            long age = plugin.getAttributeManager().reportAgeSeconds(player);
            if (age >= 0) {
                send(sender, "common.attribute-cache-age", Map.of("seconds", Long.toString(age)));
            }
        }
        for (AttributeReport report : reports) {
            sender.sendMessage(lang().getMessage("command.attributes-result", Map.of(
                    "attribute", report.attribute().asString(), "reference", number(report.reference()),
                    "requested", number(report.requested()), "allowed", number(report.allowed()),
                    "applied", number(report.applied()), "result", number(report.result())),
                    Map.of("state", localized("common.attribute-state." + report.state().name().toLowerCase(Locale.ROOT)))));
        }
    }

    private String number(double value) {
        return String.format(Locale.ROOT, "%.6f", value);
    }

    private void clear(CommandSender sender, String[] args) throws IOException {
        arity(args, 3, 3);
        finish(sender, players().clear(player(sender), position(args[1]), mode(args[2])),
                ignored -> send(sender, "command.cleared"));
    }

    private void grant(CommandSender sender, String[] args) throws IOException {
        admin(sender);
        arity(args, 3, 3);
        TagDefinition tag = tag(args[2]);
        withTarget(sender, args[1], target -> finish(sender, players().grant(target, tag), changed ->
                send(sender, changed ? "command.granted" : "command.already-granted",
                        Map.of("player", targetLabel(target), "id", tag.id()))));
    }

    private void revoke(CommandSender sender, String[] args) throws IOException {
        admin(sender);
        arity(args, 3, 3);
        if (!TagDefinition.isValidId(args[2])) {
            throw problem("command.id-invalid");
        }
        withTarget(sender, args[1], target -> finish(sender, players().revoke(target, args[2]), changed ->
                send(sender, changed ? "command.revoked" : "command.not-granted",
                        Map.of("player", targetLabel(target), "id", args[2]))));
    }

    private void grantTemporary(CommandSender sender, String[] args) throws IOException {
        admin(sender);
        arity(args, 4, 5);
        TagDefinition tag = tag(args[2]);
        String mode = args.length == 5 ? args[4].toLowerCase(Locale.ROOT) : "extend";
        if (!List.of("extend", "reset").contains(mode)) {
            throw problem("command.renewal-invalid");
        }
        long duration;
        try {
            duration = TimedGrantMath.parseDuration(args[3]);
        } catch (IllegalArgumentException exception) {
            throw problem("command.duration-invalid");
        }
        withTarget(sender, args[1], target -> finish(sender, players().grantTemporary(target, tag, duration, mode.equals("reset")),
                expiresAt -> sender.sendMessage(lang().getMessage("command.temporary-granted", Map.of("player", targetLabel(target),
                                "id", tag.id(), "time", TimedTagText.expiresAt(expiresAt)),
                        Map.of("mode", localized("time.renewal." + mode)))),
                error -> {
                    if (error instanceof IllegalArgumentException) {
                        send(sender, "command.duration-invalid");
                    } else {
                        commandFailure(sender, error);
                    }
                }));
    }

    private void revokeTemporary(CommandSender sender, String[] args) throws IOException {
        admin(sender);
        arity(args, 3, 3);
        if (!TagDefinition.isValidId(args[2])) {
            throw problem("command.id-invalid");
        }
        withTarget(sender, args[1], target -> finish(sender, players().revokeTemporary(target, args[2]), changed ->
                send(sender, changed ? "command.temporary-revoked" : "command.temporary-not-granted",
                        Map.of("player", targetLabel(target), "id", args[2]))));
    }

    private void voucher(CommandSender sender, String[] args) throws IOException {
        admin(sender);
        if (args.length < 4 || args.length > 5 || !args[1].equalsIgnoreCase("give")) {
            throw problem("voucher.usage");
        }
        Player recipient = Bukkit.getPlayerExact(args[2]);
        if (recipient == null) {
            throw problem("voucher.player-offline");
        }
        TagDefinition tag = tag(args[3]);
        if (!tag.enabled()) {
            throw problem("voucher.unavailable");
        }
        long duration = 0;
        if (args.length == 5 && !args[4].equalsIgnoreCase("permanent")) {
            try {
                duration = TimedGrantMath.parseDuration(args[4]);
                TimedGrantMath.deadline(null, System.currentTimeMillis(), duration, false);
            } catch (IllegalArgumentException exception) {
                throw problem("command.duration-invalid");
            }
        }
        finish(sender, plugin.getVoucherManager().give(recipient, tag, duration), result -> {
            switch (result) {
                case INVENTORY_FULL -> send(sender, "voucher.inventory-full");
                case PLAYER_OFFLINE -> send(sender, "voucher.player-offline");
                case ISSUED -> send(sender, "voucher.issued", Map.of("player", recipient.getName(), "name", tag.name()));
            }
        });
    }

    private void reload(CommandSender sender, String[] args) {
        admin(sender);
        arity(args, 1, 1);
        boolean success = plugin.reloadPluginSettings();
        if (!success) {
            send(sender, "command.reload-failed");
        } else if (!plugin.isEnabled()) {
            send(sender, "plugin.disabled-by-config");
        } else {
            send(sender, plugin.getTagConfigSync() == null ? "command.reload-success" : "config-sync.local-reloaded");
        }
    }

    private void configSync(CommandSender sender, String[] args) {
        admin(sender);
        var sync = plugin.getTagConfigSync();
        if (sync == null) {
            send(sender, "config-sync.disabled");
            return;
        }
        if (args.length == 2 && args[1].equalsIgnoreCase("status")) {
            var status = sync.status();
            String state = !status.connected() ? "offline"
                    : status.serverId().equals(status.leader()) ? "leader" : "follower";
            sender.sendMessage(lang().getMessage("config-sync.status", Map.of(
                    "group", status.group(), "priority", Integer.toString(status.priority()),
                    "server", status.serverId().toString(),
                    "leader", status.leader() == null ? "-" : status.leader().toString(),
                    "applied", Long.toString(status.appliedRevision()), "published", Long.toString(status.publishedRevision())),
                    Map.of("state", localized("config-sync.role." + state))));
            if (status.appliedRevision() == 0) {
                send(sender, status.hasCatalog() ? "config-sync.using-cache" : "config-sync.waiting");
            }
            return;
        }
        if (args.length == 2 && args[1].equalsIgnoreCase("publish")) {
            try {
                finish(sender, sync.publishLocal(), result -> publishResult(sender, result), error -> configFailure(sender, error));
            } catch (IOException | InvalidConfigurationException | IllegalArgumentException exception) {
                configFailure(sender, exception);
            }
            return;
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("rollback")) {
            long revision;
            try {
                revision = Long.parseLong(args[2]);
                if (revision < 1) {
                    throw new NumberFormatException();
                }
            } catch (NumberFormatException exception) {
                throw problem("config-sync.invalid-revision");
            }
            finish(sender, sync.rollback(revision), result -> publishResult(sender, result), error -> configFailure(sender, error));
            return;
        }
        send(sender, "config-sync.usage");
    }

    private void publishResult(CommandSender sender, SyncResult result) {
        switch (result.publishStatus()) {
            case PUBLISHED -> send(sender, "config-sync.published", Map.of("revision", Long.toString(result.revision())));
            case UNCHANGED -> send(sender, "config-sync.unchanged", Map.of("revision", Long.toString(result.revision())));
            case NOT_LEADER -> send(sender, "config-sync.not-leader");
            case POLL -> { }
        }
    }

    private void configFailure(CommandSender sender, Throwable error) {
        plugin.getLogger().log(Level.WARNING, "ChadTag configuration operation was not confirmed.", error);
        send(sender, "config-sync.failed");
    }

    private void withTarget(CommandSender sender, String value, TargetAction action) throws IOException {
        if (!players().usesMariaDb() || Bukkit.getPlayerExact(value) != null
                || value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) {
            action.run(target(value));
            return;
        }
        finish(sender, players().findSharedPlayer(value), id -> {
            try {
                admin(sender);
                if (id == null) {
                    throw new CommandProblem("command.player-unknown", Map.of("player", value));
                }
                action.run(Bukkit.getOfflinePlayer(id));
            } catch (CommandProblem | IOException exception) {
                commandFailure(sender, exception);
            }
        });
    }

    private <T> void finish(CommandSender sender, CompletableFuture<T> request, Consumer<T> success) {
        finish(sender, request, success, error -> commandFailure(sender, error));
    }

    private <T> void finish(CommandSender sender, CompletableFuture<T> request, Consumer<T> success,
                            Consumer<Throwable> failure) {
        request.whenComplete((value, error) -> {
            if (sender instanceof Player player && !player.isOnline()) {
                return;
            }
            if (error == null) {
                success.accept(value);
            } else {
                failure.accept(error instanceof CompletionException ? error.getCause() : error);
            }
        });
    }

    private void commandFailure(CommandSender sender, Throwable error) {
        if (error instanceof CommandProblem problem) {
            send(sender, problem.key, problem.values);
            return;
        }
        if (!(error instanceof IOException) || !players().usesMariaDb()) {
            plugin.getLogger().log(Level.WARNING, "ChadTag command operation failed.", error);
        }
        send(sender, players().usesMariaDb() ? "command.shared-profile-unavailable" : "command.storage-error");
    }

    @FunctionalInterface
    private interface TargetAction {
        void run(OfflinePlayer player) throws IOException;
    }

    private OfflinePlayer target(String value) {
        Player online = Bukkit.getPlayerExact(value);
        if (online != null) {
            return online;
        }
        if (value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) {
            return Bukkit.getOfflinePlayer(UUID.fromString(value));
        }
        // Cached lookup avoids a blocking remote username lookup on the server thread.
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(value);
        if (cached == null) {
            throw new CommandProblem("command.player-unknown", Map.of("player", value));
        }
        return cached;
    }

    private String targetLabel(OfflinePlayer player) {
        return player.getName() == null ? player.getUniqueId().toString() : player.getName();
    }

    private TagDefinition tag(String id) {
        TagDefinition tag = plugin.getTagManager().find(id);
        if (tag == null) {
            throw new CommandProblem("command.tag-unknown", Map.of("id", id));
        }
        return tag;
    }

    private TagPosition position(String value) {
        try {
            return TagPosition.parse(value);
        } catch (IllegalArgumentException exception) {
            throw problem("command.position-invalid");
        }
    }

    private SelectionMode mode(String value) {
        try {
            return SelectionMode.parse(value);
        } catch (IllegalArgumentException exception) {
            throw problem("command.mode-invalid");
        }
    }

    private Player player(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            throw problem("command.player-only");
        }
        return player;
    }

    private void admin(CommandSender sender) {
        if (!sender.hasPermission(ADMIN)) {
            throw problem("command.no-permission");
        }
    }

    private void arity(String[] args, int min, int max) {
        if (args.length < min || args.length > max) {
            throw problem("command.usage");
        }
    }

    private CommandProblem problem(String key) {
        return new CommandProblem(key, Map.of());
    }

    private LanguageManager lang() {
        return plugin.getLanguageManager();
    }

    private PlayerTagManager players() {
        return plugin.getPlayerTagManager();
    }

    private Component localized(String key) {
        return lang().getMessage(key);
    }

    private void send(CommandSender sender, String key) {
        send(sender, key, Map.of());
    }

    private void send(CommandSender sender, String key, Map<String, String> values) {
        sender.sendMessage(lang().getMessage(key, values));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("chadtag.use")) {
            return List.of();
        }
        List<String> choices = new ArrayList<>();
        boolean admin = sender.hasPermission(ADMIN);
        if (args.length == 1) {
            choices.addAll(List.of("help", "gui", "colors", "chatcolors", "list", "view", "status", "attributes", "equip", "clear"));
            if (admin) {
                choices.addAll(List.of("grant", "granttemp", "revoke", "revoketemp", "voucher", "config", "reload"));
            }
        } else if (args.length >= 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (admin && args.length == 2 && sub.equals("config")) {
                choices.addAll(List.of("status", "publish", "rollback"));
            } else if (admin && sub.equals("voucher")) {
                if (args.length == 2) {
                    choices.add("give");
                } else if (args[1].equalsIgnoreCase("give")) {
                    switch (args.length) {
                        case 3 -> Bukkit.getOnlinePlayers().stream().map(Player::getName).forEach(choices::add);
                        case 4 -> plugin.getTagManager().all().stream().filter(TagDefinition::enabled)
                                .map(TagDefinition::id).forEach(choices::add);
                        case 5 -> choices.addAll(List.of("permanent", "30s", "1h", "7d", "30d"));
                    }
                }
            } else if (args.length == 2 && (sub.equals("view") || sub.equals("equip"))) {
                plugin.getTagManager().all().stream().filter(tag -> sub.equals("view") || tag.enabled())
                        .map(TagDefinition::id).forEach(choices::add);
            } else if (args.length == 2 && (sub.equals("list") || sub.equals("clear") || sub.equals("gui"))) {
                choices.addAll(sub.equals("list") ? List.of("all", "prefix", "suffix") : List.of("prefix", "suffix"));
            } else if (args.length == 2 && admin && List.of("grant", "granttemp", "revoke", "revoketemp", "status", "attributes").contains(sub)) {
                Bukkit.getOnlinePlayers().stream().map(Player::getName).forEach(choices::add);
            } else if (args.length == 3 && (sub.equals("equip") || sub.equals("clear"))) {
                choices.add("display");
                TagDefinition tag = plugin.getTagManager().find(args[1]);
                if (sub.equals("clear") || (tag != null && tag.hasAttributes())) {
                    choices.addAll(List.of("attributes", "both"));
                }
            } else if (args.length == 3 && admin && List.of("grant", "granttemp", "revoke", "revoketemp").contains(sub)) {
                plugin.getTagManager().all().stream().map(TagDefinition::id).forEach(choices::add);
            } else if (args.length == 4 && admin && sub.equals("granttemp")) {
                choices.addAll(List.of("30s", "1h", "7d", "30d"));
            } else if (args.length == 5 && admin && sub.equals("granttemp")) {
                choices.addAll(List.of("extend", "reset"));
            }
        }
        String typed = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        return choices.stream().filter(choice -> choice.toLowerCase(Locale.ROOT).startsWith(typed)).sorted().toList();
    }

    private static final class CommandProblem extends RuntimeException {
        private final String key;
        private final Map<String, String> values;

        private CommandProblem(String key, Map<String, String> values) {
            super(key);
            this.key = key;
            this.values = values;
        }
    }
}
