package com.lostguilds.storage;

import com.lostguilds.model.Guild;
import com.lostguilds.model.GuildColor;
import com.lostguilds.model.GuildFunction;
import com.lostguilds.model.GuildFunctionRequest;
import com.lostguilds.model.GuildHome;
import com.lostguilds.model.GuildMember;
import com.lostguilds.model.GuildRelationType;
import com.lostguilds.model.GuildRole;
import com.lostguilds.model.GuildVote;
import com.lostguilds.model.GuildVoteAction;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class GuildStorage {
    private final String jdbcUrl;
    private Connection connection;
    private final ExecutorService writeExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "LostGuilds-SQLite-Writer");
        thread.setDaemon(true);
        return thread;
    });

    public GuildStorage(File databaseFile) {
        File parent = databaseFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        this.jdbcUrl = "jdbc:sqlite:" + databaseFile.getAbsolutePath();
    }

    public synchronized void init() throws SQLException {
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException ex) {
            throw new SQLException("Driver SQLite nao encontrado.", ex);
        }
        connection = DriverManager.getConnection(jdbcUrl);
        try (Statement stmt = connection.createStatement()) {
            stmt.execute("PRAGMA foreign_keys = ON;");
            stmt.execute("PRAGMA journal_mode = WAL;");
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS guilds (
                        id TEXT PRIMARY KEY,
                        name TEXT NOT NULL UNIQUE COLLATE NOCASE,
                        tag TEXT NOT NULL UNIQUE COLLATE NOCASE,
                        color TEXT NOT NULL,
                        banner_data TEXT,
                        home_world TEXT,
                        home_x INTEGER,
                        home_y INTEGER,
                        home_z INTEGER,
                        is_open INTEGER NOT NULL DEFAULT 0,
                        created_at INTEGER NOT NULL
                    );
                    """);
            migrateSchema(stmt);
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS guild_members (
                        player_uuid TEXT PRIMARY KEY,
                        guild_id TEXT NOT NULL,
                        last_name TEXT NOT NULL,
                        role TEXT NOT NULL,
                        function_role TEXT NOT NULL DEFAULT 'NONE',
                        joined_at INTEGER NOT NULL,
                        FOREIGN KEY (guild_id) REFERENCES guilds(id) ON DELETE CASCADE
                    );
                    """);
            migrateMembersSchema(stmt);
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS guild_function_requests (
                        player_uuid TEXT PRIMARY KEY,
                        guild_id TEXT NOT NULL,
                        player_name TEXT NOT NULL,
                        requested_function TEXT NOT NULL,
                        requested_at INTEGER NOT NULL,
                        FOREIGN KEY (guild_id) REFERENCES guilds(id) ON DELETE CASCADE
                    );
                    """);
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS guild_chests (
                        guild_id TEXT PRIMARY KEY,
                        contents BLOB NOT NULL,
                        updated_at INTEGER NOT NULL,
                        FOREIGN KEY (guild_id) REFERENCES guilds(id) ON DELETE CASCADE
                    );
                    """);
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS guild_relations (
                        guild_id TEXT NOT NULL,
                        target_guild_id TEXT NOT NULL,
                        relation TEXT NOT NULL,
                        peace_requested INTEGER NOT NULL DEFAULT 0,
                        created_at INTEGER NOT NULL,
                        PRIMARY KEY (guild_id, target_guild_id),
                        FOREIGN KEY (guild_id) REFERENCES guilds(id) ON DELETE CASCADE,
                        FOREIGN KEY (target_guild_id) REFERENCES guilds(id) ON DELETE CASCADE
                    );
                    """);
            migrateRelationsSchema(stmt);
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS guild_votes (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        guild_id TEXT NOT NULL,
                        action TEXT NOT NULL,
                        voter_role TEXT NOT NULL,
                        initiator_uuid TEXT NOT NULL,
                        initiator_name TEXT NOT NULL,
                        target_key TEXT NOT NULL,
                        payload TEXT,
                        description TEXT NOT NULL,
                        created_at INTEGER NOT NULL,
                        expires_at INTEGER NOT NULL,
                        FOREIGN KEY (guild_id) REFERENCES guilds(id) ON DELETE CASCADE
                    );
                    """);
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS guild_vote_eligible (
                        vote_id INTEGER NOT NULL,
                        player_uuid TEXT NOT NULL,
                        PRIMARY KEY (vote_id, player_uuid),
                        FOREIGN KEY (vote_id) REFERENCES guild_votes(id) ON DELETE CASCADE
                    );
                    """);
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS guild_vote_ballots (
                        vote_id INTEGER NOT NULL,
                        player_uuid TEXT NOT NULL,
                        approve INTEGER NOT NULL,
                        PRIMARY KEY (vote_id, player_uuid),
                        FOREIGN KEY (vote_id) REFERENCES guild_votes(id) ON DELETE CASCADE
                    );
                    """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_guild_members_guild_id ON guild_members(guild_id);");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_guild_votes_guild_id ON guild_votes(guild_id);");
        }
    }

    public CompletableFuture<Void> submitWrite(Runnable task) {
        if (writeExecutor.isShutdown()) {
            task.run();
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.runAsync(task, writeExecutor);
    }

    public void flushWrites() {
        if (writeExecutor.isShutdown()) {
            return;
        }
        try {
            writeExecutor.submit(() -> {}).get(10, TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
    }

    public synchronized List<Guild> loadAll() throws SQLException {
        flushWrites();
        Map<UUID, Guild> guilds = new HashMap<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT id, name, tag, color, banner_data, home_world, home_x, home_y, home_z, is_open, created_at FROM guilds")) {
            while (rs.next()) {
                UUID id = UUID.fromString(rs.getString("id"));
                String name = rs.getString("name");
                String tag = rs.getString("tag");
                GuildColor color = GuildColor.fromNameOrDefault(rs.getString("color"));
                String bannerData = rs.getString("banner_data");
                String homeWorld = rs.getString("home_world");
                GuildHome home = null;
                if (homeWorld != null && !homeWorld.isBlank()) {
                    home = new GuildHome(
                            homeWorld,
                            rs.getInt("home_x"),
                            rs.getInt("home_y"),
                            rs.getInt("home_z")
                    );
                }
                boolean isOpen = rs.getInt("is_open") != 0;
                long createdAt = rs.getLong("created_at");
                guilds.put(id, new Guild(id, name, tag, color, bannerData, home, isOpen, createdAt));
            }
        }

        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT player_uuid, guild_id, last_name, role, function_role, joined_at FROM guild_members")) {
            while (rs.next()) {
                UUID guildId = UUID.fromString(rs.getString("guild_id"));
                Guild guild = guilds.get(guildId);
                if (guild == null) {
                    continue;
                }
                UUID playerUuid = UUID.fromString(rs.getString("player_uuid"));
                String lastName = rs.getString("last_name");
                GuildRole role = GuildRole.fromNameOrDefault(rs.getString("role"));
                GuildFunction functionRole = GuildFunction.fromNameOrDefault(rs.getString("function_role"));
                long joinedAt = rs.getLong("joined_at");
                guild.addMember(new GuildMember(playerUuid, lastName, role, functionRole, joinedAt));
            }
        }

        return new ArrayList<>(guilds.values());
    }

    public synchronized void createGuild(Guild guild, GuildMember leader) throws SQLException {
        boolean oldAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            try (PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO guilds (id, name, tag, color, banner_data, home_world, home_x, home_y, home_z, is_open, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                ps.setString(1, guild.getId().toString());
                ps.setString(2, guild.getName());
                ps.setString(3, guild.getTag());
                ps.setString(4, guild.getColor().name());
                ps.setString(5, guild.getBannerData());
                bindHomeParams(ps, 6, guild.getHome());
                ps.setInt(10, guild.isOpen() ? 1 : 0);
                ps.setLong(11, guild.getCreatedAt());
                ps.executeUpdate();
            }
            try (PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO guild_members (player_uuid, guild_id, last_name, role, function_role, joined_at) VALUES (?, ?, ?, ?, ?, ?)")) {
                ps.setString(1, leader.getUuid().toString());
                ps.setString(2, guild.getId().toString());
                ps.setString(3, leader.getLastKnownName());
                ps.setString(4, leader.getRole().name());
                ps.setString(5, leader.getFunctionRole().name());
                ps.setLong(6, leader.getJoinedAt());
                ps.executeUpdate();
            }
            connection.commit();
        } catch (SQLException ex) {
            connection.rollback();
            throw ex;
        } finally {
            connection.setAutoCommit(oldAutoCommit);
        }
    }

    public synchronized void updateGuild(Guild guild) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE guilds SET name = ?, tag = ?, color = ?, banner_data = ?, home_world = ?, home_x = ?, home_y = ?, home_z = ?, is_open = ? WHERE id = ?")) {
            ps.setString(1, guild.getName());
            ps.setString(2, guild.getTag());
            ps.setString(3, guild.getColor().name());
            ps.setString(4, guild.getBannerData());
            bindHomeParams(ps, 5, guild.getHome());
            ps.setInt(9, guild.isOpen() ? 1 : 0);
            ps.setString(10, guild.getId().toString());
            ps.executeUpdate();
        }
    }

    private void bindHomeParams(PreparedStatement ps, int startIndex, GuildHome home) throws SQLException {
        if (home == null) {
            ps.setNull(startIndex, java.sql.Types.VARCHAR);
            ps.setNull(startIndex + 1, java.sql.Types.INTEGER);
            ps.setNull(startIndex + 2, java.sql.Types.INTEGER);
            ps.setNull(startIndex + 3, java.sql.Types.INTEGER);
        } else {
            ps.setString(startIndex, home.world());
            ps.setInt(startIndex + 1, home.x());
            ps.setInt(startIndex + 2, home.y());
            ps.setInt(startIndex + 3, home.z());
        }
    }

    private void migrateSchema(Statement stmt) throws SQLException {
        java.util.Set<String> columns = new java.util.HashSet<>();
        try (ResultSet rs = stmt.executeQuery("PRAGMA table_info(guilds)")) {
            while (rs.next()) {
                columns.add(rs.getString("name").toLowerCase());
            }
        }
        if (!columns.contains("banner_data")) {
            stmt.execute("ALTER TABLE guilds ADD COLUMN banner_data TEXT;");
        }
        if (!columns.contains("home_world")) {
            stmt.execute("ALTER TABLE guilds ADD COLUMN home_world TEXT;");
        }
        if (!columns.contains("home_x")) {
            stmt.execute("ALTER TABLE guilds ADD COLUMN home_x INTEGER;");
        }
        if (!columns.contains("home_y")) {
            stmt.execute("ALTER TABLE guilds ADD COLUMN home_y INTEGER;");
        }
        if (!columns.contains("home_z")) {
            stmt.execute("ALTER TABLE guilds ADD COLUMN home_z INTEGER;");
        }
        if (!columns.contains("is_open")) {
            stmt.execute("ALTER TABLE guilds ADD COLUMN is_open INTEGER NOT NULL DEFAULT 0;");
        }
    }

    private void migrateMembersSchema(Statement stmt) throws SQLException {
        java.util.Set<String> columns = new java.util.HashSet<>();
        try (ResultSet rs = stmt.executeQuery("PRAGMA table_info(guild_members)")) {
            while (rs.next()) {
                columns.add(rs.getString("name").toLowerCase());
            }
        }
        if (!columns.contains("function_role")) {
            stmt.execute("ALTER TABLE guild_members ADD COLUMN function_role TEXT NOT NULL DEFAULT 'NONE';");
        }
    }

    private void migrateRelationsSchema(Statement stmt) throws SQLException {
        java.util.Set<String> columns = new java.util.HashSet<>();
        try (ResultSet rs = stmt.executeQuery("PRAGMA table_info(guild_relations)")) {
            while (rs.next()) {
                columns.add(rs.getString("name").toLowerCase());
            }
        }
        if (!columns.contains("peace_requested")) {
            stmt.execute("ALTER TABLE guild_relations ADD COLUMN peace_requested INTEGER NOT NULL DEFAULT 0;");
        }
    }

    public synchronized void deleteGuild(UUID guildId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM guilds WHERE id = ?")) {
            ps.setString(1, guildId.toString());
            ps.executeUpdate();
        }
    }

    public synchronized void upsertMember(UUID guildId, GuildMember member) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("""
                INSERT INTO guild_members (player_uuid, guild_id, last_name, role, function_role, joined_at)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT(player_uuid) DO UPDATE SET
                    guild_id = excluded.guild_id,
                    last_name = excluded.last_name,
                    role = excluded.role,
                    function_role = excluded.function_role
                """)) {
            ps.setString(1, member.getUuid().toString());
            ps.setString(2, guildId.toString());
            ps.setString(3, member.getLastKnownName());
            ps.setString(4, member.getRole().name());
            ps.setString(5, member.getFunctionRole().name());
            ps.setLong(6, member.getJoinedAt());
            ps.executeUpdate();
        }
    }

    public synchronized void removeMember(UUID playerUuid) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM guild_members WHERE player_uuid = ?")) {
            ps.setString(1, playerUuid.toString());
            ps.executeUpdate();
        }
    }

    public synchronized void updateMemberName(UUID playerUuid, String name) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE guild_members SET last_name = ? WHERE player_uuid = ?")) {
            ps.setString(1, name);
            ps.setString(2, playerUuid.toString());
            ps.executeUpdate();
        }
    }

    public synchronized byte[] loadChestContents(UUID guildId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT contents FROM guild_chests WHERE guild_id = ?")) {
            ps.setString(1, guildId.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getBytes("contents");
                }
            }
        }
        return null;
    }

    public synchronized void saveChestContents(UUID guildId, byte[] contents) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("""
                INSERT INTO guild_chests (guild_id, contents, updated_at)
                VALUES (?, ?, ?)
                ON CONFLICT(guild_id) DO UPDATE SET
                    contents = excluded.contents,
                    updated_at = excluded.updated_at
                """)) {
            ps.setString(1, guildId.toString());
            ps.setBytes(2, contents);
            ps.setLong(3, System.currentTimeMillis());
            ps.executeUpdate();
        }
    }

    public synchronized void deleteChestContents(UUID guildId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "DELETE FROM guild_chests WHERE guild_id = ?")) {
            ps.setString(1, guildId.toString());
            ps.executeUpdate();
        }
    }

    public synchronized Map<UUID, Map<UUID, GuildRelationType>> loadAllRelations() throws SQLException {
        Map<UUID, Map<UUID, GuildRelationType>> result = new HashMap<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT guild_id, target_guild_id, relation FROM guild_relations")) {
            while (rs.next()) {
                UUID guildId = UUID.fromString(rs.getString("guild_id"));
                UUID targetId = UUID.fromString(rs.getString("target_guild_id"));
                GuildRelationType type = GuildRelationType.fromNameOrDefault(rs.getString("relation"));
                if (type != GuildRelationType.NEUTRAL) {
                    result.computeIfAbsent(guildId, ignored -> new HashMap<>()).put(targetId, type);
                }
            }
        }
        return result;
    }

    public synchronized void setRelation(UUID guildId, UUID targetGuildId, GuildRelationType type) throws SQLException {
        if (type == null || type == GuildRelationType.NEUTRAL) {
            try (PreparedStatement ps = connection.prepareStatement(
                    "DELETE FROM guild_relations WHERE guild_id = ? AND target_guild_id = ?")) {
                ps.setString(1, guildId.toString());
                ps.setString(2, targetGuildId.toString());
                ps.executeUpdate();
            }
            return;
        }
        try (PreparedStatement ps = connection.prepareStatement("""
                INSERT INTO guild_relations (guild_id, target_guild_id, relation, peace_requested, created_at)
                VALUES (?, ?, ?, 0, ?)
                ON CONFLICT(guild_id, target_guild_id) DO UPDATE SET
                    relation = excluded.relation,
                    peace_requested = 0,
                    created_at = excluded.created_at
                """)) {
            ps.setString(1, guildId.toString());
            ps.setString(2, targetGuildId.toString());
            ps.setString(3, type.name());
            ps.setLong(4, System.currentTimeMillis());
            ps.executeUpdate();
        }
    }

    public synchronized Map<UUID, java.util.Set<UUID>> loadAllPeaceRequests() throws SQLException {
        Map<UUID, java.util.Set<UUID>> result = new HashMap<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT guild_id, target_guild_id FROM guild_relations WHERE relation = 'WAR' AND peace_requested = 1")) {
            while (rs.next()) {
                UUID guildId = UUID.fromString(rs.getString("guild_id"));
                UUID targetId = UUID.fromString(rs.getString("target_guild_id"));
                result.computeIfAbsent(guildId, ignored -> new java.util.HashSet<>()).add(targetId);
            }
        }
        return result;
    }

    public synchronized void setPeaceRequested(UUID guildId, UUID targetGuildId, boolean requested) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE guild_relations SET peace_requested = ? WHERE guild_id = ? AND target_guild_id = ?")) {
            ps.setInt(1, requested ? 1 : 0);
            ps.setString(2, guildId.toString());
            ps.setString(3, targetGuildId.toString());
            ps.executeUpdate();
        }
    }

    public synchronized GuildVote createVote(
            UUID guildId,
            GuildVoteAction action,
            GuildRole voterRole,
            UUID initiatorUuid,
            String initiatorName,
            String targetKey,
            String payload,
            String description,
            java.util.Set<UUID> eligibleVoters,
            long createdAt,
            long expiresAt
    ) throws SQLException {
        boolean oldAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            int voteId;
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO guild_votes (guild_id, action, voter_role, initiator_uuid, initiator_name, target_key, payload, description, created_at, expires_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, guildId.toString());
                ps.setString(2, action.name());
                ps.setString(3, voterRole.name());
                ps.setString(4, initiatorUuid.toString());
                ps.setString(5, initiatorName);
                ps.setString(6, targetKey);
                ps.setString(7, payload);
                ps.setString(8, description);
                ps.setLong(9, createdAt);
                ps.setLong(10, expiresAt);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (!keys.next()) {
                        throw new SQLException("Falha ao obter ID da votacao.");
                    }
                    voteId = keys.getInt(1);
                }
            }

            try (PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO guild_vote_eligible (vote_id, player_uuid) VALUES (?, ?)")) {
                for (UUID voter : eligibleVoters) {
                    ps.setInt(1, voteId);
                    ps.setString(2, voter.toString());
                    ps.addBatch();
                }
                ps.executeBatch();
            }

            Map<UUID, Boolean> initialBallots = new HashMap<>();
            if (eligibleVoters.contains(initiatorUuid)) {
                initialBallots.put(initiatorUuid, Boolean.TRUE);
                try (PreparedStatement ps = connection.prepareStatement(
                        "INSERT INTO guild_vote_ballots (vote_id, player_uuid, approve) VALUES (?, ?, 1)")) {
                    ps.setInt(1, voteId);
                    ps.setString(2, initiatorUuid.toString());
                    ps.executeUpdate();
                }
            }

            connection.commit();
            return new GuildVote(voteId, guildId, action, voterRole, initiatorUuid, initiatorName,
                    targetKey, payload, description, eligibleVoters, initialBallots, createdAt, expiresAt);
        } catch (SQLException ex) {
            connection.rollback();
            throw ex;
        } finally {
            connection.setAutoCommit(oldAutoCommit);
        }
    }

    public synchronized List<GuildVote> loadAllVotes() throws SQLException {
        Map<Integer, java.util.Set<UUID>> eligibleMap = new HashMap<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT vote_id, player_uuid FROM guild_vote_eligible")) {
            while (rs.next()) {
                eligibleMap.computeIfAbsent(rs.getInt("vote_id"), ignored -> new java.util.HashSet<>())
                        .add(UUID.fromString(rs.getString("player_uuid")));
            }
        }

        Map<Integer, Map<UUID, Boolean>> ballotsMap = new HashMap<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT vote_id, player_uuid, approve FROM guild_vote_ballots")) {
            while (rs.next()) {
                ballotsMap.computeIfAbsent(rs.getInt("vote_id"), ignored -> new HashMap<>())
                        .put(UUID.fromString(rs.getString("player_uuid")), rs.getInt("approve") != 0);
            }
        }

        List<GuildVote> votes = new ArrayList<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT id, guild_id, action, voter_role, initiator_uuid, initiator_name, target_key, payload, description, created_at, expires_at FROM guild_votes")) {
            while (rs.next()) {
                int id = rs.getInt("id");
                UUID guildId = UUID.fromString(rs.getString("guild_id"));
                GuildVoteAction action = GuildVoteAction.fromName(rs.getString("action"));
                if (action == null) {
                    continue;
                }
                GuildRole voterRole = GuildRole.fromNameOrDefault(rs.getString("voter_role"));
                UUID initiatorUuid = UUID.fromString(rs.getString("initiator_uuid"));
                String initiatorName = rs.getString("initiator_name");
                String targetKey = rs.getString("target_key");
                String payload = rs.getString("payload");
                String description = rs.getString("description");
                long createdAt = rs.getLong("created_at");
                long expiresAt = rs.getLong("expires_at");
                votes.add(new GuildVote(
                        id, guildId, action, voterRole, initiatorUuid, initiatorName,
                        targetKey, payload, description,
                        eligibleMap.getOrDefault(id, java.util.Set.of()),
                        ballotsMap.getOrDefault(id, Map.of()),
                        createdAt, expiresAt
                ));
            }
        }
        return votes;
    }

    public synchronized void upsertVoteBallot(int voteId, UUID playerUuid, boolean approve) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("""
                INSERT INTO guild_vote_ballots (vote_id, player_uuid, approve)
                VALUES (?, ?, ?)
                ON CONFLICT(vote_id, player_uuid) DO UPDATE SET
                    approve = excluded.approve
                """)) {
            ps.setInt(1, voteId);
            ps.setString(2, playerUuid.toString());
            ps.setInt(3, approve ? 1 : 0);
            ps.executeUpdate();
        }
    }

    public synchronized void syncVoteEligibleAndBallots(GuildVote vote) throws SQLException {
        boolean oldAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            try (PreparedStatement ps = connection.prepareStatement("DELETE FROM guild_vote_eligible WHERE vote_id = ?")) {
                ps.setInt(1, vote.getId());
                ps.executeUpdate();
            }
            try (PreparedStatement ps = connection.prepareStatement("INSERT INTO guild_vote_eligible (vote_id, player_uuid) VALUES (?, ?)")) {
                for (UUID voter : vote.getEligibleVoters()) {
                    ps.setInt(1, vote.getId());
                    ps.setString(2, voter.toString());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            try (PreparedStatement ps = connection.prepareStatement("DELETE FROM guild_vote_ballots WHERE vote_id = ?")) {
                ps.setInt(1, vote.getId());
                ps.executeUpdate();
            }
            try (PreparedStatement ps = connection.prepareStatement("INSERT INTO guild_vote_ballots (vote_id, player_uuid, approve) VALUES (?, ?, ?)")) {
                for (Map.Entry<UUID, Boolean> entry : vote.getBallots().entrySet()) {
                    ps.setInt(1, vote.getId());
                    ps.setString(2, entry.getKey().toString());
                    ps.setInt(3, Boolean.TRUE.equals(entry.getValue()) ? 1 : 0);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            connection.commit();
        } catch (SQLException ex) {
            connection.rollback();
            throw ex;
        } finally {
            connection.setAutoCommit(oldAutoCommit);
        }
    }

    public synchronized void deleteVote(int voteId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM guild_votes WHERE id = ?")) {
            ps.setInt(1, voteId);
            ps.executeUpdate();
        }
    }

    public synchronized Map<UUID, Map<UUID, GuildFunctionRequest>> loadAllFunctionRequests() throws SQLException {
        Map<UUID, Map<UUID, GuildFunctionRequest>> result = new HashMap<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT player_uuid, guild_id, player_name, requested_function, requested_at FROM guild_function_requests")) {
            while (rs.next()) {
                UUID playerUuid = UUID.fromString(rs.getString("player_uuid"));
                UUID guildId = UUID.fromString(rs.getString("guild_id"));
                String playerName = rs.getString("player_name");
                GuildFunction requestedFunction = GuildFunction.fromNameOrDefault(rs.getString("requested_function"));
                long requestedAt = rs.getLong("requested_at");
                GuildFunctionRequest req = new GuildFunctionRequest(playerUuid, guildId, playerName, requestedFunction, requestedAt);
                result.computeIfAbsent(guildId, ignored -> new HashMap<>()).put(playerUuid, req);
            }
        }
        return result;
    }

    public synchronized void upsertFunctionRequest(GuildFunctionRequest request) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("""
                INSERT INTO guild_function_requests (player_uuid, guild_id, player_name, requested_function, requested_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT(player_uuid) DO UPDATE SET
                    guild_id = excluded.guild_id,
                    player_name = excluded.player_name,
                    requested_function = excluded.requested_function,
                    requested_at = excluded.requested_at
                """)) {
            ps.setString(1, request.playerUuid().toString());
            ps.setString(2, request.guildId().toString());
            ps.setString(3, request.playerName());
            ps.setString(4, request.requestedFunction().name());
            ps.setLong(5, request.requestedAt());
            ps.executeUpdate();
        }
    }

    public synchronized void deleteFunctionRequest(UUID playerUuid) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "DELETE FROM guild_function_requests WHERE player_uuid = ?")) {
            ps.setString(1, playerUuid.toString());
            ps.executeUpdate();
        }
    }

    public synchronized void close() {
        writeExecutor.shutdown();
        try {
            if (!writeExecutor.awaitTermination(10, TimeUnit.SECONDS)) {
                writeExecutor.shutdownNow();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            writeExecutor.shutdownNow();
        }
        if (connection != null) {
            try {
                connection.close();
            } catch (SQLException ignored) {
            }
            connection = null;
        }
    }
}
