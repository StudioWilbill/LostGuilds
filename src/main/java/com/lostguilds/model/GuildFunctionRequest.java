package com.lostguilds.model;

import java.util.UUID;

public record GuildFunctionRequest(
        UUID playerUuid,
        UUID guildId,
        String playerName,
        GuildFunction requestedFunction,
        long requestedAt
) {
}
