package basementhost.randomchad.manager;

import basementhost.randomchad.ChadTag;
import basementhost.randomchad.config.SettingsLoader;
import basementhost.randomchad.config.SharedConfigCodec;
import basementhost.randomchad.model.ConfigSyncSettings;
import basementhost.randomchad.model.SharedTagConfig;
import basementhost.randomchad.model.TagCatalog;
import basementhost.randomchad.storage.MariaDbConfigStore;
import basementhost.randomchad.storage.MariaDbConfigStore.Member;
import basementhost.randomchad.storage.MariaDbConfigStore.Snapshot;
import basementhost.randomchad.storage.MariaDbConfigStore.SyncResult;
import basementhost.randomchad.util.AtomicFileWriter;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.logging.Level;

// Session state and catalog validation stay on the Paper thread.
public final class TagConfigSync {
    private final ChadTag plugin;
    private final MariaDbProfiles remote;
    private final Member member;
    private final SharedConfigCodec codec;
    private final Path localFile;
    private final Path localSettings;
    private final Path cacheFile;
    private String localCandidate;
    private String appliedYaml;
    private long appliedRevision;
    private long checkedRevision;
    private long publishedRevision;
    private UUID leader;
    private boolean checking;
    private boolean connected;
    private String lastFailure;

    public TagConfigSync(ChadTag plugin, MariaDbProfiles remote, ConfigSyncSettings settings, String jdbcUrl) throws IOException {
        this.plugin = plugin;
        this.remote = remote;
        codec = new SharedConfigCodec(plugin.getTagManager());
        Path directory = plugin.getDataFolder().toPath();
        UUID serverId = loadServerId(directory.resolve("config-sync-server-id"));
        member = new Member(settings.group(), serverId, UUID.randomUUID(), settings.priority(), settings.leaseMillis());
        localFile = directory.resolve("tags.yml");
        localSettings = directory.resolve("config.yml");
        UUID cacheId = UUID.nameUUIDFromBytes((settings.group() + "\n" + jdbcUrl).getBytes(StandardCharsets.UTF_8));
        cacheFile = directory.resolve("config-sync-cache").resolve(settings.group() + "-" + cacheId + ".yml");
    }

    public SharedTagConfig restoreCached() {
        if (Files.exists(cacheFile)) {
            try {
                String yaml = readFile(cacheFile);
                SharedTagConfig snapshot = codec.decode(yaml);
                appliedYaml = yaml;
                plugin.getLogger().info("Restored cached ChadTag configuration for group " + member.group() + ".");
                return snapshot;
            } catch (IOException | InvalidConfigurationException | IllegalArgumentException exception) {
                plugin.getLogger().log(Level.WARNING, "ChadTag could not restore its shared configuration cache.", exception);
            }
        }
        return new SharedTagConfig(new TagCatalog(Map.of(), Map.of()), null);
    }

    public void readLocalCandidate() throws IOException, InvalidConfigurationException {
        String yaml = readFile(localFile);
        TagCatalog catalog = plugin.getTagManager().load(yaml);
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(readFile(localSettings));
        String candidate = codec.encode(new SharedTagConfig(catalog, SettingsLoader.loadSharedRules(config)));
        requireSize(candidate);
        // Validate the same YAML that followers will receive before it becomes publishable.
        codec.decode(candidate);
        localCandidate = candidate;
    }

    public void check() {
        if (checking) {
            return;
        }
        checking = true;
        request(localCandidate, false).whenComplete((result, error) -> checking = false);
    }

    public CompletableFuture<SyncResult> publishLocal() throws IOException, InvalidConfigurationException {
        readLocalCandidate();
        return request(localCandidate, true);
    }

    public CompletableFuture<SyncResult> rollback(long revision) {
        return remote.loadTagRevision(member.group(), revision).thenCompose(snapshot -> {
            if (snapshot == null) {
                return CompletableFuture.failedFuture(new IOException("That configuration version was not found in this group."));
            }
            try {
                requireSize(snapshot.yaml());
                String yaml = codec.encode(codec.decode(snapshot.yaml()));
                requireSize(yaml);
                return request(yaml, true);
            } catch (IOException | InvalidConfigurationException | IllegalArgumentException exception) {
                return CompletableFuture.failedFuture(exception);
            }
        });
    }

    private CompletableFuture<SyncResult> request(String candidate, boolean publish) {
        return remote.synchronizeTags(member, checkedRevision, candidate, publish).whenComplete((result, error) -> {
            if (error != null) {
                connected = false;
                Throwable failure = error instanceof CompletionException ? error.getCause() : error;
                String message = failure.getMessage();
                if (!Objects.equals(lastFailure, message)) {
                    plugin.getLogger().warning("ChadTag config sync could not check group " + member.group() + ": " + message);
                    lastFailure = message;
                }
                return;
            }
            connected = true;
            lastFailure = null;
            if (!Objects.equals(leader, result.leader())) {
                leader = result.leader();
                plugin.getLogger().info("ChadTag config group " + member.group() + " leader is " + leader
                        + " (local server " + member.serverId() + ", priority " + member.priority() + ").");
            }
            publishedRevision = result.revision();
            accept(result.snapshot());
        });
    }

    private void accept(Snapshot snapshot) {
        if (snapshot == null || snapshot.revision() <= checkedRevision) {
            return;
        }
        checkedRevision = snapshot.revision();
        try {
            requireSize(snapshot.yaml());
            if (!snapshot.yaml().equals(appliedYaml)) {
                SharedTagConfig prepared = codec.decode(snapshot.yaml());
                plugin.applySharedConfiguration(prepared);
                appliedYaml = snapshot.yaml();
                try {
                    AtomicFileWriter.write(cacheFile, appliedYaml);
                } catch (IOException exception) {
                    plugin.getLogger().log(Level.WARNING, "Could not save the shared configuration cache.", exception);
                }
            }
            appliedRevision = snapshot.revision();
            plugin.getLogger().info("ChadTag applied shared tag configuration " + member.group() + " v" + appliedRevision + ".");
        } catch (IOException | InvalidConfigurationException | IllegalArgumentException exception) {
            plugin.getLogger().log(Level.WARNING, "Rejected shared tag configuration " + member.group()
                    + " v" + snapshot.revision() + ". Retaining the last valid catalog.", exception);
        }
    }

    public Status status() {
        return new Status(member.group(), member.serverId(), member.priority(), leader, appliedRevision, publishedRevision,
                connected, appliedYaml != null);
    }

    private static UUID loadServerId(Path file) throws IOException {
        if (Files.notExists(file)) {
            try {
                Files.writeString(file, UUID.randomUUID().toString(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            } catch (FileAlreadyExistsException exception) {
                // Another startup wrote the identity first.
            }
        }
        try {
            return UUID.fromString(Files.readString(file).trim());
        } catch (IllegalArgumentException exception) {
            throw new IOException("Invalid config-sync-server-id in the ChadTag folder.", exception);
        }
    }

    private static String readFile(Path file) throws IOException {
        if (Files.size(file) > MariaDbConfigStore.MAX_CATALOG_BYTES) {
            throw new IOException("Each shared configuration file or snapshot must be at most 1 MiB.");
        }
        String yaml = Files.readString(file);
        requireSize(yaml);
        return yaml;
    }

    private static void requireSize(String yaml) throws IOException {
        if (yaml.getBytes(StandardCharsets.UTF_8).length > MariaDbConfigStore.MAX_CATALOG_BYTES) {
            throw new IOException("Each shared configuration file or snapshot must be at most 1 MiB.");
        }
    }

    public record Status(String group, UUID serverId, int priority, UUID leader, long appliedRevision,
                         long publishedRevision, boolean connected, boolean hasCatalog) {
    }
}
