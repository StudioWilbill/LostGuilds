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
import com.lostguilds.storage.GuildStorage;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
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

    private Runnable onVisualUpdate = () -> {};
    private Consumer<UUID> onMemberRemoved = ignored -> {};
    private Consumer<UUID> onGuildDisbanded = ignored -> {};
    private Predicate<Guild> hasRemainingChestItems = ignored -> false;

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
        for (Guild guild : storage.loadAll()) {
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

        guild.addMember(member);
        playerToGuild.put(playerUuid, guild.getId());
        pendingInvites.remove(playerUuid);
        onVisualUpdate.run();

        return OperationResult.ok("Você entrou na guilda &f" + guild.getName() + " &8[" + guild.getColor().getLegacyCode() + guild.getTag() + "&8]&a!", guild);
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
        if (member.getRole() == GuildRole.LEADER) {
            if (guild.getMemberCount() > 1) {
                return OperationResult.fail("Você é o Líder! Transfira a liderança para outro membro ou desfaça a guilda.");
            }
            return disbandGuild(playerUuid);
        }

        onMemberRemoved.accept(playerUuid);

        try {
            storage.removeMember(playerUuid);
            storage.deleteFunctionRequest(playerUuid);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao sair da guilda.");
        }

        guild.removeMember(playerUuid);
        playerToGuild.remove(playerUuid);
        guildChatToggled.remove(playerUuid);
        removePendingFunctionRequestFromCache(guild.getId(), playerUuid);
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
        if (actor == null || actor.getRole() != GuildRole.LEADER) {
            return OperationResult.fail("Apenas o Líder pode desfazer a guilda.");
        }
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
        for (GuildMember m : guild.getMembers()) {
            playerToGuild.remove(m.getUuid());
            guildChatToggled.remove(m.getUuid());
        }
        onVisualUpdate.run();

        return OperationResult.ok("A guilda &f" + guild.getName() + " &cfoi desfeita.", guild);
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
        if (!actor.getRole().canKick(target.getRole())) {
            return OperationResult.fail("Você não tem permissão para expulsar esse membro.");
        }

        onMemberRemoved.accept(targetUuid);

        try {
            storage.removeMember(targetUuid);
            storage.deleteFunctionRequest(targetUuid);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao expulsar o membro.");
        }

        guild.removeMember(targetUuid);
        playerToGuild.remove(targetUuid);
        guildChatToggled.remove(targetUuid);
        removePendingFunctionRequestFromCache(guild.getId(), targetUuid);
        onVisualUpdate.run();

        return OperationResult.ok("&f" + target.getLastKnownName() + " &cfoi expulso da guilda.", target);
    }

    public OperationResult<GuildMember> setMemberRole(UUID actorUuid, UUID targetUuid, GuildRole newRole) {
        if (newRole == GuildRole.LEADER) {
            return transferLeadership(actorUuid, targetUuid);
        }
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember actor = guild.getMember(actorUuid).orElse(null);
        GuildMember target = guild.getMember(targetUuid).orElse(null);
        if (actor == null || !actor.getRole().canManageRoles()) {
            return OperationResult.fail("Apenas o Líder pode alterar cargos.");
        }
        if (target == null) {
            return OperationResult.fail("Jogador não encontrado na sua guilda.");
        }
        if (actorUuid.equals(targetUuid)) {
            return OperationResult.fail("Você já é o Líder.");
        }
        if (target.getRole() == newRole) {
            return OperationResult.fail(target.getLastKnownName() + " já possui o cargo " + newRole.getDisplayName() + ".");
        }

        target.setRole(newRole);
        try {
            storage.upsertMember(guild.getId(), target);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao atualizar cargo.");
        }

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
        if (actor == null || actor.getRole() != GuildRole.LEADER) {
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
        if (actor == null || actor.getRole() != GuildRole.LEADER) {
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
        if (actor == null || actor.getRole() != GuildRole.LEADER) {
            return OperationResult.fail("Apenas o Líder pode recusar solicitações de função.");
        }
        GuildFunctionRequest req = getPendingFunctionRequest(guild.getId(), targetUuid).orElse(null);
        if (req == null) {
            return OperationResult.fail("Não há solicitação de função pendente para esse jogador.");
        }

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

        actor.setRole(GuildRole.OFFICER);
        target.setRole(GuildRole.LEADER);
        try {
            storage.upsertMember(guild.getId(), actor);
            storage.upsertMember(guild.getId(), target);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao transferir liderança.");
        }

        return OperationResult.ok("Liderança transferida para &f" + target.getLastKnownName() + "&a!", target);
    }

    public OperationResult<Guild> updateAppearance(UUID actorUuid, String newName, String newTag, GuildColor newColor) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember actor = guild.getMember(actorUuid).orElse(null);
        if (actor == null || !actor.getRole().canCustomize()) {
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
        if (actor == null || !actor.getRole().canCustomize()) {
            return OperationResult.fail("Apenas o Líder pode definir a bandeira da guilda.");
        }
        if (bannerData == null || bannerData.isBlank()) {
            return OperationResult.fail("Bandeira inválida.");
        }

        guild.setBannerData(bannerData);
        try {
            storage.updateGuild(guild);
        } catch (SQLException ex) {
            return OperationResult.fail("Erro ao salvar a bandeira da guilda.");
        }

        return OperationResult.ok("Bandeira da guilda &f" + guild.getName() + " &adefinida com sucesso!", guild);
    }

    public OperationResult<Guild> clearBanner(UUID actorUuid) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember actor = guild.getMember(actorUuid).orElse(null);
        if (actor == null || !actor.getRole().canCustomize()) {
            return OperationResult.fail("Apenas o Líder pode remover a bandeira da guilda.");
        }
        if (!guild.hasBanner()) {
            return OperationResult.fail("Sua guilda ainda não possui uma bandeira definida.");
        }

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
        if (actor == null || actor.getRole() != GuildRole.LEADER) {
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
        return OperationResult.ok("Coordenadas da base definidas: &f" + home.formatCoordinates(), home);
    }

    public OperationResult<Void> clearHome(UUID actorUuid) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild guild = guildOpt.get();
        GuildMember actor = guild.getMember(actorUuid).orElse(null);
        if (actor == null || actor.getRole() != GuildRole.LEADER) {
            return OperationResult.fail("Apenas o Líder pode remover as coordenadas da base.");
        }
        if (!guild.hasHome()) {
            return OperationResult.fail("Sua guilda ainda não tem uma base marcada.");
        }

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
        if (actor == null || !actor.getRole().canInvite()) {
            return OperationResult.fail("Só o Líder ou Oficiais podem definir alianças.");
        }
        if (own.getId().equals(targetGuildId)) {
            return OperationResult.fail("Você não pode fazer aliança com a própria guilda.");
        }
        Guild target = guildsById.get(targetGuildId);
        if (target == null) {
            return OperationResult.fail("Guilda não encontrada.");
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

        return OperationResult.ok("Pedido de aliança enviado para &f" + target.getName() + "&a!", GuildRelationType.NEUTRAL);
    }

    public OperationResult<GuildRelationType> acceptAlly(UUID actorUuid, UUID requesterGuildId) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild own = guildOpt.get();
        GuildMember actor = own.getMember(actorUuid).orElse(null);
        if (actor == null || !actor.getRole().canInvite()) {
            return OperationResult.fail("Só o Líder ou Oficiais podem aceitar alianças.");
        }
        Guild requester = guildsById.get(requesterGuildId);
        if (requester == null) {
            return OperationResult.fail("Essa guilda não existe mais.");
        }

        boolean exists = getPendingAllyRequests(own.getId()).stream()
                .anyMatch(r -> r.requesterGuildId().equals(requesterGuildId));
        if (!exists) {
            return OperationResult.fail("Não existe nenhum pedido de aliança dessa guilda.");
        }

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
        if (actor == null || !actor.getRole().canInvite()) {
            return OperationResult.fail("Só o Líder ou Oficiais podem marcar rivais.");
        }
        if (own.getId().equals(targetGuildId)) {
            return OperationResult.fail("Você não pode marcar a própria guilda como rival.");
        }
        Guild target = guildsById.get(targetGuildId);
        if (target == null) {
            return OperationResult.fail("Guilda não encontrada.");
        }
        if (getRelation(own.getId(), target.getId()) == GuildRelationType.RIVAL) {
            return OperationResult.fail(target.getName() + " já está marcada como rival.");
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

        return OperationResult.ok("&f" + target.getName() + " &cagora é uma guilda rival.", GuildRelationType.RIVAL);
    }

    public OperationResult<GuildRelationType> setNeutral(UUID actorUuid, UUID targetGuildId) {
        Optional<Guild> guildOpt = getGuildOf(actorUuid);
        if (guildOpt.isEmpty()) {
            return OperationResult.fail("Você não está em nenhuma guilda.");
        }
        Guild own = guildOpt.get();
        GuildMember actor = own.getMember(actorUuid).orElse(null);
        if (actor == null || !actor.getRole().canInvite()) {
            return OperationResult.fail("Só o Líder ou Oficiais podem alterar a diplomacia.");
        }
        Guild target = guildsById.get(targetGuildId);
        if (target == null) {
            return OperationResult.fail("Guilda não encontrada.");
        }

        GuildRelationType current = getRelation(own.getId(), target.getId());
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

    public void updateKnownPlayerName(UUID playerUuid, String name) {
        getGuildOf(playerUuid).flatMap(g -> g.getMember(playerUuid)).ifPresent(member -> {
            if (!member.getLastKnownName().equals(name)) {
                member.setLastKnownName(name);
                try {
                    storage.updateMemberName(playerUuid, name);
                } catch (SQLException ignored) {
                }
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
