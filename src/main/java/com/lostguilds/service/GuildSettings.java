package com.lostguilds.service;

public record GuildSettings(
        int minNameLength,
        int maxNameLength,
        int minTagLength,
        int maxTagLength,
        int maxMembers,
        int inviteExpireSeconds,
        boolean baseProtectionEnabled,
        int baseProtectionRadius,
        boolean preventOverlappingHomes,
        int functionChangeCooldownSeconds
) {
    public GuildSettings(
            int minNameLength,
            int maxNameLength,
            int minTagLength,
            int maxTagLength,
            int maxMembers,
            int inviteExpireSeconds
    ) {
        this(minNameLength, maxNameLength, minTagLength, maxTagLength, maxMembers, inviteExpireSeconds, true, 100, true, 0);
    }

    public GuildSettings(
            int minNameLength,
            int maxNameLength,
            int minTagLength,
            int maxTagLength,
            int maxMembers,
            int inviteExpireSeconds,
            boolean baseProtectionEnabled,
            int baseProtectionRadius,
            boolean preventOverlappingHomes
    ) {
        this(minNameLength, maxNameLength, minTagLength, maxTagLength, maxMembers, inviteExpireSeconds,
                baseProtectionEnabled, baseProtectionRadius, preventOverlappingHomes, 0);
    }

    public static GuildSettings defaults() {
        return new GuildSettings(3, 24, 2, 5, 30, 120, true, 100, true, 0);
    }
}
