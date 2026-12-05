package basementhost.randomchad.manager;

import basementhost.randomchad.ChadTag;
import basementhost.randomchad.model.PlayerTagData;
import basementhost.randomchad.model.TitleVoucher;
import basementhost.randomchad.storage.MariaDbPlayerStore;
import basementhost.randomchad.storage.MariaDbPlayerStore.Profile;
import basementhost.randomchad.storage.MariaDbPlayerStore.VoucherRedemption;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

// All results are delivered on the Paper server thread.
public final class MariaDbProfiles implements AutoCloseable {
    private final ChadTag plugin;
    private final MariaDbPlayerStore store;
    private final Path sqliteImportSource;
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(128), task -> new Thread(task, "ChadTag-MariaDB"));
    private volatile boolean closed;
    private long retryAt;
    private boolean sqliteImportReady;

    public MariaDbProfiles(ChadTag plugin, MariaDbPlayerStore store, Path sqliteImportSource) {
        this.plugin = plugin;
        this.store = store;
        this.sqliteImportSource = sqliteImportSource;
        sqliteImportReady = sqliteImportSource == null;
    }

    public CompletableFuture<Void> start() {
        return submit(() -> null);
    }

    public CompletableFuture<Profile> load(UUID id) {
        return submit(() -> store.load(id));
    }

    public CompletableFuture<Map<UUID, Profile>> loadChanged(Map<UUID, Long> known) {
        return submit(() -> store.loadChanged(known));
    }

    public CompletableFuture<Boolean> save(long expectedRevision, PlayerTagData data) {
        return submit(() -> store.save(expectedRevision, data));
    }

    public CompletableFuture<UUID> findByName(String name) {
        return submit(() -> store.findByName(name));
    }

    public CompletableFuture<Void> issueVoucher(TitleVoucher voucher) {
        return submit(() -> {
            store.issueVoucher(voucher);
            return null;
        });
    }

    public CompletableFuture<VoucherRedemption> redeemVoucher(UUID id, UUID playerId, String name, Set<String> enabledTags) {
        return submit(() -> store.redeemVoucher(id, playerId, name, enabledTags));
    }

    private void completeSqliteImport() throws SQLException, IOException {
        if (sqliteImportReady) {
            return;
        }
        var result = store.importSqlite(sqliteImportSource);
        if (result.alreadyImported()) {
            plugin.getLogger().info("SQLite import was already completed for this MariaDB database.");
        } else {
            plugin.getLogger().info("Imported " + result.players() + " SQLite player profiles and "
                    + result.vouchers() + " vouchers into MariaDB.");
        }
        sqliteImportReady = true;
    }

    private <T> CompletableFuture<T> submit(DatabaseAction<T> action) {
        if (closed) {
            return CompletableFuture.failedFuture(new IOException("ChadTag storage has stopped."));
        }
        CompletableFuture<T> result = new CompletableFuture<>();
        try {
            worker.execute(() -> {
                if (retryAt != 0 && System.nanoTime() - retryAt < 0) {
                    deliver(() -> result.completeExceptionally(new IOException("MariaDB is temporarily unavailable.")));
                    return;
                }
                try {
                    store.connect();
                    completeSqliteImport();
                    T value = action.run();
                    deliver(() -> result.complete(value));
                } catch (SQLException exception) {
                    closeConnection();
                    retryAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                    String operation = sqliteImportReady ? "ChadTag MariaDB request" : "ChadTag MariaDB startup/SQLite import";
                    plugin.getLogger().log(Level.WARNING, operation + " failed (SQL state "
                            + exception.getSQLState() + ", error " + exception.getErrorCode() + ").");
                    deliver(() -> result.completeExceptionally(new IOException("MariaDB did not confirm the operation.")));
                } catch (IOException | RuntimeException exception) {
                    if (!sqliteImportReady) {
                        retryAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                        plugin.getLogger().warning("ChadTag SQLite import was not confirmed: " + exception.getMessage());
                    } else {
                        plugin.getLogger().warning("ChadTag could not process a MariaDB operation (" + exception.getClass().getSimpleName() + ").");
                    }
                    deliver(() -> result.completeExceptionally(exception));
                }
            });
        } catch (RejectedExecutionException exception) {
            result.completeExceptionally(new IOException("The ChadTag database queue is busy."));
        }
        return result;
    }

    private void deliver(Runnable action) {
        if (!closed) {
            try {
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (!closed) {
                        action.run();
                    }
                });
            } catch (org.bukkit.plugin.IllegalPluginAccessException exception) {
                // Paper can stop task submission between the lifecycle check and scheduling.
            }
        }
    }

    @Override
    public void close() {
        closed = true;
        worker.getQueue().clear();
        worker.execute(this::closeConnection);
        worker.shutdown();
    }

    private void closeConnection() {
        try {
            store.close();
        } catch (SQLException exception) {
            plugin.getLogger().warning("Could not close the ChadTag MariaDB connection cleanly.");
        }
    }

    @FunctionalInterface
    private interface DatabaseAction<T> {
        T run() throws SQLException, IOException;
    }
}
