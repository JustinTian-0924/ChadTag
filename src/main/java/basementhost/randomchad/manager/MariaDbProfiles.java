package basementhost.randomchad.manager;

import basementhost.randomchad.ChadTag;
import basementhost.randomchad.model.PlayerTagData;
import basementhost.randomchad.model.TitleVoucher;
import basementhost.randomchad.storage.MariaDbPlayerStore;
import basementhost.randomchad.storage.MariaDbPlayerStore.Profile;
import basementhost.randomchad.storage.MariaDbPlayerStore.VoucherRedemption;
import basementhost.randomchad.storage.MariaDbConfigStore.Member;
import basementhost.randomchad.storage.MariaDbConfigStore.Snapshot;
import basementhost.randomchad.storage.MariaDbConfigStore.SyncResult;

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
    private long configRetryAt;
    private boolean sqliteImportReady;
    private Member configMember;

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

    public CompletableFuture<SyncResult> synchronizeTags(Member member, long revision, String yaml, boolean publish) {
        return submit(() -> {
            SyncResult result = store.synchronizeTags(member, revision, yaml, publish);
            configMember = member;
            return result;
        }, true);
    }

    public CompletableFuture<Snapshot> loadTagRevision(String group, long revision) {
        return submit(() -> store.loadTagRevision(group, revision), true);
    }

    private void completeSqliteImport() throws SQLException, IOException {
        if (sqliteImportReady) {
            return;
        }
        var result = store.importSqlite(sqliteImportSource, () -> closed);
        if (result.alreadyImported()) {
            plugin.getLogger().info("SQLite import was already completed for this MariaDB database.");
        } else {
            plugin.getLogger().info("Imported " + result.players() + " SQLite player profiles and "
                    + result.vouchers() + " vouchers into MariaDB.");
        }
        sqliteImportReady = true;
    }

    private <T> CompletableFuture<T> submit(DatabaseAction<T> action) {
        return submit(action, false);
    }

    private <T> CompletableFuture<T> submit(DatabaseAction<T> action, boolean configRequest) {
        if (closed) {
            return CompletableFuture.failedFuture(new IOException("ChadTag storage has stopped."));
        }
        CompletableFuture<T> result = new CompletableFuture<>();
        try {
            worker.execute(() -> {
                if (closed) {
                    return;
                }
                long now = System.nanoTime();
                if ((retryAt != 0 && now - retryAt < 0)
                        || (configRequest && configRetryAt != 0 && now - configRetryAt < 0)) {
                    deliver(() -> result.completeExceptionally(new IOException("MariaDB is temporarily unavailable.")));
                    return;
                }
                try {
                    store.connect();
                    if (closed) {
                        return;
                    }
                    completeSqliteImport();
                    if (closed) {
                        return;
                    }
                    T value = action.run();
                    deliver(() -> result.complete(value));
                } catch (SQLException exception) {
                    closeConnection();
                    long retry = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                    if (configRequest && sqliteImportReady) {
                        configRetryAt = retry;
                    } else {
                        retryAt = retry;
                    }
                    String operation = !sqliteImportReady ? "ChadTag MariaDB startup/SQLite import"
                            : configRequest ? "ChadTag MariaDB configuration sync" : "ChadTag MariaDB request";
                    plugin.getLogger().log(Level.WARNING, operation + " failed (SQL state "
                            + exception.getSQLState() + ", error " + exception.getErrorCode() + ").");
                    deliver(() -> result.completeExceptionally(new IOException("MariaDB did not confirm the operation.")));
                } catch (IOException | RuntimeException exception) {
                    if (!sqliteImportReady) {
                        retryAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                        plugin.getLogger().warning("ChadTag SQLite import was not confirmed: " + exception.getMessage());
                    } else if (!configRequest) {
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
        if (closed) {
            return;
        }
        closed = true;
        worker.getQueue().clear();
        worker.execute(() -> {
            try {
                if (configMember != null) {
                    store.leaveConfigGroup(configMember);
                }
            } catch (SQLException | IOException exception) {
                plugin.getLogger().warning("ChadTag could not release its configuration lease; it will expire automatically.");
            } finally {
                closeConnection();
            }
        });
        worker.shutdown();
        // Paper can close the plugin JAR as soon as onDisable returns.
        boolean interrupted = false;
        try {
            try {
                if (worker.awaitTermination(6, TimeUnit.SECONDS)) {
                    return;
                }
            } catch (InterruptedException exception) {
                interrupted = true;
            }
            plugin.getLogger().warning("ChadTag MariaDB is still stopping; aborting the active connection.");
            try {
                store.abortConnection();
            } catch (SQLException | RuntimeException exception) {
                plugin.getLogger().log(Level.WARNING, "Could not abort the active ChadTag MariaDB connection.", exception);
            }
            try {
                if (!worker.awaitTermination(3, TimeUnit.SECONDS)) {
                    worker.shutdownNow();
                    plugin.getLogger().warning("ChadTag MariaDB worker did not stop within the shutdown wait.");
                }
            } catch (InterruptedException exception) {
                interrupted = true;
                worker.shutdownNow();
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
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
