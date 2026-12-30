package com.lostguilds.model;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class GuildVote {
    private final int id;
    private final UUID guildId;
    private final GuildVoteAction action;
    private final GuildRole voterRole;
    private final UUID initiatorUuid;
    private final String initiatorName;
    private final String targetKey;
    private final String payload;
    private final String description;
    private final Set<UUID> eligibleVoters;
    private final Map<UUID, Boolean> ballots;
    private final long createdAt;
    private final long expiresAt;

    public GuildVote(
            int id,
            UUID guildId,
            GuildVoteAction action,
            GuildRole voterRole,
            UUID initiatorUuid,
            String initiatorName,
            String targetKey,
            String payload,
            String description,
            Set<UUID> eligibleVoters,
            Map<UUID, Boolean> ballots,
            long createdAt,
            long expiresAt
    ) {
        this.id = id;
        this.guildId = guildId;
        this.action = action;
        this.voterRole = voterRole;
        this.initiatorUuid = initiatorUuid;
        this.initiatorName = initiatorName;
        this.targetKey = targetKey;
        this.payload = payload;
        this.description = description;
        this.eligibleVoters = ConcurrentHashMap.newKeySet();
        if (eligibleVoters != null) {
            this.eligibleVoters.addAll(eligibleVoters);
        }
        this.ballots = new ConcurrentHashMap<>();
        if (ballots != null) {
            this.ballots.putAll(ballots);
        }
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public int getId() {
        return id;
    }

    public UUID getGuildId() {
        return guildId;
    }

    public GuildVoteAction getAction() {
        return action;
    }

    public GuildRole getVoterRole() {
        return voterRole;
    }

    public UUID getInitiatorUuid() {
        return initiatorUuid;
    }

    public String getInitiatorName() {
        return initiatorName;
    }

    public String getTargetKey() {
        return targetKey;
    }

    public String getPayload() {
        return payload;
    }

    public String getDescription() {
        return description;
    }

    public Set<UUID> getEligibleVoters() {
        return Collections.unmodifiableSet(eligibleVoters);
    }

    public Map<UUID, Boolean> getBallots() {
        return Collections.unmodifiableMap(ballots);
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public long getExpiresAt() {
        return expiresAt;
    }

    public boolean isEligible(UUID playerUuid) {
        return eligibleVoters.contains(playerUuid);
    }

    public Boolean getBallot(UUID playerUuid) {
        return ballots.get(playerUuid);
    }

    public void castVote(UUID playerUuid, boolean approve) {
        if (eligibleVoters.contains(playerUuid)) {
            ballots.put(playerUuid, approve);
        }
    }

    public void syncEligibleVoters(Set<UUID> currentEligible) {
        eligibleVoters.clear();
        eligibleVoters.addAll(currentEligible);
        ballots.keySet().removeIf(uuid -> !eligibleVoters.contains(uuid));
    }

    public int getTotalEligible() {
        return eligibleVoters.size();
    }

    public int getYesCount() {
        int count = 0;
        for (UUID voter : eligibleVoters) {
            if (Boolean.TRUE.equals(ballots.get(voter))) {
                count++;
            }
        }
        return count;
    }

    public int getNoCount() {
        int count = 0;
        for (UUID voter : eligibleVoters) {
            if (Boolean.FALSE.equals(ballots.get(voter))) {
                count++;
            }
        }
        return count;
    }

    public boolean isApproved() {
        int total = getTotalEligible();
        return total > 0 && getYesCount() > (total / 2);
    }

    public boolean isRejected() {
        int total = getTotalEligible();
        if (total <= 0) {
            return true;
        }
        int rejectThreshold = (int) Math.ceil(total / 2.0);
        return getNoCount() >= rejectThreshold;
    }

    public boolean isExpired(long now) {
        return now >= expiresAt;
    }
}
