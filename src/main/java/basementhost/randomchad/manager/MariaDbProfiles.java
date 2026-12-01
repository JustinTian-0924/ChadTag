package basementhost.randomchad.manager;

import basementhost.randomchad.ChadTag;
import basementhost.randomchad.model.PlayerTagData;
import basementhost.randomchad.storage.MariaDbPlayerStore;
import basementhost.randomchad.storage.MariaDbPlayerStore.Profile;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Map;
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
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(128), task -> new Thread(task, "ChadTag-MariaDB"));
    private volatile boolean closed;
    private long retryAt;

    public MariaDbProfiles(ChadTag plugin, MariaDbPlayerStore store) {
        this.plugin = plugin;
        this.store = store;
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
                    T value = action.run();
                    deliver(() -> result.complete(value));
                } catch (SQLException exception) {
                    closeConnection();
                    retryAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                    plugin.getLogger().log(Level.WARNING, "ChadTag MariaDB request failed (SQL state "
                            + exception.getSQLState() + ", error " + exception.getErrorCode() + ").");
                    deliver(() -> result.completeExceptionally(new IOException("MariaDB did not confirm the operation.")));
                } catch (IOException | RuntimeException exception) {
                    plugin.getLogger().warning("ChadTag could not process a shared profile (" + exception.getClass().getSimpleName() + ").");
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
