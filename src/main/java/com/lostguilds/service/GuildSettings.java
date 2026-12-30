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
        int functionChangeCooldownSeconds,
        boolean sggVotingEnabled,
        int sggVoteExpirationMinutes,
        boolean sggRequireVoteForLeaderActions,
        boolean sggRequireVoteForOfficerActions,
        boolean sggWarEnabled,
        boolean sggWarAnnounceGlobal,
        boolean sggWarAllowOnAllies
) {
    public GuildSettings(
            int minNameLength,
            int maxNameLength,
            int minTagLength,
            int maxTagLength,
            int maxMembers,
            int inviteExpireSeconds
    ) {
        this(minNameLength, maxNameLength, minTagLength, maxTagLength, maxMembers, inviteExpireSeconds,
                true, 100, true, 0, true, 30, true, true, true, true, false);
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
                baseProtectionEnabled, baseProtectionRadius, preventOverlappingHomes, 0,
                true, 30, true, true, true, true, false);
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
            boolean preventOverlappingHomes,
            int functionChangeCooldownSeconds
    ) {
        this(minNameLength, maxNameLength, minTagLength, maxTagLength, maxMembers, inviteExpireSeconds,
                baseProtectionEnabled, baseProtectionRadius, preventOverlappingHomes, functionChangeCooldownSeconds,
                true, 30, true, true, true, true, false);
    }

    public static GuildSettings defaults() {
        return new GuildSettings(3, 24, 2, 5, 30, 120, true, 100, true, 0,
                true, 30, true, true, true, true, false);
    }
}
