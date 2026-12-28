package com.lostguilds.model;

import java.util.UUID;

public final class GuildMember {
    private final UUID uuid;
    private String lastKnownName;
    private GuildRole role;
    private GuildFunction functionRole;
    private final long joinedAt;

    public GuildMember(UUID uuid, String lastKnownName, GuildRole role, long joinedAt) {
        this(uuid, lastKnownName, role, GuildFunction.NONE, joinedAt);
    }

    public GuildMember(UUID uuid, String lastKnownName, GuildRole role, GuildFunction functionRole, long joinedAt) {
        this.uuid = uuid;
        this.lastKnownName = lastKnownName;
        this.role = role;
        this.functionRole = functionRole != null ? functionRole : GuildFunction.NONE;
        this.joinedAt = joinedAt;
    }

    public UUID getUuid() {
        return uuid;
    }

    public String getLastKnownName() {
        return lastKnownName;
    }

    public void setLastKnownName(String lastKnownName) {
        this.lastKnownName = lastKnownName;
    }

    public GuildRole getRole() {
        return role;
    }

    public void setRole(GuildRole role) {
        this.role = role;
    }

    public GuildFunction getFunctionRole() {
        return functionRole;
    }

    public void setFunctionRole(GuildFunction functionRole) {
        this.functionRole = functionRole != null ? functionRole : GuildFunction.NONE;
    }

    public long getJoinedAt() {
        return joinedAt;
    }
}
