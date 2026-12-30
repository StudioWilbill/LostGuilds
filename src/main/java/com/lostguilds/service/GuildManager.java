package com.lostguilds.service;

import com.lostguilds.model.AllyRequest;
import com.lostguilds.model.Guild;
import com.lostguilds.model.GuildColor;
import com.lostguilds.model.GuildFunction;
import com.lostguilds.model.GuildFunctionRequest;
import com.lostguilds.model.GuildHome;
import com.lostguilds.model.GuildInvite;
import com.lostguilds.model.GuildMember;
import com.lostguilds.model.GuildRelationType;
import com.lostguilds.model.GuildRole;
import com.lostguilds.model.GuildType;
import com.lostguilds.model.GuildVote;
import com.lostguilds.model.GuildVoteAction;
import com.lostguilds.storage.GuildStorage;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;

public final class GuildManager {
    private static final Pattern NAME_PATTERN = Pattern.compile("^[\\p{L}0-9 _-]+$");
    private static final Pattern TAG_PATTERN = Pattern.compile("^[A-Za-z0-9]+$");

    private final GuildStorage storage;
    private volatile GuildSettings settings;

    private final Map<UUID, Guild> guildsById = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> playerToGuild = new ConcurrentHashMap<>();
    private final Map<UUID, Map<UUID, GuildInvite>> pendingInvites = new ConcurrentHashMap<>();
    private final Map<UUID, Map<UUID, GuildRelationType>> relations = new ConcurrentHashMap<>();
    private final Map<UUID, Map<UUID, AllyRequest>> pendingAllyRequests = new ConcurrentHashMap<>();
    private final Map<UUID, Map<UUID, GuildFunctionRequest>> pendingFunctionRequests = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastFunctionChangeAt = new ConcurrentHashMap<>();
    private final Map<String, Map<UUID, GuildHome>> homesByWorld = new ConcurrentHashMap<>();
    private final Set<UUID> guildChatToggled = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Set<UUID>> peaceRequests = new ConcurrentHashMap<>();
    private final Map<UUID, Map<Integer, GuildVote>> activeVotes = new ConcurrentHashMap<>();
    private final Map<Integer, UUID> voteIdToGuild = new ConcurrentHashMap<>();

    @FunctionalInterface
    public interface GuildTypeChangeListener {
        void onTypeChanged(Guild guild, GuildType previousType, GuildType newType);
    }

    @FunctionalInterface
    public interface VoteEventListener {
        void onVoteEvent(Guild guild, GuildVote vote, boolean approved, String reason);
    }

    private Runnable onVisualUpdate = () -> {};
    private Consumer<UUID> onMemberRemoved = ignored -> {};
    private Consumer<UUID> onGuildDisbanded = ignored -> {};
    private Predicate<Guild> hasRemainingChestItems = ignored -> false;
    private GuildTypeChangeListener onTypeChanged = (g, prev, next) -> {};
    private Consumer<GuildVote> onVoteOpened = ignored -> {};
    private VoteEventListener onVoteConcluded = (g, v, approved, reason) -> {};
    private BiConsumer<Guild, Guild> onWarDeclared = (a, b) -> {};
    private BiConsumer<Guild, Guild> onPeaceSigned = (a, b) -> {};
    private BiConsumer<Guild, Guild> onPeaceRequested = (requester, target) -> {};
    private BiConsumer<UUID, GuildInvite> onInviteSent = (targetUuid, invite) -> {};
    private BiConsumer<Guild, GuildMember> onMemberKicked = (guild, target) -> {};
    private BiConsumer<Guild, GuildMember> onLeadershipTransferred = (guild, newLeader) -> {};
    private Consumer<Guild> onGuildDisbandedNotify = ignored -> {};
    private BiConsumer<Guild, Guild> onAllyRequested = (requester, target) -> {};
    private BiConsumer<Guild, Guild> onAllyFormed = (guildA, guildB) -> {};
    private BiConsumer<Guild, Guild> onRivalMarked = (actorGuild, targetGuild) -> {};
    private BiConsumer<Guild, String> onBannerChanged = (guild, bannerData) -> {};
    private BiConsumer<Guild, GuildHome> onHomeSet = (guild, home) -> {};

    public GuildManager(GuildStorage storage, GuildSettings settings) {
        this.storage = storage;
        this.settings = settings;
    }

    public void setOnVisualUpdate(Runnable onVisualUpdate) {
        this.onVisualUpdate = onVisualUpdate != null ? onVisualUpdate : () -> {};
    }

    public void setOnMemberRemoved(Consumer<UUID> onMemberRemoved) {
        this.onMemberRemoved = onMemberRemoved != null ? onMemberRemoved : ignored -> {};
    }

    public void setOnGuildDisbanded(Consumer<UUID> onGuildDisbanded) {
        this.onGuildDisbanded = onGuildDisbanded != null ? onGuildDisbanded : ignored -> {};
    }

    public void setHasRemainingChestItems(Predicate<Guild> hasRemainingChestItems) {
        this.hasRemainingChestItems = hasRemainingChestItems != null ? hasRemainingChestItems : ignored -> false;
    }

    public void setOnTypeChanged(GuildTypeChangeListener onTypeChanged) {
        this.onTypeChanged = onTypeChanged != null ? onTypeChanged : (g, prev, next) -> {};
    }

    public void setOnVoteOpened(Consumer<GuildVote> onVoteOpened) {
        this.onVoteOpened = onVoteOpened != null ? onVoteOpened : ignored -> {};
    }

    public void setOnVoteConcluded(VoteEventListener onVoteConcluded) {
        this.onVoteConcluded = onVoteConcluded != null ? onVoteConcluded : (g, v, approved, reason) -> {};
    }

    public void setOnWarDeclared(BiConsumer<Guild, Guild> onWarDeclared) {
        this.onWarDeclared = onWarDeclared != null ? onWarDeclared : (a, b) -> {};
    }

    public void setOnPeaceSigned(BiConsumer<Guild, Guild> onPeaceSigned) {
        this.onPeaceSigned = onPeaceSigned != null ? onPeaceSigned : (a, b) -> {};
    }

    public void setOnPeaceRequested(BiConsumer<Guild, Guild> onPeaceRequested) {
        this.onPeaceRequested = onPeaceRequested != null ? onPeaceRequested : (requester, target) -> {};
    }

    public void setOnInviteSent(BiConsumer<UUID, GuildInvite> onInviteSent) {
        this.onInviteSent = onInviteSent != null ? onInviteSent : (targetUuid, invite) -> {};
    }

    public void setOnMemberKicked(BiConsumer<Guild, GuildMember> onMemberKicked) {
        this.onMemberKicked = onMemberKicked != null ? onMemberKicked : (guild, target) -> {};
    }

    public void setOnLeadershipTransferred(BiConsumer<Guild, GuildMember> onLeadershipTransferred) {
        this.onLeadershipTransferred = onLeadershipTransferred != null ? onLeadershipTransferred : (guild, newLeader) -> {};
    }

    public void setOnGuildDisbandedNotify(Consumer<Guild> onGuildDisbandedNotify) {
        this.onGuildDisbandedNotify = onGuildDisbandedNotify != null ? onGuildDisbandedNotify : ignored -> {};
    }

    public void setOnAllyRequested(BiConsumer<Guild, Guild> onAllyRequested) {
        this.onAllyRequested = onAllyRequested != null ? onAllyRequested : (requester, target) -> {};
    }

    public void setOnAllyFormed(BiConsumer<Guild, Guild> onAllyFormed) {
        this.onAllyFormed = onAllyFormed != null ? onAllyFormed : (guildA, guildB) -> {};
    }

    public void setOnRivalMarked(BiConsumer<Guild, Guild> onRivalMarked) {
        this.onRivalMarked = onRivalMarked != null ? onRivalMarked : (actorGuild, targetGuild) -> {};
    }

    public void setOnBannerChanged(BiConsumer<Guild, String> onBannerChanged) {
        this.onBannerChanged = onBannerChanged != null ? onBannerChanged : (guild, bannerData) -> {};
    }

    public void setOnHomeSet(BiConsumer<Guild, GuildHome> onHomeSet) {
        this.onHomeSet = onHomeSet != null ? onHomeSet : (guild, home) -> {};
    }

    public void updateSettings(GuildSettings settings) {
        this.settings = settings;
    }

    public GuildSettings getSettings() {
        return settings;
    }

    public void load() throws SQLException {
        guildsById.clear();
        playerToGuild.clear();
        relations.clear();
        pendingAllyRequests.clear();
        pendingFunctionRequests.clear();
        homesByWorld.clear();
        peaceRequests.clear();
        activeVotes.clear();
        voteIdToGuild.clear();
        for (Guild guild : storage.loadAll()) {
            guild.recalculateType();
            if (guild.getType() == GuildType.ANARQUIA && !guild.isOpen()) {
                guild.setOpen(true);
                storage.updateGuild(guild);
            }
            guildsById.put(guild.getId(), guild);
            for (GuildMember member : guild.getMembers()) {
                playerToGuild.put(member.getUuid(), guild.getId());
            }
            if (guild.hasHome()) {
                cacheHome(guild.getId(), guild.getHome());
            }
        }
        for (Map.Entry<UUID, Map<UUID, GuildRelationType>> entry : storage.loadAllRelations().entrySet()) {
            relations.put(entry.getKey(), new ConcurrentHashMap<>(entry.getValue()));
        }
        for (Map.Entry<UUID, Map<UUID, GuildFunctionRequest>> entry : storage.loadAllFunctionRequests().entrySet()) {
            pendingFunctionRequests.put(entry.getKey(), new ConcurrentHashMap<>(entry.getValue()));
        }
        for (Map.Entry<UUID, Set<UUID>> entry : storage.loadAllPeaceRequests().entrySet()) {
            Set<UUID> set = ConcurrentHashMap.newKeySet();
            set.addAll(entry.getValue());
            peaceRequests.put(entry.getKey(), set);
        }
        for (GuildVote vote : storage.loadAllVotes()) {
            if (guildsById.containsKey(vote.getGuildId())) {
                activeVotes.computeIfAbsent(vote.getGuildId(), ignored -> new ConcurrentHashMap<>())
                        .put(vote.getId(), vote);
                voteIdToGuild.put(vote.getId(), vote.getGuildId());
            }
        }
    }

    public void refreshHomeCache() {
        homesByWorld.clear();
        for (Guild guild : guildsById.values()) {
            if (guild.hasHome()) {
                cacheHome(guild.getId(), guild.getHome());
            }
        }
    }

    private void cacheHome(UUID guildId, GuildHome home) {
        if (home == null || home.world() == null || home.world().isBlank()) {
            return;
        }
        homesByWorld
                .computeIfAbsent(home.world().toLowerCase(Locale.ROOT), ignored -> new ConcurrentHashMap<>())
                .put(guildId, home);
    }

    private void uncacheHome(UUID guildId, GuildHome previousHome) {
        if (previousHome == null || previousHome.world() == null) {
            return;
        }
        Map<UUID, GuildHome> worldHomes = homesByWorld.get(previousHome.world().toLowerCase(Locale.ROOT));
        if (worldHomes != null) {
            worldHomes.remove(guildId);
        }
    }

    public boolean isInsideOwnBase(UUID playerUuid, String worldName, int x, int z) {
        return getOwnBaseAt(playerUuid, worldName, x, z).isPresent();
    }

    public Optional<Guild> getOwnBaseAt(UUID playerUuid, String worldName, int x, int z) {
        if (playerUuid == null || worldName == null || worldName.isBlank()) {
            return Optional.empty();
        }
        Optional<Guild> guildOpt = getGuildOf(playerUuid);
        if (guildOpt.isEmpty()) {
            return Optional.empty();
        }
        Guild guild = guildOpt.get();
        if (!guild.hasHome()) {
            return Optional.empty();
        }
        GuildHome home = guild.getHome();
        int radius = settings.baseProtectionRadius();
        if (radius < 0 || home.world() == null || !home.world().equalsIgnoreCase(worldName)) {
            return Optional.empty();
        }
        if (Math.abs(x - home.x()) <= radius && Math.abs(z - home.z()) <= radius) {
            return Optional.of(guild);
        }
        return Optional.empty();
    }

    public Optional<Guild> getGuildProtecting(String worldName, int x, int z) {
        return getGuildProtecting(worldName, x, z, settings.baseProtectionRadius());
    }

    public Optional<Guild> getGuildProtecting(String worldName, int x, int z, int radius) {
        if (worldName == null || worldName.isBlank() || radius < 0) {
            return Optional.empty();
        }
        Map<UUID, GuildHome> worldHomes = homesByWorld.get(worldName.toLowerCase(Locale.ROOT));
        if (worldHomes == null || worldHomes.isEmpty()) {
            return Optional.empty();
        }
        for (Map.Entry<UUID, GuildHome> entry : worldHomes.entrySet()) {
            GuildHome home = entry.getValue();
            if (Math.abs(x - home.x()) <= radius && Math.abs(z - home.z()) <= radius) {
                Guild guild = guildsById.get(entry.getKey());
                if (guild != null) {
                    return Optional.of(guild);
                }
            }
        }
        return Optional.empty();
    }

    public Optional<Guild> getGuildById(UUID guildId) {
        return Optional.ofNullable(guildsById.get(guildId));
    }

    public Optional<Guild> getGuildOf(UUID playerUuid) {
        UUID guildId = playerToGuild.get(playerUuid);
        return guildId == null ? Optional.empty() : Optional.ofNullable(guildsById.get(guildId));
    }

    public Optional<Guild> findGuildByNameOrTag(String query) {
        if (query == null || query.isBlank()) {
            return Optional.empty();
        }
        String trimmed = query.trim();
        return guildsById.values().stream()
                .filter(g -> g.getTag().equalsIgnoreCase(trimmed) || g.getName().equalsIgnoreCase(trimmed))
                .findFirst();
    }

    public List<Guild> getAllGuilds() {
        return guildsById.values().stream()
                .sorted(Comparator.comparingInt(Guild::getMemberCount).reversed()
                        .thenComparing(Guild::getName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    public OperationResult<Guild> createGuild(UUID leaderUuid, String leaderName, String rawName, String rawTag, GuildColor color) {
        if (playerToGuild.containsKey(leaderUuid)) {
            return OperationResult.fail("Você já faz parte de uma guilda. Saia dela antes de criar outra.");
        }

        String name = rawName == null ? "" : rawName.trim();
        String tag = rawTag == null ? "" : rawTag.trim().toUpperCase(Locale.ROOT);
        GuildColor finalColor = color != null ? color : GuildColor.GOLD;

        String nameError = validateName(name, null);
        if (nameError != null) {
            return OperationResult.fail(nameError);
        }

        String tagError = validateTag(tag, null);
        if (tagError != null) {
            return OperationResult.fail(tagError);
        }

        long now = System.currentTimeMillis();
        Guild guild = new Guild(UUID.randomUUID(), name, tag, finalColor, now);
        GuildMember leader = new GuildMember(leaderUuid, leaderName, GuildRole.LEADER, now);
        guild.addMember(leader);

        try {
            storage.createGuild(guild, leader);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao salvar a guilda no banco de dados.");
        }

        guildsById.put(guild.getId(), guild);
        playerToGuild.put(leaderUuid, guild.getId());
        pendingInvites.remove(leaderUuid);
        onVisualUpdate.run();

        return OperationResult.ok("Guilda &f" + name + " &8[" + finalColor.getLegacyCode() + tag + "&8] &acriada com sucesso!", guild);
    }

    public OperationResult<GuildInvite> invitePlayer(UUID inviterUuid, String inviterName, UUID targetUuid, String targetName) {
        Optional<Guild> guildOpt = getGuildOf(inviterUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember inviter = guild.getMember(inviterUuid).orElse(null);
        if (inviter == null || !inviter.getRole().canInvite()) {
            return OperationResult.fail("Apenas o Líder ou Oficiais podem convidar jogadores.");
        }
        if (inviterUuid.equals(targetUuid)) {
            return OperationResult.fail("Você não pode convidar a si mesmo.");
        }
        if (playerToGuild.containsKey(targetUuid)) {
            return OperationResult.fail(targetName + " já faz parte de uma guilda.");
        }
        if (settings.maxMembers() > 0 && guild.getMemberCount() >= settings.maxMembers()) {
            return OperationResult.fail("A guilda já atingiu o limite máximo de " + settings.maxMembers() + " membros.");
        }

        if (inviter.getRole() == GuildRole.OFFICER && shouldRequireVote(guild, GuildRole.OFFICER)) {
            return openVote(guild, GuildRole.OFFICER, inviter, GuildVoteAction.INVITE_PLAYER,
                    targetUuid.toString(), targetUuid + ";" + targetName,
                    "Convidar " + targetName);
        }

        return executeInvitePlayer(guild, inviterUuid, inviterName, targetUuid, targetName);
    }

    private OperationResult<GuildInvite> executeInvitePlayer(Guild guild, UUID inviterUuid, String inviterName, UUID targetUuid, String targetName) {
        if (playerToGuild.containsKey(targetUuid)) {
            return OperationResult.fail(targetName + " já faz parte de uma guilda.");
        }
        if (settings.maxMembers() > 0 && guild.getMemberCount() >= settings.maxMembers()) {
            return OperationResult.fail("A guilda já atingiu o limite máximo de " + settings.maxMembers() + " membros.");
        }

        long expiresAt = System.currentTimeMillis() + (settings.inviteExpireSeconds() * 1000L);
        GuildInvite invite = new GuildInvite(
                guild.getId(),
                guild.getName(),
                guild.getTag(),
                guild.getColor(),
                inviterUuid,
                inviterName,
                expiresAt
        );
        pendingInvites.computeIfAbsent(targetUuid, ignored -> new ConcurrentHashMap<>())
                .put(guild.getId(), invite);
        onInviteSent.accept(targetUuid, invite);

        return OperationResult.ok("Convite enviado para &f" + targetName + "&a!", invite);
    }

    public List<GuildInvite> getPendingInvites(UUID playerUuid) {
        Map<UUID, GuildInvite> invites = pendingInvites.get(playerUuid);
        if (invites == null || invites.isEmpty()) {
            return List.of();
        }
        long now = System.currentTimeMillis();
        invites.values().removeIf(inv -> inv.isExpired(now) || !guildsById.containsKey(inv.guildId()));
        return new ArrayList<>(invites.values());
    }

    public OperationResult<Guild> acceptInvite(UUID playerUuid, String playerName, UUID guildId) {
        if (playerToGuild.containsKey(playerUuid)) {
            return OperationResult.fail("Você já está em uma guilda.");
        }

        List<GuildInvite> invites = getPendingInvites(playerUuid);
        GuildInvite invite;
        if (guildId != null) {
            invite = invites.stream().filter(i -> i.guildId().equals(guildId)).findFirst().orElse(null);
        } else {
            invite = invites.isEmpty() ? null : invites.get(0);
        }

        if (invite == null) {
            return OperationResult.fail("Você não tem nenhum convite pendente dessa guilda.");
        }

        Guild guild = guildsById.get(invite.guildId());
        if (guild == null) {
            return OperationResult.fail("Essa guilda não existe mais.");
        }
        if (settings.maxMembers() > 0 && guild.getMemberCount() >= settings.maxMembers()) {
            return OperationResult.fail("A guilda atingiu o limite máximo de membros.");
        }

        GuildMember member = new GuildMember(playerUuid, playerName, GuildRole.MEMBER, System.currentTimeMillis());
        try {
            storage.upsertMember(guild.getId(), member);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao entrar na guilda.");
        }

        GuildType previousType = guild.getType();
        guild.addMember(member);
        playerToGuild.put(playerUuid, guild.getId());
        pendingInvites.remove(playerUuid);
        handleTypeTransition(guild, previousType);
        onVisualUpdate.run();

        return OperationResult.ok("Você entrou na guilda &f" + guild.getName() + " &8[" + guild.getColor().getLegacyCode() + guild.getTag() + "&8]&a!", guild);
    }

    public OperationResult<Guild> joinOpenGuild(UUID playerUuid, String playerName, UUID guildId) {
        if (playerToGuild.containsKey(playerUuid)) {
            return OperationResult.fail("Você já está em uma guilda.");
        }
        Guild guild = guildsById.get(guildId);
        if (guild == null) {
            return OperationResult.fail("Guilda não encontrada.");
        }
        if (!guild.isOpen()) {
            return OperationResult.fail("Esta guilda é fechada. Você precisa de um convite para entrar.");
        }
        if (settings.maxMembers() > 0 && guild.getMemberCount() >= settings.maxMembers()) {
            return OperationResult.fail("A guilda atingiu o limite máximo de membros.");
        }

        GuildMember member = new GuildMember(playerUuid, playerName, GuildRole.MEMBER, System.currentTimeMillis());
        try {
            storage.upsertMember(guild.getId(), member);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao entrar na guilda.");
        }

        GuildType previousType = guild.getType();
        guild.addMember(member);
        playerToGuild.put(playerUuid, guild.getId());
        pendingInvites.remove(playerUuid);
        handleTypeTransition(guild, previousType);
        onVisualUpdate.run();

        return OperationResult.ok("Você entrou na guilda aberta &f" + guild.getName() + " &8[" + guild.getColor().getLegacyCode() + guild.getTag() + "&8]&a!", guild);
    }

    public OperationResult<Guild> setGuildOpen(UUID actorUuid, boolean open) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember actor = guild.getMember(actorUuid).orElse(null);
        if (!hasGuildAuthority(guild, actor)) {
            return OperationResult.fail("Você não tem autoridade para alterar a entrada aberta da guilda.");
        }
        if (guild.getType() == GuildType.ANARQUIA && !open) {
            return OperationResult.fail("Guildas em Anarquia permanecem abertas automaticamente.");
        }
        if (guild.isOpen() == open) {
            return OperationResult.fail(open ? "A guilda já está aberta." : "A guilda já está fechada.");
        }

        if (shouldRequireVote(guild, actor.getRole())) {
            return openVote(guild, actor.getRole(), actor, GuildVoteAction.SET_OPEN,
                    "open", Boolean.toString(open),
                    open ? "Abrir entrada livre da guilda" : "Fechar entrada livre da guilda");
        }

        return executeSetGuildOpen(guild, open);
    }

    private OperationResult<Guild> executeSetGuildOpen(Guild guild, boolean open) {
        if (guild.getType() == GuildType.ANARQUIA && !open) {
            return OperationResult.fail("Guildas em Anarquia permanecem abertas automaticamente.");
        }
        boolean previous = guild.isOpen();
        guild.setOpen(open);
        try {
            storage.updateGuild(guild);
        } catch (SQLException ex) {
            guild.setOpen(previous);
            return OperationResult.fail("Erro ao atualizar configuração da guilda.");
        }

        return OperationResult.ok(
                open ? "Guilda &aABERTA&f! Qualquer jogador pode entrar sem convite."
                        : "Guilda &cFECHADA&f! Agora é necessário convite para entrar.",
                guild
        );
    }

    public OperationResult<Guild> toggleGuildOpen(UUID actorUuid) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        return setGuildOpen(actorUuid, !guildOpt.get().isOpen());
    }

    public OperationResult<Void> declineInvite(UUID playerUuid, UUID guildId) {
        Map<UUID, GuildInvite> invites = pendingInvites.get(playerUuid);
        if (invites == null || invites.isEmpty()) {
            return OperationResult.fail("Você não possui convites pendentes.");
        }
        if (guildId == null) {
            invites.clear();
            return OperationResult.ok("Todos os convites foram recusados.");
        }
        GuildInvite removed = invites.remove(guildId);
        if (removed == null) {
            return OperationResult.fail("Convite não encontrado.");
        }
        return OperationResult.ok("Convite da guilda &f" + removed.guildName() + " &erecusado.");
    }

    public OperationResult<Guild> leaveGuild(UUID playerUuid) {
        Optional<Guild> guildOpt = getGuildOf(playerUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember member = guild.getMember(playerUuid).orElse(null);
        if (member == null) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        if (guild.getMemberCount() <= 1) {
            return disbandGuildInternal(guild, true);
        }
        if (member.getRole() == GuildRole.LEADER && guild.getLeaderCount() <= 1) {
            return OperationResult.fail("Você é o único Líder! Transfira a liderança, promova outro Líder ou desfaça a guilda.");
        }

        onMemberRemoved.accept(playerUuid);

        try {
            storage.removeMember(playerUuid);
            storage.deleteFunctionRequest(playerUuid);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao sair da guilda.");
        }

        GuildType previousType = guild.getType();
        guild.removeMember(playerUuid);
        playerToGuild.remove(playerUuid);
        guildChatToggled.remove(playerUuid);
        removePendingFunctionRequestFromCache(guild.getId(), playerUuid);
        handleTypeTransition(guild, previousType);
        reevaluateVotesOnMemberChange(guild);
        onVisualUpdate.run();

        return OperationResult.ok("Você saiu da guilda &f" + guild.getName() + "&e.", guild);
    }

    public OperationResult<Guild> disbandGuild(UUID actorUuid) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember actor = guild.getMember(actorUuid).orElse(null);
        if (!hasGuildAuthority(guild, actor)) {
            return OperationResult.fail("Apenas o Líder pode desfazer a guilda.");
        }
        if (hasRemainingChestItems.test(guild)) {
            return OperationResult.fail("Esvazie o baú da guilda (/guild chest) antes de desfazer a guilda!");
        }
        if (shouldRequireVote(guild, actor.getRole())) {
            return openVote(guild, actor.getRole(), actor, GuildVoteAction.DISBAND_GUILD,
                    "disband", "", "Desfazer a guilda " + guild.getName());
        }
        return disbandGuildInternal(guild, false);
    }

    private OperationResult<Guild> disbandGuildInternal(Guild guild, boolean leavingLastMember) {
        if (hasRemainingChestItems.test(guild)) {
            return OperationResult.fail("Esvazie o baú da guilda (/guild chest) antes de desfazer a guilda!");
        }

        onGuildDisbanded.accept(guild.getId());

        try {
            storage.deleteGuild(guild.getId());
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao desfazer a guilda.");
        }

        guildsById.remove(guild.getId());
        uncacheHome(guild.getId(), guild.getHome());
        relations.remove(guild.getId());
        relations.values().forEach(map -> map.remove(guild.getId()));
        pendingAllyRequests.remove(guild.getId());
        pendingAllyRequests.values().forEach(map -> map.remove(guild.getId()));
        pendingFunctionRequests.remove(guild.getId());
        peaceRequests.remove(guild.getId());
        peaceRequests.values().forEach(set -> set.remove(guild.getId()));
        Map<Integer, GuildVote> removedVotes = activeVotes.remove(guild.getId());
        if (removedVotes != null) {
            removedVotes.keySet().forEach(voteIdToGuild::remove);
        }
        for (GuildMember m : guild.getMembers()) {
            playerToGuild.remove(m.getUuid());
            guildChatToggled.remove(m.getUuid());
        }
        onVisualUpdate.run();

        String msg = leavingLastMember
                ? "Você saiu e a guilda &f" + guild.getName() + " &cfoi desfeita por ficar sem membros."
                : "A guilda &f" + guild.getName() + " &cfoi desfeita.";
        if (!leavingLastMember) {
            onGuildDisbandedNotify.accept(guild);
        }
        return OperationResult.ok(msg, guild);
    }

    public OperationResult<GuildMember> kickMember(UUID actorUuid, UUID targetUuid) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember actor = guild.getMember(actorUuid).orElse(null);
        GuildMember target = guild.getMember(targetUuid).orElse(null);
        if (actor == null || target == null) {
            return OperationResult.fail("Jogador não encontrado na sua guilda.");
        }
        if (actorUuid.equals(targetUuid)) {
            return OperationResult.fail("Use a opção de sair para deixar a guilda.");
        }
        boolean hasLeaderlessAuthority = guild.getLeaderCount() == 0 && hasGuildAuthority(guild, actor);
        if (!actor.getRole().canKick(target.getRole()) && !hasLeaderlessAuthority) {
            return OperationResult.fail("Você não tem permissão para expulsar esse membro.");
        }

        if (shouldRequireVote(guild, actor.getRole())) {
            return openVote(guild, actor.getRole(), actor, GuildVoteAction.KICK_MEMBER,
                    targetUuid.toString(), targetUuid.toString(),
                    "Expulsar " + target.getLastKnownName());
        }

        return executeKickMember(guild, target);
    }

    private OperationResult<GuildMember> executeKickMember(Guild guild, GuildMember target) {
        UUID targetUuid = target.getUuid();
        if (!guild.hasMember(targetUuid)) {
            return OperationResult.fail("Jogador não encontrado na sua guilda.");
        }

        onMemberRemoved.accept(targetUuid);

        try {
            storage.removeMember(targetUuid);
            storage.deleteFunctionRequest(targetUuid);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao expulsar o membro.");
        }

        GuildType previousType = guild.getType();
        guild.removeMember(targetUuid);
        playerToGuild.remove(targetUuid);
        guildChatToggled.remove(targetUuid);
        removePendingFunctionRequestFromCache(guild.getId(), targetUuid);
        handleTypeTransition(guild, previousType);
        reevaluateVotesOnMemberChange(guild);
        onVisualUpdate.run();
        onMemberKicked.accept(guild, target);

        return OperationResult.ok("&f" + target.getLastKnownName() + " &cfoi expulso da guilda.", target);
    }

    public OperationResult<GuildMember> setMemberRole(UUID actorUuid, UUID targetUuid, GuildRole newRole) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember actor = guild.getMember(actorUuid).orElse(null);
        GuildMember target = guild.getMember(targetUuid).orElse(null);
        boolean isSelfOfficerDemote = actor != null
                && actorUuid.equals(targetUuid)
                && actor.getRole() == GuildRole.OFFICER
                && newRole == GuildRole.MEMBER;
        boolean hasAuthority = hasGuildAuthority(guild, actor);
        if (actor == null || (!hasAuthority && !isSelfOfficerDemote)) {
            return OperationResult.fail("Apenas o Líder pode alterar cargos.");
        }
        if (target == null) {
            return OperationResult.fail("Jogador não encontrado na sua guilda.");
        }
        if (target.getRole() == newRole) {
            return OperationResult.fail(target.getLastKnownName() + " já possui o cargo " + newRole.getDisplayName() + ".");
        }

        if (!isSelfOfficerDemote && shouldRequireVote(guild, actor.getRole())) {
            GuildVoteAction action = newRole.getWeight() > target.getRole().getWeight()
                    ? GuildVoteAction.PROMOTE_MEMBER
                    : GuildVoteAction.DEMOTE_MEMBER;
            String verb = action == GuildVoteAction.PROMOTE_MEMBER ? "Promover " : "Rebaixar ";
            return openVote(guild, actor.getRole(), actor, action,
                    targetUuid.toString(), targetUuid + ";" + newRole.name(),
                    verb + target.getLastKnownName() + " para " + newRole.getDisplayName());
        }

        return executeSetMemberRole(guild, target, newRole);
    }

    private OperationResult<GuildMember> executeSetMemberRole(Guild guild, GuildMember target, GuildRole newRole) {
        GuildRole previousRole = target.getRole();
        GuildType previousType = guild.getType();
        target.setRole(newRole);
        try {
            storage.upsertMember(guild.getId(), target);
        } catch (SQLException ex) {
            target.setRole(previousRole);
            return OperationResult.fail("Erro ao atualizar cargo.");
        }

        handleTypeTransition(guild, previousType);
        reevaluateVotesOnMemberChange(guild);
        onVisualUpdate.run();
        return OperationResult.ok("Cargo de &f" + target.getLastKnownName() + " &aalterado para &f" + newRole.getDisplayName() + "&a.", target);
    }

    public GuildFunction getMemberFunction(UUID playerUuid) {
        return getGuildOf(playerUuid)
                .flatMap(g -> g.getMember(playerUuid))
                .map(GuildMember::getFunctionRole)
                .orElse(GuildFunction.NONE);
    }

    public List<GuildFunctionRequest> getPendingFunctionRequests(UUID guildId) {
        Map<UUID, GuildFunctionRequest> map = pendingFunctionRequests.get(guildId);
        if (map == null || map.isEmpty()) {
            return List.of();
        }
        return map.values().stream()
                .sorted(Comparator.comparingLong(GuildFunctionRequest::requestedAt))
                .toList();
    }

    public Optional<GuildFunctionRequest> getPendingFunctionRequest(UUID guildId, UUID playerUuid) {
        Map<UUID, GuildFunctionRequest> map = pendingFunctionRequests.get(guildId);
        if (map == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(map.get(playerUuid));
    }

    public OperationResult<GuildFunctionRequest> requestFunction(UUID playerUuid, GuildFunction requestedFunction) {
        Optional<Guild> guildOpt = getGuildOf(playerUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember member = guild.getMember(playerUuid).orElse(null);
        if (member == null) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        if (requestedFunction == null || requestedFunction == GuildFunction.NONE) {
            return OperationResult.fail("Escolha uma função válida para solicitar.");
        }
        if (member.getFunctionRole() == requestedFunction) {
            return OperationResult.fail("Você já possui a função &f" + requestedFunction.getDisplayName() + "&c.");
        }

        long cooldownRemaining = getFunctionCooldownRemainingSeconds(playerUuid);
        if (cooldownRemaining > 0) {
            return OperationResult.fail("Aguarde &f" + cooldownRemaining + "s &cantes de solicitar outra troca de função.");
        }

        GuildFunctionRequest req = new GuildFunctionRequest(
                playerUuid,
                guild.getId(),
                member.getLastKnownName(),
                requestedFunction,
                System.currentTimeMillis()
        );
        try {
            storage.upsertFunctionRequest(req);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao registrar solicitação de função.");
        }

        pendingFunctionRequests
                .computeIfAbsent(guild.getId(), ignored -> new ConcurrentHashMap<>())
                .put(playerUuid, req);

        return OperationResult.ok(
                "Solicitação de função &f" + requestedFunction.getDisplayName() + " &aenviada para o Líder da guilda!",
                req
        );
    }

    public OperationResult<GuildMember> setMemberFunction(UUID actorUuid, UUID targetUuid, GuildFunction newFunction) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember actor = guild.getMember(actorUuid).orElse(null);
        if (!hasGuildAuthority(guild, actor)) {
            return OperationResult.fail("Apenas o Líder pode definir ou alterar funções.");
        }
        GuildMember target = guild.getMember(targetUuid).orElse(null);
        if (target == null) {
            return OperationResult.fail("Jogador não encontrado na sua guilda.");
        }

        GuildFunction finalFunc = newFunction != null ? newFunction : GuildFunction.NONE;
        if (target.getFunctionRole() == finalFunc) {
            return OperationResult.fail(target.getLastKnownName() + " já está com a função " + finalFunc.getDisplayName() + ".");
        }

        if (shouldRequireVote(guild, actor.getRole())) {
            return openVote(guild, actor.getRole(), actor, GuildVoteAction.SET_FUNCTION,
                    targetUuid.toString(), targetUuid + ";" + finalFunc.name(),
                    "Definir função de " + target.getLastKnownName() + " para " + finalFunc.getDisplayName());
        }

        return executeSetMemberFunction(guild, target, finalFunc);
    }

    private OperationResult<GuildMember> executeSetMemberFunction(Guild guild, GuildMember target, GuildFunction finalFunc) {
        UUID targetUuid = target.getUuid();
        GuildFunction previous = target.getFunctionRole();
        target.setFunctionRole(finalFunc);
        try {
            storage.upsertMember(guild.getId(), target);
            storage.deleteFunctionRequest(targetUuid);
        } catch (SQLException ex) {
            target.setFunctionRole(previous);
            return OperationResult.fail("Erro ao atualizar a função do membro.");
        }

        removePendingFunctionRequestFromCache(guild.getId(), targetUuid);
        lastFunctionChangeAt.put(targetUuid, System.currentTimeMillis());

        String msg = finalFunc == GuildFunction.NONE
                ? "Função de &f" + target.getLastKnownName() + " &eremovida."
                : "Função de &f" + target.getLastKnownName() + " &adefinida como &f" + finalFunc.getDisplayName() + "&a.";
        return OperationResult.ok(msg, target);
    }

    public OperationResult<GuildMember> approveFunctionRequest(UUID actorUuid, UUID targetUuid) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember actor = guild.getMember(actorUuid).orElse(null);
        if (!hasGuildAuthority(guild, actor)) {
            return OperationResult.fail("Apenas o Líder pode aprovar solicitações de função.");
        }
        GuildMember target = guild.getMember(targetUuid).orElse(null);
        if (target == null) {
            return OperationResult.fail("Jogador não encontrado na sua guilda.");
        }
        GuildFunctionRequest req = getPendingFunctionRequest(guild.getId(), targetUuid).orElse(null);
        if (req == null) {
            return OperationResult.fail("Não há solicitação de função pendente para &f" + target.getLastKnownName() + "&c.");
        }

        if (shouldRequireVote(guild, actor.getRole())) {
            return openVote(guild, actor.getRole(), actor, GuildVoteAction.APPROVE_FUNCTION,
                    targetUuid.toString(), targetUuid.toString(),
                    "Aprovar função " + req.requestedFunction().getDisplayName() + " para " + target.getLastKnownName());
        }

        return executeApproveFunctionRequest(guild, target, req);
    }

    private OperationResult<GuildMember> executeApproveFunctionRequest(Guild guild, GuildMember target, GuildFunctionRequest req) {
        UUID targetUuid = target.getUuid();
        GuildFunction previous = target.getFunctionRole();
        target.setFunctionRole(req.requestedFunction());
        try {
            storage.upsertMember(guild.getId(), target);
            storage.deleteFunctionRequest(targetUuid);
        } catch (SQLException ex) {
            target.setFunctionRole(previous);
            return OperationResult.fail("Erro ao aprovar solicitação de função.");
        }

        removePendingFunctionRequestFromCache(guild.getId(), targetUuid);
        lastFunctionChangeAt.put(targetUuid, System.currentTimeMillis());

        return OperationResult.ok(
                "Solicitação aprovada! &f" + target.getLastKnownName() + " &aagora é &f" + req.requestedFunction().getDisplayName() + "&a.",
                target
        );
    }

    public OperationResult<GuildFunctionRequest> rejectFunctionRequest(UUID actorUuid, UUID targetUuid) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember actor = guild.getMember(actorUuid).orElse(null);
        if (!hasGuildAuthority(guild, actor)) {
            return OperationResult.fail("Apenas o Líder pode recusar solicitações de função.");
        }
        GuildFunctionRequest req = getPendingFunctionRequest(guild.getId(), targetUuid).orElse(null);
        if (req == null) {
            return OperationResult.fail("Não há solicitação de função pendente para esse jogador.");
        }

        if (shouldRequireVote(guild, actor.getRole())) {
            return openVote(guild, actor.getRole(), actor, GuildVoteAction.REJECT_FUNCTION,
                    targetUuid.toString(), targetUuid.toString(),
                    "Recusar função de " + req.playerName());
        }

        return executeRejectFunctionRequest(guild, targetUuid, req);
    }

    private OperationResult<GuildFunctionRequest> executeRejectFunctionRequest(Guild guild, UUID targetUuid, GuildFunctionRequest req) {
        try {
            storage.deleteFunctionRequest(targetUuid);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao recusar solicitação de função.");
        }

        removePendingFunctionRequestFromCache(guild.getId(), targetUuid);
        return OperationResult.ok("Solicitação de função de &f" + req.playerName() + " &crecusada.", req);
    }

    public long getFunctionCooldownRemainingSeconds(UUID playerUuid) {
        int cooldownSeconds = settings.functionChangeCooldownSeconds();
        if (cooldownSeconds <= 0) {
            return 0;
        }
        Long last = lastFunctionChangeAt.get(playerUuid);
        if (last == null) {
            return 0;
        }
        long elapsedMs = System.currentTimeMillis() - last;
        long remainingMs = (cooldownSeconds * 1000L) - elapsedMs;
        return remainingMs > 0 ? (remainingMs + 999L) / 1000L : 0;
    }

    private void removePendingFunctionRequestFromCache(UUID guildId, UUID playerUuid) {
        Map<UUID, GuildFunctionRequest> map = pendingFunctionRequests.get(guildId);
        if (map != null) {
            map.remove(playerUuid);
        }
    }

    public OperationResult<GuildMember> transferLeadership(UUID actorUuid, UUID targetUuid) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember actor = guild.getMember(actorUuid).orElse(null);
        GuildMember target = guild.getMember(targetUuid).orElse(null);
        if (actor == null || actor.getRole() != GuildRole.LEADER) {
            return OperationResult.fail("Apenas o Líder pode transferir a liderança.");
        }
        if (target == null || actorUuid.equals(targetUuid)) {
            return OperationResult.fail("Escolha outro membro da guilda para receber a liderança.");
        }

        if (shouldRequireVote(guild, GuildRole.LEADER)) {
            return openVote(guild, GuildRole.LEADER, actor, GuildVoteAction.TRANSFER_LEADERSHIP,
                    targetUuid.toString(), actorUuid + ";" + targetUuid,
                    "Transferir liderança para " + target.getLastKnownName());
        }

        return executeTransferLeadership(guild, actor, target);
    }

    private OperationResult<GuildMember> executeTransferLeadership(Guild guild, GuildMember actor, GuildMember target) {
        GuildType previousType = guild.getType();
        actor.setRole(GuildRole.OFFICER);
        target.setRole(GuildRole.LEADER);
        try {
            storage.upsertMember(guild.getId(), actor);
            storage.upsertMember(guild.getId(), target);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao transferir liderança.");
        }

        handleTypeTransition(guild, previousType);
        reevaluateVotesOnMemberChange(guild);
        onLeadershipTransferred.accept(guild, target);
        return OperationResult.ok("Liderança transferida para &f" + target.getLastKnownName() + "&a!", target);
    }

    private void handleTypeTransition(Guild guild, GuildType previousType) {
        GuildType newType = guild.recalculateType();
        if (previousType == newType) {
            return;
        }
        if (newType == GuildType.ANARQUIA && !guild.isOpen()) {
            guild.setOpen(true);
            try {
                storage.updateGuild(guild);
            } catch (SQLException ignored) {
            }
        } else if (previousType == GuildType.ANARQUIA && newType != GuildType.ANARQUIA && guild.isOpen()) {
            guild.setOpen(false);
            try {
                storage.updateGuild(guild);
            } catch (SQLException ignored) {
            }
        }
        onTypeChanged.onTypeChanged(guild, previousType, newType);
    }

    public OperationResult<Guild> updateAppearance(UUID actorUuid, String newName, String newTag, GuildColor newColor) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember actor = guild.getMember(actorUuid).orElse(null);
        if (!hasGuildAuthority(guild, actor)) {
            return OperationResult.fail("Apenas o Líder pode personalizar o visual da guilda.");
        }

        String finalName = (newName == null || newName.isBlank()) ? guild.getName() : newName.trim();
        String finalTag = (newTag == null || newTag.isBlank()) ? guild.getTag() : newTag.trim().toUpperCase(Locale.ROOT);
        GuildColor finalColor = newColor != null ? newColor : guild.getColor();

        String nameError = validateName(finalName, guild.getId());
        if (nameError != null) {
            return OperationResult.fail(nameError);
        }
        String tagError = validateTag(finalTag, guild.getId());
        if (tagError != null) {
            return OperationResult.fail(tagError);
        }

        if (shouldRequireVote(guild, actor.getRole())) {
            return openVote(guild, actor.getRole(), actor, GuildVoteAction.UPDATE_APPEARANCE,
                    "appearance", finalName + "\n" + finalTag + "\n" + finalColor.name(),
                    "Alterar visual para [" + finalTag + "] " + finalName + " (" + finalColor.getDisplayName() + ")");
        }

        return executeUpdateAppearance(guild, finalName, finalTag, finalColor);
    }

    private OperationResult<Guild> executeUpdateAppearance(Guild guild, String finalName, String finalTag, GuildColor finalColor) {
        guild.setName(finalName);
        guild.setTag(finalTag);
        guild.setColor(finalColor);

        try {
            storage.updateGuild(guild);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao salvar alterações visuais.");
        }

        onVisualUpdate.run();
        return OperationResult.ok("Visual da guilda atualizado: &f" + finalName + " &8[" + finalColor.getLegacyCode() + finalTag + "&8]", guild);
    }

    public OperationResult<Guild> setBanner(UUID actorUuid, String bannerData) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember actor = guild.getMember(actorUuid).orElse(null);
        if (!hasGuildAuthority(guild, actor)) {
            return OperationResult.fail("Apenas o Líder pode definir a bandeira da guilda.");
        }
        if (bannerData == null || bannerData.isBlank()) {
            return OperationResult.fail("Bandeira inválida.");
        }

        if (shouldRequireVote(guild, actor.getRole())) {
            return openVote(guild, actor.getRole(), actor, GuildVoteAction.SET_BANNER,
                    "banner", bannerData, "Definir nova bandeira da guilda");
        }

        return executeSetBanner(guild, bannerData);
    }

    private OperationResult<Guild> executeSetBanner(Guild guild, String bannerData) {
        guild.setBannerData(bannerData);
        try {
            storage.updateGuild(guild);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao salvar a bandeira da guilda.");
        }

        onBannerChanged.accept(guild, bannerData);
        return OperationResult.ok("Bandeira da guilda &f" + guild.getName() + " &adefinida com sucesso!", guild);
    }

    public OperationResult<Guild> clearBanner(UUID actorUuid) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember actor = guild.getMember(actorUuid).orElse(null);
        if (!hasGuildAuthority(guild, actor)) {
            return OperationResult.fail("Apenas o Líder pode remover a bandeira da guilda.");
        }
        if (!guild.hasBanner()) {
            return OperationResult.fail("Sua guilda ainda não possui uma bandeira definida.");
        }

        if (shouldRequireVote(guild, actor.getRole())) {
            return openVote(guild, actor.getRole(), actor, GuildVoteAction.CLEAR_BANNER,
                    "banner", "", "Remover bandeira da guilda");
        }

        return executeClearBanner(guild);
    }

    private OperationResult<Guild> executeClearBanner(Guild guild) {
        guild.setBannerData(null);
        try {
            storage.updateGuild(guild);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao remover a bandeira da guilda.");
        }

        return OperationResult.ok("Bandeira da guilda removida.", guild);
    }

    public OperationResult<GuildHome> setHome(UUID actorUuid, GuildHome home) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember actor = guild.getMember(actorUuid).orElse(null);
        if (!hasGuildAuthority(guild, actor)) {
            return OperationResult.fail("Apenas o Líder pode marcar as coordenadas da base da guilda.");
        }
        if (home == null || home.world() == null || home.world().isBlank()) {
            return OperationResult.fail("Localização inválida.");
        }

        if (settings.baseProtectionEnabled() && settings.preventOverlappingHomes() && settings.baseProtectionRadius() > 0) {
            int radius = settings.baseProtectionRadius();
            Map<UUID, GuildHome> worldHomes = homesByWorld.get(home.world().toLowerCase(Locale.ROOT));
            if (worldHomes != null) {
                for (Map.Entry<UUID, GuildHome> entry : worldHomes.entrySet()) {
                    if (entry.getKey().equals(guild.getId())) {
                        continue;
                    }
                    GuildHome otherHome = entry.getValue();
                    if (Math.abs(home.x() - otherHome.x()) <= radius * 2
                            && Math.abs(home.z() - otherHome.z()) <= radius * 2) {
                        Guild otherGuild = guildsById.get(entry.getKey());
                        String otherName = otherGuild != null ? otherGuild.getName() : "outra guilda";
                        return OperationResult.fail(
                                "Não é possível marcar a base aqui: a área de proteção (raio de " + radius
                                        + " blocos) sobrepõe a base da guilda &f" + otherName + "&c."
                        );
                    }
                }
            }
        }

        if (shouldRequireVote(guild, actor.getRole())) {
            return openVote(guild, actor.getRole(), actor, GuildVoteAction.SET_HOME,
                    "home", home.world() + ";" + home.x() + ";" + home.y() + ";" + home.z(),
                    "Definir base em " + home.formatCoordinates());
        }

        return executeSetHome(guild, home);
    }

    private OperationResult<GuildHome> executeSetHome(Guild guild, GuildHome home) {
        GuildHome previousHome = guild.getHome();
        guild.setHome(home);
        try {
            storage.updateGuild(guild);
        } catch (SQLException ex) {
            guild.setHome(previousHome);
            return OperationResult.fail("Erro ao salvar as coordenadas da base.");
        }

        uncacheHome(guild.getId(), previousHome);
        cacheHome(guild.getId(), home);
        onHomeSet.accept(guild, home);
        return OperationResult.ok("Coordenadas da base definidas: &f" + home.formatCoordinates(), home);
    }

    public OperationResult<Void> clearHome(UUID actorUuid) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember actor = guild.getMember(actorUuid).orElse(null);
        if (!hasGuildAuthority(guild, actor)) {
            return OperationResult.fail("Apenas o Líder pode remover as coordenadas da base.");
        }
        if (!guild.hasHome()) {
            return OperationResult.fail("Sua guilda ainda não tem uma base marcada.");
        }

        if (shouldRequireVote(guild, actor.getRole())) {
            return openVote(guild, actor.getRole(), actor, GuildVoteAction.CLEAR_HOME,
                    "home", "", "Remover coordenadas da base");
        }

        return executeClearHome(guild);
    }

    private OperationResult<Void> executeClearHome(Guild guild) {
        GuildHome previousHome = guild.getHome();
        guild.setHome(null);
        try {
            storage.updateGuild(guild);
        } catch (SQLException ex) {
            guild.setHome(previousHome);
            return OperationResult.fail("Erro ao remover as coordenadas da base.");
        }

        uncacheHome(guild.getId(), previousHome);
        return OperationResult.ok("Coordenadas da base removidas.");
    }

    public GuildRelationType getRelation(UUID guildId, UUID targetGuildId) {
        if (guildId == null || targetGuildId == null || guildId.equals(targetGuildId)) {
            return GuildRelationType.NEUTRAL;
        }
        Map<UUID, GuildRelationType> map = relations.get(guildId);
        if (map == null) {
            return GuildRelationType.NEUTRAL;
        }
        return map.getOrDefault(targetGuildId, GuildRelationType.NEUTRAL);
    }

    public List<Guild> getRelatedGuilds(UUID guildId, GuildRelationType type) {
        Map<UUID, GuildRelationType> map = relations.get(guildId);
        if (map == null || map.isEmpty()) {
            return List.of();
        }
        return map.entrySet().stream()
                .filter(e -> e.getValue() == type)
                .map(e -> guildsById.get(e.getKey()))
                .filter(g -> g != null)
                .sorted(Comparator.comparing(Guild::getName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    public List<AllyRequest> getPendingAllyRequests(UUID guildId) {
        Map<UUID, AllyRequest> map = pendingAllyRequests.get(guildId);
        if (map == null || map.isEmpty()) {
            return List.of();
        }
        long now = System.currentTimeMillis();
        map.values().removeIf(req -> req.isExpired(now) || !guildsById.containsKey(req.requesterGuildId()));
        return new ArrayList<>(map.values());
    }

    public OperationResult<GuildRelationType> requestOrAcceptAlly(UUID actorUuid, UUID targetGuildId) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild own = guildOpt.get();
        GuildMember actor = own.getMember(actorUuid).orElse(null);
        boolean canDiplomacy = (actor != null && actor.getRole().canInvite()) || hasGuildAuthority(own, actor);
        if (!canDiplomacy) {
            return OperationResult.fail("Só o Líder ou Oficiais podem definir alianças.");
        }
        if (own.getId().equals(targetGuildId)) {
            return OperationResult.fail("Você não pode fazer aliança com a própria guilda.");
        }
        Guild target = guildsById.get(targetGuildId);
        if (target == null) {
            return OperationResult.fail("Guilda não encontrada.");
        }
        if (getRelation(own.getId(), target.getId()) == GuildRelationType.WAR) {
            return OperationResult.fail("Vocês estão em Guerra com " + target.getName() + "! Use /g paz " + target.getTag() + " para encerrar a guerra.");
        }
        if (getRelation(own.getId(), target.getId()) == GuildRelationType.ALLY) {
            return OperationResult.fail("Vocês já são aliados de " + target.getName() + ".");
        }

        // Se a outra guilda já mandou pedido para nós, aceita direto!
        boolean hasIncoming = getPendingAllyRequests(own.getId()).stream()
                .anyMatch(r -> r.requesterGuildId().equals(target.getId()));
        if (hasIncoming) {
            return acceptAlly(actorUuid, target.getId());
        }

        if (shouldRequireVote(own, actor.getRole())) {
            return openVote(own, actor.getRole(), actor, GuildVoteAction.REQUEST_ALLY,
                    targetGuildId.toString(), targetGuildId.toString(),
                    "Pedir aliança com [" + target.getTag() + "] " + target.getName());
        }

        return executeRequestAlly(own, target);
    }

    private OperationResult<GuildRelationType> executeRequestAlly(Guild own, Guild target) {
        if (getRelation(own.getId(), target.getId()) == GuildRelationType.WAR) {
            return OperationResult.fail("Vocês estão em Guerra com " + target.getName() + ".");
        }
        if (getRelation(own.getId(), target.getId()) == GuildRelationType.ALLY) {
            return OperationResult.fail("Vocês já são aliados de " + target.getName() + ".");
        }
        boolean hasIncoming = getPendingAllyRequests(own.getId()).stream()
                .anyMatch(r -> r.requesterGuildId().equals(target.getId()));
        if (hasIncoming) {
            return executeAcceptAlly(own, target);
        }

        long expiresAt = System.currentTimeMillis() + (settings.inviteExpireSeconds() * 1000L);
        AllyRequest req = new AllyRequest(
                own.getId(),
                own.getName(),
                own.getTag(),
                own.getColor(),
                target.getId(),
                expiresAt
        );
        pendingAllyRequests.computeIfAbsent(target.getId(), ignored -> new ConcurrentHashMap<>())
                .put(own.getId(), req);
        onAllyRequested.accept(own, target);

        return OperationResult.ok("Pedido de aliança enviado para &f" + target.getName() + "&a!", GuildRelationType.NEUTRAL);
    }

    public OperationResult<GuildRelationType> acceptAlly(UUID actorUuid, UUID requesterGuildId) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild own = guildOpt.get();
        GuildMember actor = own.getMember(actorUuid).orElse(null);
        boolean canDiplomacy = (actor != null && actor.getRole().canInvite()) || hasGuildAuthority(own, actor);
        if (!canDiplomacy) {
            return OperationResult.fail("Só o Líder ou Oficiais podem aceitar alianças.");
        }
        Guild requester = guildsById.get(requesterGuildId);
        if (requester == null) {
            return OperationResult.fail("Essa guilda não existe mais.");
        }

        if (getRelation(own.getId(), requester.getId()) == GuildRelationType.WAR) {
            return OperationResult.fail("Vocês estão em Guerra com " + requester.getName() + "! Use /g paz " + requester.getTag() + ".");
        }
        boolean exists = getPendingAllyRequests(own.getId()).stream()
                .anyMatch(r -> r.requesterGuildId().equals(requesterGuildId));
        if (!exists) {
            return OperationResult.fail("Não existe nenhum pedido de aliança dessa guilda.");
        }

        if (shouldRequireVote(own, actor.getRole())) {
            return openVote(own, actor.getRole(), actor, GuildVoteAction.ACCEPT_ALLY,
                    requesterGuildId.toString(), requesterGuildId.toString(),
                    "Aceitar aliança de [" + requester.getTag() + "] " + requester.getName());
        }

        return executeAcceptAlly(own, requester);
    }

    private OperationResult<GuildRelationType> executeAcceptAlly(Guild own, Guild requester) {
        UUID requesterGuildId = requester.getId();
        try {
            storage.setRelation(own.getId(), requester.getId(), GuildRelationType.ALLY);
            storage.setRelation(requester.getId(), own.getId(), GuildRelationType.ALLY);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao salvar a aliança.");
        }

        relations.computeIfAbsent(own.getId(), ignored -> new ConcurrentHashMap<>())
                .put(requester.getId(), GuildRelationType.ALLY);
        relations.computeIfAbsent(requester.getId(), ignored -> new ConcurrentHashMap<>())
                .put(own.getId(), GuildRelationType.ALLY);

        Map<UUID, AllyRequest> ownReqs = pendingAllyRequests.get(own.getId());
        if (ownReqs != null) {
            ownReqs.remove(requester.getId());
        }
        Map<UUID, AllyRequest> otherReqs = pendingAllyRequests.get(requester.getId());
        if (otherReqs != null) {
            otherReqs.remove(own.getId());
        }
        onAllyFormed.accept(own, requester);

        return OperationResult.ok("Aliança firmada com &f" + requester.getName() + "&a!", GuildRelationType.ALLY);
    }

    public OperationResult<Void> declineAlly(UUID actorUuid, UUID requesterGuildId) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild own = guildOpt.get();
        GuildMember actor = own.getMember(actorUuid).orElse(null);
        if (actor == null || !actor.getRole().canInvite()) {
            return OperationResult.fail("Só o Líder ou Oficiais podem recusar pedidos de aliança.");
        }
        Map<UUID, AllyRequest> map = pendingAllyRequests.get(own.getId());
        if (map == null || map.remove(requesterGuildId) == null) {
            return OperationResult.fail("Pedido de aliança não encontrado.");
        }
        return OperationResult.ok("Pedido de aliança recusado.");
    }

    public OperationResult<GuildRelationType> setRival(UUID actorUuid, UUID targetGuildId) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild own = guildOpt.get();
        GuildMember actor = own.getMember(actorUuid).orElse(null);
        boolean canDiplomacy = (actor != null && actor.getRole().canInvite()) || hasGuildAuthority(own, actor);
        if (!canDiplomacy) {
            return OperationResult.fail("Só o Líder ou Oficiais podem marcar rivais.");
        }
        if (own.getId().equals(targetGuildId)) {
            return OperationResult.fail("Você não pode marcar a própria guilda como rival.");
        }
        Guild target = guildsById.get(targetGuildId);
        if (target == null) {
            return OperationResult.fail("Guilda não encontrada.");
        }
        if (getRelation(own.getId(), target.getId()) == GuildRelationType.WAR) {
            return OperationResult.fail("Vocês já estão em Guerra com " + target.getName() + "!");
        }
        if (getRelation(own.getId(), target.getId()) == GuildRelationType.RIVAL) {
            return OperationResult.fail(target.getName() + " já está marcada como rival.");
        }

        if (shouldRequireVote(own, actor.getRole())) {
            return openVote(own, actor.getRole(), actor, GuildVoteAction.SET_RIVAL,
                    targetGuildId.toString(), targetGuildId.toString(),
                    "Marcar [" + target.getTag() + "] " + target.getName() + " como rival");
        }

        return executeSetRival(own, target);
    }

    private OperationResult<GuildRelationType> executeSetRival(Guild own, Guild target) {
        if (getRelation(own.getId(), target.getId()) == GuildRelationType.WAR) {
            return OperationResult.fail("Vocês já estão em Guerra com " + target.getName() + "!");
        }
        boolean wasAlly = getRelation(own.getId(), target.getId()) == GuildRelationType.ALLY;
        try {
            storage.setRelation(own.getId(), target.getId(), GuildRelationType.RIVAL);
            if (wasAlly) {
                storage.setRelation(target.getId(), own.getId(), GuildRelationType.NEUTRAL);
            }
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao salvar rivalidade.");
        }

        relations.computeIfAbsent(own.getId(), ignored -> new ConcurrentHashMap<>())
                .put(target.getId(), GuildRelationType.RIVAL);
        if (wasAlly) {
            Map<UUID, GuildRelationType> otherMap = relations.get(target.getId());
            if (otherMap != null) {
                otherMap.remove(own.getId());
            }
        }
        Map<UUID, AllyRequest> ownReqs = pendingAllyRequests.get(own.getId());
        if (ownReqs != null) {
            ownReqs.remove(target.getId());
        }
        onRivalMarked.accept(own, target);

        return OperationResult.ok("&f" + target.getName() + " &cagora é uma guilda rival.", GuildRelationType.RIVAL);
    }

    public OperationResult<GuildRelationType> setNeutral(UUID actorUuid, UUID targetGuildId) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild own = guildOpt.get();
        GuildMember actor = own.getMember(actorUuid).orElse(null);
        boolean canDiplomacy = (actor != null && actor.getRole().canInvite()) || hasGuildAuthority(own, actor);
        if (!canDiplomacy) {
            return OperationResult.fail("Só o Líder ou Oficiais podem alterar a diplomacia.");
        }
        Guild target = guildsById.get(targetGuildId);
        if (target == null) {
            return OperationResult.fail("Guilda não encontrada.");
        }

        GuildRelationType current = getRelation(own.getId(), target.getId());
        if (current == GuildRelationType.WAR) {
            return OperationResult.fail("Vocês estão em Guerra com " + target.getName() + "! Use /g paz " + target.getTag() + " para encerrar a guerra por acordo mútuo.");
        }
        if (current == GuildRelationType.NEUTRAL) {
            return OperationResult.fail("Sua relação com " + target.getName() + " já é neutra.");
        }

        if (shouldRequireVote(own, actor.getRole())) {
            return openVote(own, actor.getRole(), actor, GuildVoteAction.SET_NEUTRAL,
                    targetGuildId.toString(), targetGuildId.toString(),
                    "Tornar relação com [" + target.getTag() + "] " + target.getName() + " neutra");
        }

        return executeSetNeutral(own, target);
    }

    private OperationResult<GuildRelationType> executeSetNeutral(Guild own, Guild target) {
        GuildRelationType current = getRelation(own.getId(), target.getId());
        if (current == GuildRelationType.WAR) {
            return OperationResult.fail("Vocês estão em Guerra com " + target.getName() + "!");
        }
        if (current == GuildRelationType.NEUTRAL) {
            return OperationResult.fail("Sua relação com " + target.getName() + " já é neutra.");
        }

        try {
            storage.setRelation(own.getId(), target.getId(), GuildRelationType.NEUTRAL);
            if (current == GuildRelationType.ALLY) {
                storage.setRelation(target.getId(), own.getId(), GuildRelationType.NEUTRAL);
            }
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao atualizar diplomacia.");
        }

        Map<UUID, GuildRelationType> ownMap = relations.get(own.getId());
        if (ownMap != null) {
            ownMap.remove(target.getId());
        }
        if (current == GuildRelationType.ALLY) {
            Map<UUID, GuildRelationType> otherMap = relations.get(target.getId());
            if (otherMap != null) {
                otherMap.remove(own.getId());
            }
        }

        return OperationResult.ok("Relação com &f" + target.getName() + " &evoltou para neutra.", GuildRelationType.NEUTRAL);
    }

    // ==================== SGG FASE 2: GUERRA E PAZ ====================

    public boolean isInWar(UUID guildId) {
        Map<UUID, GuildRelationType> map = relations.get(guildId);
        if (map == null || map.isEmpty()) {
            return false;
        }
        return map.values().stream().anyMatch(r -> r == GuildRelationType.WAR);
    }

    public int getWarCount(UUID guildId) {
        Map<UUID, GuildRelationType> map = relations.get(guildId);
        if (map == null || map.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (GuildRelationType type : map.values()) {
            if (type == GuildRelationType.WAR) {
                count++;
            }
        }
        return count;
    }

    public boolean hasPeaceRequested(UUID guildId, UUID targetGuildId) {
        Set<UUID> set = peaceRequests.get(guildId);
        return set != null && set.contains(targetGuildId);
    }

    /**
     * Evaluates a PvP kill between two players. Triggers automatic WAR if a Leader or Officer
     * kills a Leader or Officer of another guild.
     */
    public boolean handlePvpKill(UUID killerUuid, UUID victimUuid) {
        if (!settings.sggWarEnabled() || killerUuid == null || victimUuid == null || killerUuid.equals(victimUuid)) {
            return false;
        }
        Optional<Guild> killerGuildOpt = getGuildOf(killerUuid);
        Optional<Guild> victimGuildOpt = getGuildOf(victimUuid);
        if (killerGuildOpt.isEmpty() || victimGuildOpt.isEmpty()) {
            return false;
        }
        Guild killerGuild = killerGuildOpt.get();
        Guild victimGuild = victimGuildOpt.get();
        if (killerGuild.getId().equals(victimGuild.getId())) {
            return false;
        }

        GuildMember killerMember = killerGuild.getMember(killerUuid).orElse(null);
        GuildMember victimMember = victimGuild.getMember(victimUuid).orElse(null);
        if (killerMember == null || victimMember == null) {
            return false;
        }
        if (killerMember.getRole() == GuildRole.MEMBER || victimMember.getRole() == GuildRole.MEMBER) {
            return false;
        }

        GuildRelationType current = getRelation(killerGuild.getId(), victimGuild.getId());
        if (current == GuildRelationType.WAR) {
            return false;
        }
        if (!settings.sggWarAllowOnAllies() && current == GuildRelationType.ALLY) {
            return false;
        }

        try {
            storage.setRelation(killerGuild.getId(), victimGuild.getId(), GuildRelationType.WAR);
            storage.setRelation(victimGuild.getId(), killerGuild.getId(), GuildRelationType.WAR);
        } catch (SQLException ex) {
            return false;
        }

        relations.computeIfAbsent(killerGuild.getId(), ignored -> new ConcurrentHashMap<>())
                .put(victimGuild.getId(), GuildRelationType.WAR);
        relations.computeIfAbsent(victimGuild.getId(), ignored -> new ConcurrentHashMap<>())
                .put(killerGuild.getId(), GuildRelationType.WAR);

        clearPeaceRequestPair(killerGuild.getId(), victimGuild.getId());
        Map<UUID, AllyRequest> reqA = pendingAllyRequests.get(killerGuild.getId());
        if (reqA != null) {
            reqA.remove(victimGuild.getId());
        }
        Map<UUID, AllyRequest> reqB = pendingAllyRequests.get(victimGuild.getId());
        if (reqB != null) {
            reqB.remove(killerGuild.getId());
        }

        onWarDeclared.accept(killerGuild, victimGuild);
        return true;
    }

    public OperationResult<GuildRelationType> requestOrAcceptPeace(UUID actorUuid, UUID targetGuildId) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild own = guildOpt.get();
        GuildMember actor = own.getMember(actorUuid).orElse(null);
        if (!hasGuildAuthority(own, actor)) {
            return OperationResult.fail("Apenas o Líder pode solicitar ou aceitar acordo de paz.");
        }
        Guild target = guildsById.get(targetGuildId);
        if (target == null) {
            return OperationResult.fail("Guilda não encontrada.");
        }
        if (getRelation(own.getId(), target.getId()) != GuildRelationType.WAR) {
            return OperationResult.fail("Sua guilda não está em guerra com " + target.getName() + ".");
        }
        if (hasPeaceRequested(own.getId(), target.getId())) {
            return OperationResult.fail("Sua guilda já enviou um pedido de paz para " + target.getName() + ". Aguarde a resposta deles.");
        }

        if (shouldRequireVote(own, actor.getRole())) {
            return openVote(own, actor.getRole(), actor, GuildVoteAction.REQUEST_PEACE,
                    targetGuildId.toString(), targetGuildId.toString(),
                    "Acordo de paz com [" + target.getTag() + "] " + target.getName());
        }

        return executeRequestPeace(own, target);
    }

    private OperationResult<GuildRelationType> executeRequestPeace(Guild own, Guild target) {
        if (getRelation(own.getId(), target.getId()) != GuildRelationType.WAR) {
            return OperationResult.fail("Sua guilda não está em guerra com " + target.getName() + ".");
        }

        if (hasPeaceRequested(target.getId(), own.getId())) {
            try {
                storage.setRelation(own.getId(), target.getId(), GuildRelationType.NEUTRAL);
                storage.setRelation(target.getId(), own.getId(), GuildRelationType.NEUTRAL);
            } catch (SQLException ex) {
                return OperationResult.fail("Erro ao firmar acordo de paz.");
            }
            Map<UUID, GuildRelationType> ownMap = relations.get(own.getId());
            if (ownMap != null) {
                ownMap.remove(target.getId());
            }
            Map<UUID, GuildRelationType> targetMap = relations.get(target.getId());
            if (targetMap != null) {
                targetMap.remove(own.getId());
            }
            clearPeaceRequestPair(own.getId(), target.getId());
            onPeaceSigned.accept(own, target);
            return OperationResult.ok("Acordo de paz firmado com &f" + target.getName() + "&a! A guerra terminou.", GuildRelationType.NEUTRAL);
        }

        try {
            storage.setPeaceRequested(own.getId(), target.getId(), true);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao registrar pedido de paz.");
        }
        peaceRequests.computeIfAbsent(own.getId(), ignored -> ConcurrentHashMap.newKeySet()).add(target.getId());
        onPeaceRequested.accept(own, target);
        return OperationResult.ok("Pedido de paz enviado para &f" + target.getName() + "&e. A guerra só termina quando eles também aceitarem (/g paz " + own.getTag() + ").", GuildRelationType.WAR);
    }

    public OperationResult<Void> cancelPeaceRequest(UUID actorUuid, UUID targetGuildId) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild own = guildOpt.get();
        GuildMember actor = own.getMember(actorUuid).orElse(null);
        if (!hasGuildAuthority(own, actor)) {
            return OperationResult.fail("Apenas o Líder pode cancelar um pedido de paz.");
        }
        if (!hasPeaceRequested(own.getId(), targetGuildId)) {
            return OperationResult.fail("Não há pedido de paz pendente para essa guilda.");
        }
        try {
            storage.setPeaceRequested(own.getId(), targetGuildId, false);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao cancelar pedido de paz.");
        }
        Set<UUID> set = peaceRequests.get(own.getId());
        if (set != null) {
            set.remove(targetGuildId);
        }
        return OperationResult.ok("Pedido de paz cancelado.");
    }

    private void clearPeaceRequestPair(UUID guildA, UUID guildB) {
        Set<UUID> setA = peaceRequests.get(guildA);
        if (setA != null) {
            setA.remove(guildB);
        }
        Set<UUID> setB = peaceRequests.get(guildB);
        if (setB != null) {
            setB.remove(guildA);
        }
    }

    // ==================== SGG FASE 2: SISTEMA DE VOTACAO ====================

    public GuildRole getEffectiveDecisionRole(Guild guild) {
        if (guild.getLeaderCount() > 0) {
            return GuildRole.LEADER;
        }
        boolean hasOfficer = guild.getMembers().stream().anyMatch(m -> m.getRole() == GuildRole.OFFICER);
        return hasOfficer ? GuildRole.OFFICER : GuildRole.MEMBER;
    }

    public boolean hasGuildAuthority(Guild guild, GuildMember actor) {
        return guild != null && actor != null && actor.getRole() == getEffectiveDecisionRole(guild);
    }

    public boolean shouldRequireVote(Guild guild, GuildRole actorRole) {
        if (!settings.sggVotingEnabled() || guild == null || actorRole == null) {
            return false;
        }
        if (actorRole == GuildRole.LEADER && !settings.sggRequireVoteForLeaderActions()) {
            return false;
        }
        if (actorRole == GuildRole.OFFICER && !settings.sggRequireVoteForOfficerActions()) {
            return false;
        }
        int count = 0;
        for (GuildMember m : guild.getMembers()) {
            if (m.getRole() == actorRole) {
                count++;
            }
        }
        return count > 1;
    }

    public List<GuildVote> getActiveVotes(UUID guildId) {
        expireVotes();
        Map<Integer, GuildVote> map = activeVotes.get(guildId);
        if (map == null || map.isEmpty()) {
            return List.of();
        }
        return map.values().stream()
                .sorted(Comparator.comparingInt(GuildVote::getId))
                .toList();
    }

    public Optional<GuildVote> getVoteById(int voteId) {
        expireVotes();
        UUID guildId = voteIdToGuild.get(voteId);
        if (guildId == null) {
            return Optional.empty();
        }
        Map<Integer, GuildVote> map = activeVotes.get(guildId);
        return map == null ? Optional.empty() : Optional.ofNullable(map.get(voteId));
    }

    private <T> OperationResult<T> openVote(
            Guild guild,
            GuildRole voterRole,
            GuildMember initiator,
            GuildVoteAction action,
            String targetKey,
            String payload,
            String description
    ) {
        expireVotes();
        Map<Integer, GuildVote> guildVotes = activeVotes.computeIfAbsent(guild.getId(), ignored -> new ConcurrentHashMap<>());
        for (GuildVote existing : guildVotes.values()) {
            if (existing.getAction() == action
                    && existing.getVoterRole() == voterRole
                    && existing.getTargetKey().equals(targetKey)) {
                return OperationResult.fail("Já existe uma votação aberta para essa ação (#" + existing.getId() + "). Use /g votar " + existing.getId() + " <sim|nao>.");
            }
        }

        Set<UUID> eligible = new HashSet<>();
        for (GuildMember member : guild.getMembers()) {
            if (member.getRole() == voterRole) {
                eligible.add(member.getUuid());
            }
        }

        long now = System.currentTimeMillis();
        long expiresAt = now + (Math.max(1, settings.sggVoteExpirationMinutes()) * 60_000L);

        GuildVote vote;
        try {
            vote = storage.createVote(
                    guild.getId(), action, voterRole,
                    initiator.getUuid(), initiator.getLastKnownName(),
                    targetKey, payload, description,
                    eligible, now, expiresAt
            );
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao abrir votação.");
        }

        guildVotes.put(vote.getId(), vote);
        voteIdToGuild.put(vote.getId(), guild.getId());
        onVoteOpened.accept(vote);

        return OperationResult.ok(
                "Votação #" + vote.getId() + " aberta (" + vote.getYesCount() + "/" + vote.getTotalEligible()
                        + "): &f" + description + "&a. Outros " + voterRole.getDisplayName()
                        + "es devem votar com &f/g votar " + vote.getId() + " <sim|nao>&a.",
                null
        );
    }

    public OperationResult<GuildVote> castVote(UUID playerUuid, int voteId, boolean approve) {
        expireVotes();
        Optional<Guild> guildOpt = getGuildOf(playerUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        Map<Integer, GuildVote> guildVotes = activeVotes.get(guild.getId());
        GuildVote vote = guildVotes != null ? guildVotes.get(voteId) : null;
        if (vote == null) {
            return OperationResult.fail("Votação #" + voteId + " não encontrada ou já encerrada.");
        }
        if (!vote.isEligible(playerUuid)) {
            return OperationResult.fail("Você não é elegível para votar nesta decisão (apenas " + vote.getVoterRole().getDisplayName() + ").");
        }

        vote.castVote(playerUuid, approve);
        try {
            storage.upsertVoteBallot(voteId, playerUuid, approve);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao registrar seu voto.");
        }

        if (vote.isApproved()) {
            concludeVote(guild, vote, true, "Maioria atingida (" + vote.getYesCount() + "/" + vote.getTotalEligible() + ")");
            return OperationResult.ok("Voto registrado! Votação #" + voteId + " &aAPROVADA&f por maioria.", vote);
        }
        if (vote.isRejected()) {
            concludeVote(guild, vote, false, "Maioria impossível (" + vote.getNoCount() + " votos NÃO de " + vote.getTotalEligible() + ")");
            return OperationResult.ok("Voto registrado! Votação #" + voteId + " &cREJEITADA&f.", vote);
        }

        return OperationResult.ok(
                "Voto " + (approve ? "&aSIM" : "&cNÃO") + " &fregistrado na votação #" + voteId
                        + " (" + vote.getYesCount() + " SIM / " + vote.getNoCount() + " NÃO de " + vote.getTotalEligible() + ").",
                vote
        );
    }

    public void expireVotes() {
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, Map<Integer, GuildVote>> guildEntry : activeVotes.entrySet()) {
            Guild guild = guildsById.get(guildEntry.getKey());
            List<GuildVote> expired = new ArrayList<>();
            for (GuildVote vote : guildEntry.getValue().values()) {
                if (vote.isExpired(now)) {
                    expired.add(vote);
                }
            }
            for (GuildVote vote : expired) {
                if (guild != null) {
                    concludeVote(guild, vote, false, "Tempo esgotado sem maioria");
                } else {
                    guildEntry.getValue().remove(vote.getId());
                    voteIdToGuild.remove(vote.getId());
                    storage.submitWrite(() -> {
                        try {
                            storage.deleteVote(vote.getId());
                        } catch (SQLException ignored) {
                        }
                    });
                }
            }
        }
    }

    private void reevaluateVotesOnMemberChange(Guild guild) {
        Map<Integer, GuildVote> guildVotes = activeVotes.get(guild.getId());
        if (guildVotes == null || guildVotes.isEmpty()) {
            return;
        }
        List<GuildVote> snapshot = new ArrayList<>(guildVotes.values());
        for (GuildVote vote : snapshot) {
            if (!guildVotes.containsKey(vote.getId())) {
                continue;
            }
            Set<UUID> currentEligible = new HashSet<>();
            for (GuildMember m : guild.getMembers()) {
                if (m.getRole() == vote.getVoterRole()) {
                    currentEligible.add(m.getUuid());
                }
            }
            vote.syncEligibleVoters(currentEligible);
            storage.submitWrite(() -> {
                try {
                    storage.syncVoteEligibleAndBallots(vote);
                } catch (SQLException ignored) {
                }
            });
            if (vote.isApproved()) {
                concludeVote(guild, vote, true, "Maioria atingida após atualização de membros");
            } else if (vote.isRejected()) {
                concludeVote(guild, vote, false, "Rejeitada após atualização de membros");
            }
        }
    }

    private void concludeVote(Guild guild, GuildVote vote, boolean approved, String reason) {
        Map<Integer, GuildVote> guildVotes = activeVotes.get(guild.getId());
        if (guildVotes != null) {
            guildVotes.remove(vote.getId());
        }
        voteIdToGuild.remove(vote.getId());
        storage.submitWrite(() -> {
            try {
                storage.deleteVote(vote.getId());
            } catch (SQLException ignored) {
            }
        });

        if (approved) {
            executeApprovedVote(guild, vote);
        }
        onVoteConcluded.onVoteEvent(guild, vote, approved, reason);
    }

    private void executeApprovedVote(Guild guild, GuildVote vote) {
        String payload = vote.getPayload() != null ? vote.getPayload() : "";
        switch (vote.getAction()) {
            case KICK_MEMBER -> {
                UUID targetUuid = UUID.fromString(payload);
                guild.getMember(targetUuid).ifPresent(target -> executeKickMember(guild, target));
            }
            case INVITE_PLAYER -> {
                String[] parts = payload.split(";", 2);
                if (parts.length == 2) {
                    executeInvitePlayer(guild, vote.getInitiatorUuid(), vote.getInitiatorName(),
                            UUID.fromString(parts[0]), parts[1]);
                }
            }
            case PROMOTE_MEMBER, DEMOTE_MEMBER -> {
                String[] parts = payload.split(";", 2);
                if (parts.length == 2) {
                    UUID targetUuid = UUID.fromString(parts[0]);
                    GuildRole role = GuildRole.fromNameOrDefault(parts[1]);
                    guild.getMember(targetUuid).ifPresent(target -> executeSetMemberRole(guild, target, role));
                }
            }
            case TRANSFER_LEADERSHIP -> {
                String[] parts = payload.split(";", 2);
                if (parts.length == 2) {
                    GuildMember actor = guild.getMember(UUID.fromString(parts[0])).orElse(null);
                    GuildMember target = guild.getMember(UUID.fromString(parts[1])).orElse(null);
                    if (actor != null && target != null) {
                        executeTransferLeadership(guild, actor, target);
                    }
                }
            }
            case SET_FUNCTION -> {
                String[] parts = payload.split(";", 2);
                if (parts.length == 2) {
                    UUID targetUuid = UUID.fromString(parts[0]);
                    GuildFunction fn = GuildFunction.fromNameOrDefault(parts[1]);
                    guild.getMember(targetUuid).ifPresent(target -> executeSetMemberFunction(guild, target, fn));
                }
            }
            case APPROVE_FUNCTION -> {
                UUID targetUuid = UUID.fromString(payload);
                GuildMember target = guild.getMember(targetUuid).orElse(null);
                GuildFunctionRequest req = getPendingFunctionRequest(guild.getId(), targetUuid).orElse(null);
                if (target != null && req != null) {
                    executeApproveFunctionRequest(guild, target, req);
                }
            }
            case REJECT_FUNCTION -> {
                UUID targetUuid = UUID.fromString(payload);
                GuildFunctionRequest req = getPendingFunctionRequest(guild.getId(), targetUuid).orElse(null);
                if (req != null) {
                    executeRejectFunctionRequest(guild, targetUuid, req);
                }
            }
            case SET_HOME -> {
                String[] parts = payload.split(";", 4);
                if (parts.length == 4) {
                    GuildHome home = new GuildHome(parts[0],
                            Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
                    executeSetHome(guild, home);
                }
            }
            case CLEAR_HOME -> executeClearHome(guild);
            case UPDATE_APPEARANCE -> {
                String[] parts = payload.split("\n", 3);
                if (parts.length == 3) {
                    executeUpdateAppearance(guild, parts[0], parts[1], GuildColor.fromNameOrDefault(parts[2]));
                }
            }
            case SET_BANNER -> executeSetBanner(guild, payload);
            case CLEAR_BANNER -> executeClearBanner(guild);
            case DISBAND_GUILD -> disbandGuildInternal(guild, false);
            case SET_OPEN -> executeSetGuildOpen(guild, Boolean.parseBoolean(payload));
            case REQUEST_ALLY -> {
                Guild target = guildsById.get(UUID.fromString(payload));
                if (target != null) {
                    executeRequestAlly(guild, target);
                }
            }
            case ACCEPT_ALLY -> {
                Guild requester = guildsById.get(UUID.fromString(payload));
                if (requester != null) {
                    executeAcceptAlly(guild, requester);
                }
            }
            case SET_RIVAL -> {
                Guild target = guildsById.get(UUID.fromString(payload));
                if (target != null) {
                    executeSetRival(guild, target);
                }
            }
            case SET_NEUTRAL -> {
                Guild target = guildsById.get(UUID.fromString(payload));
                if (target != null) {
                    executeSetNeutral(guild, target);
                }
            }
            case REQUEST_PEACE -> {
                Guild target = guildsById.get(UUID.fromString(payload));
                if (target != null) {
                    executeRequestPeace(guild, target);
                }
            }
        }
    }

    public void updateKnownPlayerName(UUID playerUuid, String name) {
        getGuildOf(playerUuid).flatMap(g -> g.getMember(playerUuid)).ifPresent(member -> {
            if (!member.getLastKnownName().equals(name)) {
                member.setLastKnownName(name);
                storage.submitWrite(() -> {
                    try {
                        storage.updateMemberName(playerUuid, name);
                    } catch (SQLException ignored) {
                    }
                });
            }
        });
    }

    public boolean toggleGuildChat(UUID playerUuid) {
        if (guildChatToggled.contains(playerUuid)) {
            guildChatToggled.remove(playerUuid);
            return false;
        }
        guildChatToggled.add(playerUuid);
        return true;
    }

    public boolean isGuildChatEnabled(UUID playerUuid) {
        return guildChatToggled.contains(playerUuid);
    }

    public void disableGuildChat(UUID playerUuid) {
        guildChatToggled.remove(playerUuid);
    }

    public void cleanupPlayerSession(UUID playerUuid) {
        guildChatToggled.remove(playerUuid);
        Long last = lastFunctionChangeAt.get(playerUuid);
        if (last != null) {
            int cooldownSeconds = settings.functionChangeCooldownSeconds();
            if (cooldownSeconds <= 0 || System.currentTimeMillis() - last >= cooldownSeconds * 1000L) {
                lastFunctionChangeAt.remove(playerUuid);
            }
        }
    }

    private String validateName(String name, UUID ignoreGuildId) {
        if (name.length() < settings.minNameLength() || name.length() > settings.maxNameLength()) {
            return "O nome da guilda deve ter entre " + settings.minNameLength() + " e " + settings.maxNameLength() + " caracteres.";
        }
        if (!NAME_PATTERN.matcher(name).matches()) {
            return "O nome da guilda só pode conter letras, números, espaços, '-' e '_'.";
        }
        boolean duplicate = guildsById.values().stream()
                .filter(g -> ignoreGuildId == null || !g.getId().equals(ignoreGuildId))
                .anyMatch(g -> g.getName().equalsIgnoreCase(name));
        if (duplicate) {
            return "Já existe uma guilda com esse nome.";
        }
        return null;
    }

    private String validateTag(String tag, UUID ignoreGuildId) {
        if (tag.length() < settings.minTagLength() || tag.length() > settings.maxTagLength()) {
            return "A tag da guilda deve ter entre " + settings.minTagLength() + " e " + settings.maxTagLength() + " caracteres.";
        }
        if (!TAG_PATTERN.matcher(tag).matches()) {
            return "A tag só pode conter letras e números (sem espaços ou símbolos).";
        }
        boolean duplicate = guildsById.values().stream()
                .filter(g -> ignoreGuildId == null || !g.getId().equals(ignoreGuildId))
                .anyMatch(g -> g.getTag().equalsIgnoreCase(tag));
        if (duplicate) {
            return "Já existe uma guilda usando essa tag.";
        }
        return null;
    }
}
