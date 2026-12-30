package com.lostguilds.service;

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
import com.lostguilds.storage.GuildStorage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class GuildManagerTest {
    @TempDir
    Path tempDir;

    private GuildStorage storage;
    private GuildManager manager;

    @BeforeEach
    void setUp() throws Exception {
        File dbFile = tempDir.resolve("test-guilds.db").toFile();
        storage = new GuildStorage(dbFile);
        storage.init();
        manager = new GuildManager(storage, GuildSettings.defaults());
        manager.load();
    }

    @AfterEach
    void tearDown() {
        storage.close();
    }

    @Test
    void createGuildPersistsAndPreventsDuplicates() throws Exception {
        UUID leader = UUID.randomUUID();
        UUID other = UUID.randomUUID();

        OperationResult<Guild> created = manager.createGuild(leader, "Steve", "Cavaleiros", "lost", GuildColor.AQUA);
        assertTrue(created.success());
        assertEquals("LOST", created.value().getTag());
        assertEquals(GuildColor.AQUA, created.value().getColor());

        // Duplicate tag or name must fail
        assertFalse(manager.createGuild(other, "Alex", "Outra Guilda", "LOST", GuildColor.RED).success());
        assertFalse(manager.createGuild(other, "Alex", "cavaleiros", "NEW", GuildColor.RED).success());

        // Reload from SQLite and confirm persistence
        GuildManager reloaded = new GuildManager(storage, GuildSettings.defaults());
        reloaded.load();
        Guild persisted = reloaded.getGuildOf(leader).orElseThrow();
        assertEquals("Cavaleiros", persisted.getName());
        assertEquals("LOST", persisted.getTag());
        assertEquals(GuildColor.AQUA, persisted.getColor());
        assertEquals(GuildRole.LEADER, persisted.getMember(leader).orElseThrow().getRole());
    }

    @Test
    void inviteAcceptPromoteKickAndTransferFlow() {
        UUID leader = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID third = UUID.randomUUID();

        Guild guild = manager.createGuild(leader, "Lider", "Guardioes", "GRD", GuildColor.GOLD).value();

        OperationResult<GuildInvite> invite = manager.invitePlayer(leader, "Lider", member, ".BedrockUser");
        assertTrue(invite.success());
        assertEquals(1, manager.getPendingInvites(member).size());

        OperationResult<Guild> accepted = manager.acceptInvite(member, ".BedrockUser", guild.getId());
        assertTrue(accepted.success());
        assertEquals(2, guild.getMemberCount());

        // Promote member to Officer
        assertTrue(manager.setMemberRole(leader, member, GuildRole.OFFICER).success());
        assertEquals(GuildRole.OFFICER, guild.getMember(member).orElseThrow().getRole());

        // Officer can invite third player
        assertTrue(manager.invitePlayer(member, ".BedrockUser", third, "Player3").success());
        assertTrue(manager.acceptInvite(third, "Player3", guild.getId()).success());
        assertEquals(3, guild.getMemberCount());

        // Officer can kick regular member, but cannot kick leader
        assertTrue(manager.kickMember(member, third).success());
        assertFalse(manager.kickMember(member, leader).success());

        // Leader cannot leave while other members exist without transferring
        assertFalse(manager.leaveGuild(leader).success());

        // Transfer leadership and leave
        assertTrue(manager.transferLeadership(leader, member).success());
        assertEquals(GuildRole.LEADER, guild.getMember(member).orElseThrow().getRole());
        assertEquals(GuildRole.OFFICER, guild.getMember(leader).orElseThrow().getRole());
        assertTrue(manager.leaveGuild(leader).success());
        assertTrue(manager.getGuildOf(leader).isEmpty());
    }

    @Test
    void updateAppearanceAndDisband() {
        UUID leader = UUID.randomUUID();
        manager.createGuild(leader, "Lider", "Antiga", "OLD", GuildColor.WHITE);

        OperationResult<Guild> updated = manager.updateAppearance(leader, "Nova Guilda", "NEW", GuildColor.LIGHT_PURPLE);
        assertTrue(updated.success());
        assertEquals("Nova Guilda", updated.value().getName());
        assertEquals("NEW", updated.value().getTag());
        assertEquals(GuildColor.LIGHT_PURPLE, updated.value().getColor());

        assertTrue(manager.disbandGuild(leader).success());
        assertTrue(manager.getGuildOf(leader).isEmpty());
        assertTrue(manager.getAllGuilds().isEmpty());
    }

    @Test
    void setAndClearBannerPersistsAndRestrictsToLeader() throws Exception {
        UUID leader = UUID.randomUUID();
        UUID member = UUID.randomUUID();

        Guild guild = manager.createGuild(leader, "Lider", "Bandeirantes", "BND", GuildColor.RED).value();
        manager.invitePlayer(leader, "Lider", member, "Membro");
        manager.acceptInvite(member, "Membro", guild.getId());

        String bannerData = "RED_BANNER|minecraft:skull=WHITE,minecraft:border=BLACK";

        // Member cannot set banner
        assertFalse(manager.setBanner(member, bannerData).success());
        assertFalse(guild.hasBanner());

        // Leader sets banner
        assertTrue(manager.setBanner(leader, bannerData).success());
        assertTrue(guild.hasBanner());
        assertEquals(bannerData, guild.getBannerData());

        // Persists across SQLite reload
        GuildManager reloaded = new GuildManager(storage, GuildSettings.defaults());
        reloaded.load();
        Guild persisted = reloaded.getGuildOf(leader).orElseThrow();
        assertEquals(bannerData, persisted.getBannerData());

        // Member cannot clear banner, leader can
        assertFalse(manager.clearBanner(member).success());
        assertTrue(manager.clearBanner(leader).success());
        assertFalse(guild.hasBanner());
    }

    @Test
    void chestStoragePersistsBlobAndBlocksDisbandWhenNotEmpty() throws Exception {
        UUID leader = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        Guild guild = manager.createGuild(leader, "Lider", "Tesouro", "TSR", GuildColor.GOLD).value();
        manager.invitePlayer(leader, "Lider", member, "Membro");
        manager.acceptInvite(member, "Membro", guild.getId());

        byte[] payload = new byte[]{1, 2, 3, 4, 42};
        storage.saveChestContents(guild.getId(), payload);
        assertArrayEquals(payload, storage.loadChestContents(guild.getId()));

        // Guard prevents disbanding while chest has items
        manager.setHasRemainingChestItems(g -> g.getId().equals(guild.getId()));
        assertFalse(manager.disbandGuild(leader).success());

        // Kick triggers onMemberRemoved callback (closes open chest)
        java.util.List<UUID> removed = new java.util.ArrayList<>();
        manager.setOnMemberRemoved(removed::add);
        assertTrue(manager.kickMember(leader, member).success());
        assertEquals(java.util.List.of(member), removed);

        // Once chest is empty, disband succeeds and removes chest blob
        manager.setHasRemainingChestItems(g -> false);
        assertTrue(manager.disbandGuild(leader).success());
        assertNull(storage.loadChestContents(guild.getId()));
    }

    @Test
    void allyAndRivalDiplomacyPersistsCorrectly() throws Exception {
        UUID leaderA = UUID.randomUUID();
        UUID leaderB = UUID.randomUUID();

        Guild guildA = manager.createGuild(leaderA, "LiderA", "Ordem", "ORD", GuildColor.BLUE).value();
        Guild guildB = manager.createGuild(leaderB, "LiderB", "Sombra", "SMB", GuildColor.RED).value();

        // A requests ally with B -> pending until B accepts
        OperationResult<GuildRelationType> req = manager.requestOrAcceptAlly(leaderA, guildB.getId());
        assertTrue(req.success());
        assertEquals(GuildRelationType.NEUTRAL, manager.getRelation(guildA.getId(), guildB.getId()));
        assertEquals(1, manager.getPendingAllyRequests(guildB.getId()).size());

        // B accepts via requestOrAcceptAlly -> mutual ALLY
        OperationResult<GuildRelationType> accepted = manager.requestOrAcceptAlly(leaderB, guildA.getId());
        assertTrue(accepted.success());
        assertEquals(GuildRelationType.ALLY, accepted.value());
        assertEquals(GuildRelationType.ALLY, manager.getRelation(guildA.getId(), guildB.getId()));
        assertEquals(GuildRelationType.ALLY, manager.getRelation(guildB.getId(), guildA.getId()));

        // Reload from SQLite and verify mutual ALLY persisted
        GuildManager reloaded = new GuildManager(storage, GuildSettings.defaults());
        reloaded.load();
        assertEquals(GuildRelationType.ALLY, reloaded.getRelation(guildA.getId(), guildB.getId()));
        assertEquals(GuildRelationType.ALLY, reloaded.getRelation(guildB.getId(), guildA.getId()));

        // A marks B as RIVAL -> breaks alliance on both sides, A sees B as RIVAL
        assertTrue(reloaded.setRival(leaderA, guildB.getId()).success());
        assertEquals(GuildRelationType.RIVAL, reloaded.getRelation(guildA.getId(), guildB.getId()));
        assertEquals(GuildRelationType.NEUTRAL, reloaded.getRelation(guildB.getId(), guildA.getId()));

        // A resets B to NEUTRAL
        assertTrue(reloaded.setNeutral(leaderA, guildB.getId()).success());
        assertEquals(GuildRelationType.NEUTRAL, reloaded.getRelation(guildA.getId(), guildB.getId()));
    }

    @Test
    void onlyLeaderCanSetAndClearHomeCoordinates() throws Exception {
        UUID leader = UUID.randomUUID();
        UUID officer = UUID.randomUUID();

        Guild guild = manager.createGuild(leader, "Lider", "Exploradores", "EXP", GuildColor.GREEN).value();
        manager.invitePlayer(leader, "Lider", officer, "Oficial");
        manager.acceptInvite(officer, "Oficial", guild.getId());
        manager.setMemberRole(leader, officer, GuildRole.OFFICER);

        GuildHome home = new GuildHome("world", 120, 64, -340);

        // Officer cannot set home
        assertFalse(manager.setHome(officer, home).success());
        assertFalse(guild.hasHome());

        // Leader sets home
        assertTrue(manager.setHome(leader, home).success());
        assertTrue(guild.hasHome());
        assertEquals(home, guild.getHome());

        // Reload from SQLite and verify persistence
        GuildManager reloaded = new GuildManager(storage, GuildSettings.defaults());
        reloaded.load();
        Guild persisted = reloaded.getGuildOf(leader).orElseThrow();
        assertEquals(home, persisted.getHome());

        // Officer cannot clear home, leader can
        assertFalse(reloaded.clearHome(officer).success());
        assertTrue(reloaded.clearHome(leader).success());
        assertFalse(persisted.hasHome());
    }

    @Test
    void homeCacheAndOverlapProtectionWorkCorrectly() {
        UUID leaderA = UUID.randomUUID();
        UUID leaderB = UUID.randomUUID();

        Guild guildA = manager.createGuild(leaderA, "LiderA", "Alfa", "ALF", GuildColor.BLUE).value();
        Guild guildB = manager.createGuild(leaderB, "LiderB", "Beta", "BET", GuildColor.RED).value();

        assertTrue(manager.setHome(leaderA, new GuildHome("world", 0, 64, 0)).success());

        // Inside 100-block radius
        assertEquals(guildA.getId(), manager.getGuildProtecting("world", 100, -100).orElseThrow().getId());
        assertTrue(manager.getGuildProtecting("world", 101, 0).isEmpty());
        assertTrue(manager.getGuildProtecting("world_nether", 0, 0).isEmpty());

        // Overlapping home within 2 * radius (<= 200) must fail
        assertFalse(manager.setHome(leaderB, new GuildHome("world", 150, 70, 50)).success());

        // Outside 2 * radius (> 200) must succeed
        assertTrue(manager.setHome(leaderB, new GuildHome("world", 250, 70, 0)).success());
        assertEquals(guildB.getId(), manager.getGuildProtecting("world", 260, 10).orElseThrow().getId());

        // Clearing home removes from cache
        assertTrue(manager.clearHome(leaderA).success());
        assertTrue(manager.getGuildProtecting("world", 0, 0).isEmpty());
    }

    @Test
    void strictHierarchyPreventsOfficerFromAlteringLeaderOrOtherOfficer() {
        UUID leader = UUID.randomUUID();
        UUID officerA = UUID.randomUUID();
        UUID officerB = UUID.randomUUID();
        UUID member = UUID.randomUUID();

        Guild guild = manager.createGuild(leader, "Lider", "Ordem", "ORD", GuildColor.GOLD).value();
        manager.invitePlayer(leader, "Lider", officerA, "OficialA");
        manager.acceptInvite(officerA, "OficialA", guild.getId());
        manager.invitePlayer(leader, "Lider", officerB, "OficialB");
        manager.acceptInvite(officerB, "OficialB", guild.getId());
        manager.invitePlayer(leader, "Lider", member, "Membro");
        manager.acceptInvite(member, "Membro", guild.getId());

        assertTrue(manager.setMemberRole(leader, officerA, GuildRole.OFFICER).success());
        assertTrue(manager.setMemberRole(leader, officerB, GuildRole.OFFICER).success());

        // Officer cannot kick another Officer or Leader
        assertFalse(manager.kickMember(officerA, officerB).success());
        assertFalse(manager.kickMember(officerA, leader).success());

        // Officer cannot promote or demote anyone (including Member, Officer, or Leader)
        assertFalse(manager.setMemberRole(officerA, member, GuildRole.OFFICER).success());
        assertFalse(manager.setMemberRole(officerA, officerB, GuildRole.MEMBER).success());
        assertFalse(manager.setMemberRole(officerA, leader, GuildRole.MEMBER).success());

        // Officer cannot set, approve, or reject functions
        assertFalse(manager.setMemberFunction(officerA, member, GuildFunction.MINER).success());
        assertFalse(manager.setMemberFunction(officerA, officerA, GuildFunction.MINER).success());
        assertTrue(manager.requestFunction(member, GuildFunction.FARMER).success());
        assertFalse(manager.approveFunctionRequest(officerA, member).success());
        assertFalse(manager.rejectFunctionRequest(officerA, member).success());

        // Officer can kick regular Member (with 2 officers, requires majority vote)
        java.util.List<UUID> kickedCallbacks = new java.util.ArrayList<>();
        manager.setOnMemberKicked((g, m) -> kickedCallbacks.add(m.getUuid()));
        assertTrue(manager.kickMember(officerA, member).success());
        int officerVoteId = manager.getActiveVotes(guild.getId()).get(0).getId();
        assertTrue(manager.castVote(officerB, officerVoteId, true).success());
        assertFalse(guild.hasMember(member));
        assertEquals(java.util.List.of(member), kickedCallbacks);
        assertTrue(manager.getPendingFunctionRequests(guild.getId()).isEmpty());

        // Officer invite approved by vote fires onInviteSent callback
        UUID invitee = UUID.randomUUID();
        java.util.List<UUID> invitedCallbacks = new java.util.ArrayList<>();
        manager.setOnInviteSent((targetUuid, inv) -> invitedCallbacks.add(targetUuid));
        assertTrue(manager.invitePlayer(officerA, "OficialA", invitee, "Convidado").success());
        int inviteVoteId = manager.getActiveVotes(guild.getId()).get(0).getId();
        assertTrue(manager.castVote(officerB, inviteVoteId, true).success());
        assertEquals(java.util.List.of(invitee), invitedCallbacks);
        assertEquals(1, manager.getPendingInvites(invitee).size());
    }

    @Test
    void functionRequestApprovalAndDirectSetPersistInSqlite() throws Exception {
        UUID leader = UUID.randomUUID();
        UUID officer = UUID.randomUUID();
        UUID member = UUID.randomUUID();

        Guild guild = manager.createGuild(leader, "Lider", "Guardioes", "GRD", GuildColor.AQUA).value();
        manager.invitePlayer(leader, "Lider", officer, "Oficial");
        manager.acceptInvite(officer, "Oficial", guild.getId());
        manager.setMemberRole(leader, officer, GuildRole.OFFICER);
        manager.invitePlayer(leader, "Lider", member, "Membro");
        manager.acceptInvite(member, "Membro", guild.getId());

        // Default function is NONE
        assertEquals(GuildFunction.NONE, manager.getMemberFunction(member));
        assertEquals(GuildFunction.NONE, manager.getMemberFunction(officer));

        // Member and Officer can request a function
        OperationResult<GuildFunctionRequest> reqMember = manager.requestFunction(member, GuildFunction.MINER);
        assertTrue(reqMember.success());
        OperationResult<GuildFunctionRequest> reqOfficer = manager.requestFunction(officer, GuildFunction.SENTINEL);
        assertTrue(reqOfficer.success());
        assertEquals(2, manager.getPendingFunctionRequests(guild.getId()).size());

        // Reload from SQLite and verify pending requests persisted
        GuildManager reloaded = new GuildManager(storage, GuildSettings.defaults());
        reloaded.load();
        assertEquals(2, reloaded.getPendingFunctionRequests(guild.getId()).size());

        // Leader approves member's request and rejects officer's request
        assertTrue(reloaded.approveFunctionRequest(leader, member).success());
        assertTrue(reloaded.rejectFunctionRequest(leader, officer).success());
        assertEquals(GuildFunction.MINER, reloaded.getMemberFunction(member));
        assertEquals(GuildFunction.NONE, reloaded.getMemberFunction(officer));
        assertTrue(reloaded.getPendingFunctionRequests(guild.getId()).isEmpty());

        // Leader can directly set own function and officer's function
        assertTrue(reloaded.setMemberFunction(leader, leader, GuildFunction.BLACKSMITH).success());
        assertTrue(reloaded.setMemberFunction(leader, officer, GuildFunction.ALCHEMIST).success());

        // Reload again and verify assigned functions persisted
        GuildManager reloaded2 = new GuildManager(storage, GuildSettings.defaults());
        reloaded2.load();
        assertEquals(GuildFunction.MINER, reloaded2.getMemberFunction(member));
        assertEquals(GuildFunction.BLACKSMITH, reloaded2.getMemberFunction(leader));
        assertEquals(GuildFunction.ALCHEMIST, reloaded2.getMemberFunction(officer));

        // Cooldown prevents immediate re-request after approval on the active manager instance
        reloaded.updateSettings(new GuildSettings(3, 24, 2, 5, 30, 120, true, 100, true, 60));
        assertFalse(reloaded.requestFunction(member, GuildFunction.FARMER).success());
    }

    @Test
    void guildTypeClassificationCoversAllCombinations() {
        // T < 3 -> EM_FORMACAO (FOR, official = false)
        for (int l = 0; l <= 2; l++) {
            for (int o = 0; o <= 2; o++) {
                for (int m = 0; m <= 2; m++) {
                    if (l + o + m < 3) {
                        GuildType t = GuildType.classify(l, o, m);
                        assertEquals(GuildType.EM_FORMACAO, t, "Failed for L=" + l + ", O=" + o + ", M=" + m);
                        assertEquals("FOR", t.getTag());
                        assertFalse(t.isOfficial());
                    }
                }
            }
        }

        // COMUNA: L == T (T >= 3, O == 0, M == 0)
        assertEquals(GuildType.COMUNA, GuildType.classify(3, 0, 0));
        assertEquals(GuildType.COMUNA, GuildType.classify(5, 0, 0));
        assertEquals("COM", GuildType.COMUNA.getTag());
        assertTrue(GuildType.COMUNA.isOfficial());

        // ANARQUIA: M == T (T >= 3, L == 0, O == 0)
        assertEquals(GuildType.ANARQUIA, GuildType.classify(0, 0, 3));
        assertEquals(GuildType.ANARQUIA, GuildType.classify(0, 0, 6));
        assertEquals("ANA", GuildType.ANARQUIA.getTag());
        assertTrue(GuildType.ANARQUIA.isOfficial());

        // MILITARISMO when L == 0 && O > 0 (including M == 0 and M > 0)
        assertEquals(GuildType.MILITARISMO, GuildType.classify(0, 3, 0));
        assertEquals(GuildType.MILITARISMO, GuildType.classify(0, 1, 2));
        assertEquals(GuildType.MILITARISMO, GuildType.classify(0, 2, 2));
        assertEquals("MIL", GuildType.MILITARISMO.getTag());

        // AUTOCRACIA: L == 1 && O == 0 && M > 0
        assertEquals(GuildType.AUTOCRACIA, GuildType.classify(1, 0, 2));
        assertEquals(GuildType.AUTOCRACIA, GuildType.classify(1, 0, 5));
        assertEquals("AUT", GuildType.AUTOCRACIA.getTag());

        // MILITARISMO when L >= 1 && O > 0 && O > M (including M == 0)
        assertEquals(GuildType.MILITARISMO, GuildType.classify(1, 2, 0));
        assertEquals(GuildType.MILITARISMO, GuildType.classify(2, 1, 0));
        assertEquals(GuildType.MILITARISMO, GuildType.classify(1, 3, 2));
        assertEquals(GuildType.MILITARISMO, GuildType.classify(2, 3, 1));

        // OLIGARQUIA when L >= 1 && O > 0 && O < M
        assertEquals(GuildType.OLIGARQUIA, GuildType.classify(1, 1, 2));
        assertEquals(GuildType.OLIGARQUIA, GuildType.classify(2, 1, 3));
        assertEquals("OLI", GuildType.OLIGARQUIA.getTag());

        // REPUBLICA when L >= 1 && O == M (with O > 0)
        assertEquals(GuildType.REPUBLICA, GuildType.classify(1, 1, 1));
        assertEquals(GuildType.REPUBLICA, GuildType.classify(2, 2, 2));
        assertEquals("REP", GuildType.REPUBLICA.getTag());

        // Fallback final: L > 1 && O == 0 && M > 0 -> OLIGARQUIA
        assertEquals(GuildType.OLIGARQUIA, GuildType.classify(2, 0, 1));
        assertEquals(GuildType.OLIGARQUIA, GuildType.classify(3, 0, 2));
    }

    @Test
    void multipleLeadersZeroLeadersAndDynamicTypeTransitions() {
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        UUID p3 = UUID.randomUUID();
        UUID p4 = UUID.randomUUID();

        java.util.List<GuildType> transitions = new java.util.ArrayList<>();
        manager.setOnTypeChanged((g, prev, next) -> transitions.add(next));

        Guild guild = manager.createGuild(p1, "P1", "Sistema", "SGG", GuildColor.GOLD).value();
        assertEquals(GuildType.EM_FORMACAO, guild.getType());
        assertFalse(guild.isOfficial());

        // Add 2nd member -> still EM_FORMACAO
        manager.invitePlayer(p1, "P1", p2, "P2");
        manager.acceptInvite(p2, "P2", guild.getId());
        assertEquals(GuildType.EM_FORMACAO, guild.getType());

        // Add 3rd member -> becomes official AUTOCRACIA (1L, 0O, 2M)
        manager.invitePlayer(p1, "P1", p3, "P3");
        manager.acceptInvite(p3, "P3", guild.getId());
        assertEquals(GuildType.AUTOCRACIA, guild.getType());
        assertTrue(guild.isOfficial());

        // Promote P2 to OFFICER -> (1L, 1O, 1M) -> REPUBLICA
        assertTrue(manager.setMemberRole(p1, p2, GuildRole.OFFICER).success());
        assertEquals(GuildType.REPUBLICA, guild.getType());

        // Officer P2 still cannot alter Leader P1 or promote P3
        assertFalse(manager.setMemberRole(p2, p1, GuildRole.MEMBER).success());
        assertFalse(manager.setMemberRole(p2, p3, GuildRole.OFFICER).success());

        // Promote P2 to LEADER -> multiple leaders! (2L, 0O, 1M) -> OLIGARQUIA
        assertTrue(manager.setMemberRole(p1, p2, GuildRole.LEADER).success());
        assertEquals(2, guild.getLeaderCount());
        assertEquals(GuildRole.LEADER, guild.getMember(p1).orElseThrow().getRole());
        assertEquals(GuildRole.LEADER, guild.getMember(p2).orElseThrow().getRole());
        assertEquals(GuildType.OLIGARQUIA, guild.getType());

        // Promote P3 to LEADER (with 2 leaders, opens a vote; P2 votes YES -> 2/2) -> (3L, 0O, 0M) -> COMUNA
        assertTrue(manager.setMemberRole(p1, p3, GuildRole.LEADER).success());
        int comVoteId = manager.getActiveVotes(guild.getId()).get(0).getId();
        assertTrue(manager.castVote(p2, comVoteId, true).success());
        assertEquals(GuildType.COMUNA, guild.getType());

        // One of the leaders can leave while another leader remains
        manager.invitePlayer(p1, "P1", p4, "P4");
        manager.acceptInvite(p4, "P4", guild.getId());
        assertTrue(manager.leaveGuild(p3).success()); // (2L, 0O, 1M) -> OLIGARQUIA
        assertEquals(GuildType.OLIGARQUIA, guild.getType());

        // Demote both leaders down to MEMBER (with 2 leaders, P2 demotion needs P2's vote) -> 0 leaders! -> ANARQUIA
        assertTrue(manager.setMemberRole(p1, p2, GuildRole.MEMBER).success());
        int demoteP2VoteId = manager.getActiveVotes(guild.getId()).get(0).getId();
        assertTrue(manager.castVote(p2, demoteP2VoteId, true).success()); // (1L, 0O, 2M) -> AUTOCRACIA
        assertEquals(GuildType.AUTOCRACIA, guild.getType());
        assertFalse(guild.isOpen());

        // Now only 1 leader (p1), demoting self is immediate!
        assertTrue(manager.setMemberRole(p1, p1, GuildRole.MEMBER).success()); // (0L, 0O, 3M) -> ANARQUIA
        assertEquals(0, guild.getLeaderCount());
        assertEquals(GuildType.ANARQUIA, guild.getType());
        // Anarquia automatically opens the guild
        assertTrue(guild.isOpen());
        assertFalse(transitions.isEmpty());
    }

    @Test
    void officerCanSelfDemoteFromMilitarismToAnarchy() {
        UUID leader = UUID.randomUUID();
        UUID officer = UUID.randomUUID();
        UUID memberA = UUID.randomUUID();
        UUID memberB = UUID.randomUUID();

        Guild guild = manager.createGuild(leader, "Lider", "Militar", "MIL", GuildColor.RED).value();
        manager.invitePlayer(leader, "Lider", officer, "Oficial");
        manager.acceptInvite(officer, "Oficial", guild.getId());
        manager.setMemberRole(leader, officer, GuildRole.OFFICER);
        manager.invitePlayer(leader, "Lider", memberA, "MA");
        manager.acceptInvite(memberA, "MA", guild.getId());
        manager.invitePlayer(leader, "Lider", memberB, "MB");
        manager.acceptInvite(memberB, "MB", guild.getId());

        // Leader demotes self to OFFICER -> (0L, 2O, 2M) -> MILITARISMO
        assertTrue(manager.setMemberRole(leader, leader, GuildRole.OFFICER).success());
        assertEquals(GuildType.MILITARISMO, guild.getType());

        // In MILITARISMO (0L, 2O), demoting another Officer requires Officer vote (not applied immediately); self-demote is immediate
        assertNull(manager.setMemberRole(officer, leader, GuildRole.MEMBER).value());
        assertEquals(GuildRole.OFFICER, guild.getMember(leader).orElseThrow().getRole());
        assertTrue(manager.setMemberRole(officer, officer, GuildRole.MEMBER).success()); // (0L, 1O, 3M) -> MILITARISMO
        assertEquals(GuildType.MILITARISMO, guild.getType());

        // Last officer demotes self to MEMBER -> (0L, 0O, 4M) -> ANARQUIA + auto-open
        assertTrue(manager.setMemberRole(leader, leader, GuildRole.MEMBER).success());
        assertEquals(GuildType.ANARQUIA, guild.getType());
        assertTrue(guild.isOpen());
    }

    @Test
    void openGuildToggleJoinAndAnarchyAutoOpenPersistInSqlite() throws Exception {
        UUID leader = UUID.randomUUID();
        UUID joiner = UUID.randomUUID();
        UUID third = UUID.randomUUID();

        Guild guild = manager.createGuild(leader, "Lider", "Livre", "LVR", GuildColor.GREEN).value();
        assertFalse(guild.isOpen());

        // Cannot join closed guild without invite
        assertFalse(manager.joinOpenGuild(joiner, "Joiner", guild.getId()).success());

        // Leader opens guild
        assertTrue(manager.setGuildOpen(leader, true).success());
        assertTrue(guild.isOpen());

        // Reload from SQLite and verify is_open persisted
        GuildManager reloaded = new GuildManager(storage, GuildSettings.defaults());
        reloaded.load();
        Guild persisted = reloaded.getGuildById(guild.getId()).orElseThrow();
        assertTrue(persisted.isOpen());

        // Player can join without invite
        assertTrue(reloaded.joinOpenGuild(joiner, "Joiner", persisted.getId()).success());
        assertTrue(reloaded.joinOpenGuild(third, "Third", persisted.getId()).success());
        assertEquals(3, persisted.getMemberCount());
        assertEquals(GuildType.AUTOCRACIA, persisted.getType());

        // Leader closes guild, then demotes self -> ANARQUIA forces it open again
        assertTrue(reloaded.setGuildOpen(leader, false).success());
        assertFalse(persisted.isOpen());
        assertTrue(reloaded.setMemberRole(leader, leader, GuildRole.MEMBER).success());
        assertEquals(GuildType.ANARQUIA, persisted.getType());
        assertTrue(persisted.isOpen());

        // When leaving ANARQUIA (member leaves -> T < 3 -> EM_FORMACAO), guild closes automatically
        assertTrue(reloaded.leaveGuild(third).success());
        assertEquals(GuildType.EM_FORMACAO, persisted.getType());
        assertFalse(persisted.isOpen());
    }

    @Test
    void votingStrictMajorityEarlyRejectionPersistenceAndExpiration() throws Exception {
        UUID l1 = UUID.randomUUID();
        UUID l2 = UUID.randomUUID();
        UUID l3 = UUID.randomUUID();
        UUID l4 = UUID.randomUUID();
        UUID target = UUID.randomUUID();

        Guild guild = manager.createGuild(l1, "L1", "Conselho", "CNS", GuildColor.BLUE).value();
        manager.invitePlayer(l1, "L1", l2, "L2");
        manager.acceptInvite(l2, "L2", guild.getId());
        manager.invitePlayer(l1, "L1", l3, "L3");
        manager.acceptInvite(l3, "L3", guild.getId());
        manager.invitePlayer(l1, "L1", l4, "L4");
        manager.acceptInvite(l4, "L4", guild.getId());
        manager.invitePlayer(l1, "L1", target, "Target");
        manager.acceptInvite(target, "Target", guild.getId());

        // With 1 leader, kick is immediate
        assertTrue(manager.setMemberRole(l1, l2, GuildRole.LEADER).success());
        // Now 2 leaders (l1, l2): promoting l3 to LEADER opens a vote (2/2 majority needed)
        OperationResult<GuildMember> voteOpen = manager.setMemberRole(l1, l3, GuildRole.LEADER);
        assertTrue(voteOpen.success());
        assertNull(voteOpen.value()); // not applied immediately
        assertEquals(GuildRole.MEMBER, guild.getMember(l3).orElseThrow().getRole());

        var votes = manager.getActiveVotes(guild.getId());
        assertEquals(1, votes.size());
        int vote1Id = votes.get(0).getId();
        assertEquals(1, votes.get(0).getYesCount()); // initiator l1 auto-voted YES

        // Anti-spam: duplicate identical vote is blocked
        assertFalse(manager.setMemberRole(l2, l3, GuildRole.LEADER).success());

        // Persist across SQLite reload before l2 votes
        GuildManager reloaded = new GuildManager(storage, GuildSettings.defaults());
        reloaded.load();
        assertEquals(1, reloaded.getActiveVotes(guild.getId()).size());

        // l2 votes YES -> 2/2 strict majority -> approved!
        assertTrue(reloaded.castVote(l2, vote1Id, true).success());
        assertTrue(reloaded.getActiveVotes(guild.getId()).isEmpty());
        assertEquals(GuildRole.LEADER, reloaded.getGuildById(guild.getId()).orElseThrow().getMember(l3).orElseThrow().getRole());

        // Now 3 leaders (l1, l2, l3): kick target opens a vote (2/3 majority needed)
        reloaded.kickMember(l1, target);
        int vote2Id = reloaded.getActiveVotes(guild.getId()).get(0).getId();
        // l2 votes NO (1 YES, 1 NO of 3) -> still undecided
        reloaded.castVote(l2, vote2Id, false);
        assertEquals(1, reloaded.getActiveVotes(guild.getId()).size());
        // l3 votes NO (1 YES, 2 NO of 3 -> 2 >= ceil(3/2.0)) -> rejected immediately!
        reloaded.castVote(l3, vote2Id, false);
        assertTrue(reloaded.getActiveVotes(guild.getId()).isEmpty());
        assertTrue(reloaded.getGuildById(guild.getId()).orElseThrow().hasMember(target));

        // 4 leaders (l1, l2, l3, l4): 3/4 majority needed; 2 NO -> early rejection
        reloaded.setMemberRole(l1, l4, GuildRole.LEADER); // opens vote with 3 leaders
        int promoteL4Id = reloaded.getActiveVotes(guild.getId()).get(0).getId();
        reloaded.castVote(l2, promoteL4Id, true); // 2/3 -> approved, now 4 leaders!
        assertEquals(4, reloaded.getGuildById(guild.getId()).orElseThrow().getLeaderCount());

        reloaded.kickMember(l1, target); // 1 YES of 4
        int vote4Id = reloaded.getActiveVotes(guild.getId()).get(0).getId();
        reloaded.castVote(l2, vote4Id, false); // 1 YES, 1 NO
        reloaded.castVote(l3, vote4Id, false); // 1 YES, 2 NO -> ceil(4/2.0)=2 -> rejected immediately!
        assertTrue(reloaded.getActiveVotes(guild.getId()).isEmpty());
        assertTrue(reloaded.getGuildById(guild.getId()).orElseThrow().hasMember(target));

        // Expiration / tie test: create expired vote directly in storage and verify expireVotes rejects it
        GuildVote expiredTie = storage.createVote(
                guild.getId(),
                com.lostguilds.model.GuildVoteAction.CLEAR_HOME,
                GuildRole.LEADER,
                l1, "L1", "home", "", "Teste expiração",
                java.util.Set.of(l1, l2, l3, l4),
                System.currentTimeMillis() - 120_000L,
                System.currentTimeMillis() - 1_000L
        );
        GuildManager reloaded2 = new GuildManager(storage, GuildSettings.defaults());
        reloaded2.load();
        assertTrue(reloaded2.getVoteById(expiredTie.getId()).isEmpty());
    }

    @Test
    void warTriggerAndMutualPeaceFlow() throws Exception {
        UUID leaderA = UUID.randomUUID();
        UUID officerA = UUID.randomUUID();
        UUID memberA = UUID.randomUUID();
        UUID leaderB = UUID.randomUUID();
        UUID officerB = UUID.randomUUID();
        UUID memberB = UUID.randomUUID();

        Guild guildA = manager.createGuild(leaderA, "LA", "Alfa", "ALF", GuildColor.RED).value();
        manager.invitePlayer(leaderA, "LA", officerA, "OA");
        manager.acceptInvite(officerA, "OA", guildA.getId());
        manager.setMemberRole(leaderA, officerA, GuildRole.OFFICER);
        manager.invitePlayer(leaderA, "LA", memberA, "MA");
        manager.acceptInvite(memberA, "MA", guildA.getId());

        Guild guildB = manager.createGuild(leaderB, "LB", "Beta", "BET", GuildColor.BLUE).value();
        manager.invitePlayer(leaderB, "LB", officerB, "OB");
        manager.acceptInvite(officerB, "OB", guildB.getId());
        manager.setMemberRole(leaderB, officerB, GuildRole.OFFICER);
        manager.invitePlayer(leaderB, "LB", memberB, "MB");
        manager.acceptInvite(memberB, "MB", guildB.getId());

        // Member killing Officer or Officer killing Member must NOT trigger war
        assertFalse(manager.handlePvpKill(memberA, officerB));
        assertFalse(manager.handlePvpKill(officerA, memberB));
        assertFalse(manager.handlePvpKill(leaderA, officerA)); // same guild
        assertFalse(manager.isInWar(guildA.getId()));

        // Officer A killing Officer B triggers WAR on both sides
        assertTrue(manager.handlePvpKill(officerA, officerB));
        assertTrue(manager.isInWar(guildA.getId()));
        assertTrue(manager.isInWar(guildB.getId()));
        assertEquals(GuildRelationType.WAR, manager.getRelation(guildA.getId(), guildB.getId()));
        assertEquals(GuildRelationType.WAR, manager.getRelation(guildB.getId(), guildA.getId()));

        // Duplicate kill while already at war does not re-trigger
        assertFalse(manager.handlePvpKill(leaderA, leaderB));

        // Guild A requests peace -> still at WAR until Guild B also accepts!
        OperationResult<GuildRelationType> peaceA = manager.requestOrAcceptPeace(leaderA, guildB.getId());
        assertTrue(peaceA.success());
        assertEquals(GuildRelationType.WAR, manager.getRelation(guildA.getId(), guildB.getId()));
        assertTrue(manager.hasPeaceRequested(guildA.getId(), guildB.getId()));

        // Reload from SQLite and confirm WAR + peace_requested persisted
        GuildManager reloaded = new GuildManager(storage, GuildSettings.defaults());
        reloaded.load();
        assertTrue(reloaded.isInWar(guildA.getId()));
        assertTrue(reloaded.hasPeaceRequested(guildA.getId(), guildB.getId()));

        // Guild B accepts peace -> mutual agreement ends WAR and restores NEUTRAL
        OperationResult<GuildRelationType> peaceB = reloaded.requestOrAcceptPeace(leaderB, guildA.getId());
        assertTrue(peaceB.success());
        assertEquals(GuildRelationType.NEUTRAL, peaceB.value());
        assertFalse(reloaded.isInWar(guildA.getId()));
        assertFalse(reloaded.isInWar(guildB.getId()));
        assertEquals(GuildRelationType.NEUTRAL, reloaded.getRelation(guildA.getId(), guildB.getId()));
        assertEquals(GuildRelationType.NEUTRAL, reloaded.getRelation(guildB.getId(), guildA.getId()));
    }

    @Test
    void leaderlessAnarchyAndMilitarismCanNegotiatePeaceAndElectLeaderViaVote() {
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        UUID a3 = UUID.randomUUID();
        UUID b1 = UUID.randomUUID();

        Guild guildA = manager.createGuild(a1, "A1", "Anarquica", "ANA", GuildColor.YELLOW).value();
        manager.invitePlayer(a1, "A1", a2, "A2");
        manager.acceptInvite(a2, "A2", guildA.getId());
        manager.invitePlayer(a1, "A1", a3, "A3");
        manager.acceptInvite(a3, "A3", guildA.getId());
        Guild guildB = manager.createGuild(b1, "B1", "Ordem", "ORD", GuildColor.BLUE).value();

        // Start war via Officer/Leader kill before demoting a1
        assertTrue(manager.handlePvpKill(a1, b1));
        assertTrue(manager.isInWar(guildA.getId()));

        // Demote a1 to MEMBER -> guildA becomes ANARQUIA (0L, 0O, 3M)
        assertTrue(manager.setMemberRole(a1, a1, GuildRole.MEMBER).success());
        assertEquals(GuildType.ANARQUIA, guildA.getType());

        // In ANARQUIA, any member can propose peace, opening a majority vote among all 3 members
        assertTrue(manager.requestOrAcceptPeace(a2, guildB.getId()).success());
        assertFalse(manager.hasPeaceRequested(guildA.getId(), guildB.getId()));
        int peaceVoteId = manager.getActiveVotes(guildA.getId()).get(0).getId();
        assertTrue(manager.castVote(a3, peaceVoteId, true).success()); // 2/3 majority
        assertTrue(manager.hasPeaceRequested(guildA.getId(), guildB.getId()));

        // Guild B accepts -> war ends
        assertTrue(manager.requestOrAcceptPeace(b1, guildA.getId()).success());
        assertFalse(manager.isInWar(guildA.getId()));

        // In ANARQUIA, members can also vote to elect a Leader
        assertTrue(manager.setMemberRole(a1, a1, GuildRole.LEADER).success());
        int electVoteId = manager.getActiveVotes(guildA.getId()).get(0).getId();
        assertTrue(manager.castVote(a2, electVoteId, true).success()); // 2/3 majority
        assertEquals(GuildRole.LEADER, guildA.getMember(a1).orElseThrow().getRole());
        assertEquals(GuildType.AUTOCRACIA, guildA.getType());
    }
}
