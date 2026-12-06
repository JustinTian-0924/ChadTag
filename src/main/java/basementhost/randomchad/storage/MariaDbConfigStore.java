package basementhost.randomchad.storage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.UUID;

// Election and publication run in the caller's database transaction.
public final class MariaDbConfigStore {
    public static final int MAX_CATALOG_BYTES = 1_048_576;
    private final Connection connection;

    MariaDbConfigStore(Connection connection) {
        this.connection = connection;
    }

    void createTables() throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS chadtag_config_groups (
                        group_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
                        revision BIGINT NOT NULL DEFAULT 0,
                        highest_publisher_priority INT NOT NULL DEFAULT 0,
                        content_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin
                    ) ENGINE=InnoDB
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS chadtag_config_members (
                        group_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        server_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        session_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        priority INT NOT NULL,
                        lease_until BIGINT NOT NULL,
                        PRIMARY KEY (group_id, server_id)
                    ) ENGINE=InnoDB
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS chadtag_config_versions (
                        group_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        revision BIGINT NOT NULL,
                        tags_yaml LONGTEXT NOT NULL,
                        published_by CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        published_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                        PRIMARY KEY (group_id, revision)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                    """);
        }
    }

    SyncResult synchronize(Member member, long knownRevision, String candidate, boolean publish)
            throws SQLException, IOException {
        Group group = lockGroup(member.group());
        renewLease(member, group.now());
        UUID leader = leader(member.group(), group.now());
        long revision = group.revision();
        PublishStatus status = publish ? PublishStatus.NOT_LEADER : PublishStatus.POLL;
        if (member.serverId().equals(leader) && candidate != null
                && (publish || revision == 0 || member.priority() > group.highestPriority())) {
            if (candidate.getBytes(StandardCharsets.UTF_8).length > MAX_CATALOG_BYTES) {
                throw new IOException("The shared configuration snapshot must be at most 1 MiB.");
            }
            String hash = hash(candidate);
            if (!hash.equals(group.hash())) {
                revision++;
                insertRevision(member, revision, candidate);
                status = PublishStatus.PUBLISHED;
            } else {
                status = PublishStatus.UNCHANGED;
            }
            int watermark = group.revision() == 0 ? member.priority() : Math.max(member.priority(), group.highestPriority());
            saveHead(member.group(), revision, watermark, hash);
        }
        Snapshot snapshot = revision > knownRevision ? readRevision(member.group(), revision) : null;
        return new SyncResult(leader, revision, snapshot, status);
    }

    private Group lockGroup(String group) throws SQLException {
        // This row serializes election, lease renewal and publication for this group.
        try (var statement = connection.prepareStatement("""
                INSERT INTO chadtag_config_groups (group_id) VALUES (?)
                ON DUPLICATE KEY UPDATE group_id = VALUES(group_id)
                """)) {
            statement.setString(1, group);
            statement.executeUpdate();
        }
        try (var statement = connection.prepareStatement("""
                SELECT revision, highest_publisher_priority, content_hash,
                       CAST(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3)) * 1000 AS SIGNED) AS now_ms
                FROM chadtag_config_groups WHERE group_id = ? FOR UPDATE
                """)) {
            statement.setString(1, group);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new SQLException("Could not lock the ChadTag configuration group.");
                }
                return new Group(rows.getLong(1), rows.getInt(2), rows.getString(3), rows.getLong(4));
            }
        }
    }

    private void renewLease(Member member, long now) throws SQLException, IOException {
        try (var statement = connection.prepareStatement("""
                SELECT session_id FROM chadtag_config_members
                WHERE group_id = ? AND server_id = ? AND lease_until > ?
                """)) {
            statement.setString(1, member.group());
            statement.setString(2, member.serverId().toString());
            statement.setLong(3, now);
            try (var rows = statement.executeQuery()) {
                if (rows.next() && !member.sessionId().toString().equals(rows.getString(1))) {
                    throw new IOException("Duplicate ChadTag server ID in this group. Use a unique config-sync-server-id on each server.");
                }
            }
        }
        try (var statement = connection.prepareStatement("""
                INSERT INTO chadtag_config_members (group_id, server_id, session_id, priority, lease_until)
                VALUES (?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE session_id = VALUES(session_id), priority = VALUES(priority),
                    lease_until = VALUES(lease_until)
                """)) {
            statement.setString(1, member.group());
            statement.setString(2, member.serverId().toString());
            statement.setString(3, member.sessionId().toString());
            statement.setInt(4, member.priority());
            statement.setLong(5, now + member.leaseMillis());
            statement.executeUpdate();
        }
    }

    private UUID leader(String group, long now) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT server_id FROM chadtag_config_members
                WHERE group_id = ? AND lease_until > ?
                ORDER BY priority DESC, server_id ASC LIMIT 1
                """)) {
            statement.setString(1, group);
            statement.setLong(2, now);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new SQLException("No active member found in the ChadTag configuration group.");
                }
                return UUID.fromString(rows.getString(1));
            }
        }
    }

    void leave(Member member) throws SQLException {
        lockGroup(member.group());
        try (var statement = connection.prepareStatement("""
                UPDATE chadtag_config_members SET lease_until = 0
                WHERE group_id = ? AND server_id = ? AND session_id = ?
                """)) {
            statement.setString(1, member.group());
            statement.setString(2, member.serverId().toString());
            statement.setString(3, member.sessionId().toString());
            statement.executeUpdate();
        }
    }

    private void insertRevision(Member member, long revision, String yaml) throws SQLException {
        try (var statement = connection.prepareStatement("""
                INSERT INTO chadtag_config_versions (group_id, revision, tags_yaml, published_by) VALUES (?, ?, ?, ?)
                """)) {
            statement.setString(1, member.group());
            statement.setLong(2, revision);
            statement.setString(3, yaml);
            statement.setString(4, member.serverId().toString());
            statement.executeUpdate();
        }
    }

    private void saveHead(String group, long revision, int priority, String hash) throws SQLException {
        try (var statement = connection.prepareStatement("""
                UPDATE chadtag_config_groups SET revision = ?, highest_publisher_priority = ?, content_hash = ?
                WHERE group_id = ?
                """)) {
            statement.setLong(1, revision);
            statement.setInt(2, priority);
            statement.setString(3, hash);
            statement.setString(4, group);
            statement.executeUpdate();
        }
    }

    Snapshot readRevision(String group, long revision) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT tags_yaml FROM chadtag_config_versions WHERE group_id = ? AND revision = ?
                """)) {
            statement.setString(1, group);
            statement.setLong(2, revision);
            try (var rows = statement.executeQuery()) {
                return rows.next() ? new Snapshot(revision, rows.getString(1)) : null;
            }
        }
    }

    private static String hash(String yaml) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(yaml.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private record Group(long revision, int highestPriority, String hash, long now) {
    }

    public enum PublishStatus {
        POLL, PUBLISHED, UNCHANGED, NOT_LEADER
    }

    public record Member(String group, UUID serverId, UUID sessionId, int priority, long leaseMillis) {
    }

    public record Snapshot(long revision, String yaml) {
    }

    public record SyncResult(UUID leader, long revision, Snapshot snapshot, PublishStatus publishStatus) {
    }
}
