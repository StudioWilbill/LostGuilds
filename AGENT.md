# AGENT.md — Guia de Desenvolvimento do LostGuilds

Este documento é a referência fixa para sessões futuras de desenvolvimento no repositório **LostGuilds**. Todas as informações abaixo refletem estritamente a estrutura, dependências e regras atualmente implementadas no projeto.

---

## 1. Visão Geral e Stack

- **Plugin:** `LostGuilds` (`com.lostguilds:LostGuilds`, versão atual `1.3.0` no `pom.xml`), classe principal `com.lostguilds.LostGuildsPlugin`.
- **Objetivo:** Sistema de guildas crossplay (Java e Bedrock) com identidade visual (chat, nametag, tablist, estandarte), baú compartilhado da guilda, diplomacia (aliada/rival/neutra), proteção de base (Safe Area), funções na base, baú duplo de recuperação na morte e avisos globais em Boss Bar.
- **Plataforma alvo:** Paper `1.21+` (`io.papermc.paper:paper-api:1.21.4-R0.1-SNAPSHOT`, `api-version: '1.21'` no `plugin.yml`).
- **Java:** Java `21` (`<maven.compiler.release>21</maven.compiler.release>`).
- **Persistência:** SQLite (`guilds.db` no diretório de dados do plugin; `org.xerial:sqlite-jdbc:3.49.1.0` em escopo `test`).
- **Integrações opcionais (`softdepend` no `plugin.yml`):**
  - `floodgate` (`org.geysermc.floodgate:api:2.2.5-SNAPSHOT` + Cumulus `SimpleForm`) — formulários nativos para jogadores Bedrock.
  - `PlaceholderAPI` (`me.clip:placeholderapi:2.11.6`) — registra `LostGuildsExpansion` (`%lostguilds_*%`).

---

## 2. Estrutura do Projeto

- `src/main/java/com/lostguilds/LostGuildsPlugin.java` — Ciclo de vida (`onEnable`, `onDisable`, `reloadPluginConfig`), inicialização de storage/managers e registro de comandos e listeners.
- `src/main/java/com/lostguilds/command/`
  - `GuildCommand` — Comando `/guild` (aliases: `g`, `guilda`, `guildas`, `lostguilds`) e tab completion.
  - `GuildChatCommand` — Comando `/guildchat` (alias: `gc`) para chat interno ou alternância do modo de chat da guilda.
- `src/main/java/com/lostguilds/service/`
  - `GuildManager` — Regras de negócio, persistência coordenada e caches em memória.
  - `GuildSettings` — Configurações tipadas lidas do `config.yml`.
  - `OperationResult` — Retorno padronizado de operações de serviço.
- `src/main/java/com/lostguilds/model/` — Modelos e enums: `Guild`, `GuildMember`, `GuildRole`, `GuildType`, `GuildFunction`, `GuildFunctionRequest`, `GuildHome`, `GuildInvite`, `GuildColor`, `GuildRelationType` (inclui `WAR`), `AllyRequest`, `GuildVote`, `GuildVoteAction`.
- `src/main/java/com/lostguilds/storage/`
  - `GuildStorage` — Conexão SQLite, criação de tabelas, migrações (`ALTER TABLE`), queries CRUD e fila assíncrona single-thread (`submitWrite`/`flushWrites`).
- `src/main/java/com/lostguilds/protection/`
  - `BaseProtectionListener` — Proteção da Safe Area ao redor da home da guilda e do spawn do mundo (`world.getSpawnLocation()`).
  - `EndDimensionListener` — Bloqueia ativação e entrada em portais para o The End quando `dimensions.end: false`.
  - `WarDeathListener` — Gatilho automático de guerra (`WAR`) em `PlayerDeathEvent`.
- `src/main/java/com/lostguilds/chest/`
  - `GuildChestManager` — Baú compartilhado da guilda (`/guild chest`, 27 slots).
  - `DeathChestListener` — Baú duplo de espólio na base ao morrer.
- `src/main/java/com/lostguilds/function/`
  - `GuildFunctionService` — Tarefa periódica e aplicação de bônus das funções dentro da Safe Area.
  - `GuildFunctionListener` — Eventos de gameplay das funções (queda, colheita, mineração, combate PvE, bigorna, poções).
- `src/main/java/com/lostguilds/ui/`
  - `PlatformUI` — Roteador que detecta Java vs Bedrock (`isBedrockPlayer`).
  - `JavaGui` — Menus baseados em inventário (`Inventory`) para Java.
  - `BedrockForms` — Formulários nativos via Floodgate/Cumulus para Bedrock.
- `src/main/java/com/lostguilds/visual/`
  - `VisualManager` — Mensagens prefixadas, tradução de cores (`&`) e Scoreboard Teams (nametag/tablist).
  - `ChatListener` — Formatação de tag no chat e roteamento do `/gc`.
  - `BossBarAnnouncementManager` — Comandos `/aviso` e `/pararaviso` e sincronização da Boss Bar.
  - `BannerSerializer` — Serialização/desserialização da bandeira da guilda.
  - `LostGuildsExpansion` — Expansão opcional do PlaceholderAPI.
- `src/main/resources/` — `plugin.yml` e `config.yml`.
- `src/test/java/com/lostguilds/service/GuildManagerTest.java` — Testes unitários JUnit 5 com SQLite temporário (`@TempDir`).

---

## 3. Comandos de Build e Teste

O projeto utiliza Maven com wrapper (`mvnw` / `mvnw.cmd`) e `defaultGoal` configurado como `clean package` no `pom.xml`.

- **Compilar o projeto (Windows PowerShell):**
  ```powershell
  .\mvnw.cmd compile
  ```
- **Rodar testes unitários (JUnit 5):**
  ```powershell
  .\mvnw.cmd test
  ```
- **Gerar o `.jar` final (em `target/LostGuilds-1.3.0.jar`):**
  ```powershell
  .\mvnw.cmd clean package
  ```

*(Em ambientes Linux/macOS, substituir `.\mvnw.cmd` por `./mvnw`.)*

---

## 4. Arquitetura e Regras de Performance

- **Cache em memória obrigatório em eventos quentes:**
  - `GuildManager` mantém caches concorrentes (`ConcurrentHashMap` / `ConcurrentHashMap.newKeySet()`): `guildsById`, `playerToGuild`, `homesByWorld`, `relations`, `peaceRequests`, `pendingInvites`, `pendingAllyRequests`, `pendingFunctionRequests`, `activeVotes`, `voteIdToGuild`, `lastFunctionChangeAt` e `guildChatToggled`.
  - Listeners frequentes (`BaseProtectionListener`, `GuildFunctionListener`, `ChatListener`, `WarDeathListener`) devem consultar exclusivamente esses caches em memória (`getGuildProtecting`, `getGuildOf`, `getMemberFunction`, `handlePvpKill`). **Nunca** executar consultas SQLite dentro de listeners de eventos quentes.
- **Persistência SQLite, escritas assíncronas e migrações seguras:**
  - `GuildStorage.init()` ativa `PRAGMA foreign_keys = ON;` e `PRAGMA journal_mode = WAL;`.
  - Escritas não bloqueantes (`GuildChestManager`, `updateKnownPlayerName`, limpeza/expiração de votos) usam `GuildStorage.submitWrite(...)` na fila single-thread `LostGuilds-SQLite-Writer`, com `flushWrites()` em `loadAll()` e aguardo de término em `close()`.
  - Novas colunas em tabelas existentes são adicionadas de forma idempotente via `PRAGMA table_info(...)` + `ALTER TABLE` (`guilds.is_open`, `guild_relations.peace_requested`, `guild_members.function_role`), além das tabelas `guild_votes`, `guild_vote_eligible` e `guild_vote_ballots`.
- **`PersistentDataContainer` (PDC) em blocos/baús:**
  - Metadados persistentes de blocos devem usar `PersistentDataContainer` com `NamespacedKey`.
  - Exemplo existente em `DeathChestListener`: `NamespacedKey(plugin, "death_chest")` (`BYTE`) e `NamespacedKey(plugin, "death_chest_owner")` (`STRING` com o UUID do dono).

---

## 5. Regras de Negócio Críticas (Não Quebrar)

- **Hierarquia + Função + Autoridade:**
  - Existem apenas **3 cargos de hierarquia** em `GuildRole`: `LEADER` (`Líder`, peso 3), `OFFICER` (`Oficial`, peso 2) e `MEMBER` (`Membro`, peso 1), sem limite máximo ou mínimo de vagas (guildas podem ter múltiplos Líderes ou 0 Líderes), mais **1 função opcional** em `GuildFunction`.
  - `OFFICER` (`Oficial`) nunca altera, promove, rebaixa ou expulsa `LEADER` nem outro `OFFICER` quando há Líderes, mas pode se auto-rebaixar para `MEMBER`.
  - Quando `L == 0` (`getEffectiveDecisionRole`), a autoridade administrativa recai sobre `OFFICER` (`Militarismo`) ou `MEMBER` (`Anarquia`), passando por votação da maioria quando houver 2+ integrantes no cargo decisório.
  - A troca de função solicitada por membros/oficiais exige aprovação da autoridade da guilda (ou votação se houver 2+ no cargo), persistida em `guild_function_requests` e `guild_members.function_role`, respeitando `guild-functions.cooldown-after-approval-seconds`.
- **SGG (Classificação, Votação e Guerra):**
  - `GuildType` recalcula o tipo em memória (`EM_FORMACAO`, `COMUNA`, `ANARQUIA`, `MILITARISMO`, `AUTOCRACIA`, `OLIGARQUIA`, `REPUBLICA`). Guildas em `ANARQUIA` ficam abertas (`is_open = true`) automaticamente até deixarem o estado.
  - Ações de decisão abrem `GuildVote` quando `quantidade_no_cargo > 1` (maioria estrita `SIM > total/2`, rejeição antecipada `NÃO >= ceil(total/2.0)`, expiração em `sgg.voting.expiration-minutes`). Notificações pós-ação disparam via callbacks do `GuildManager`.
  - `WarDeathListener` coloca ambas as guildas em `WAR` quando `Líder/Oficial` mata `Líder/Oficial` de outra guilda; a guerra só termina quando ambos os lados confirmam `/g paz`.
- **Safe Area (`BaseProtectionListener`):**
  - Unifica as zonas via `ProtectionZone` (`spawn:<mundo>` e `guild:<id>`), dando prioridade ao spawn do mundo.
  - **Base da guilda:** raio configurável em `base-protection.radius` (padrão `100` blocos) ao redor de `GuildHome`, com bloqueio de sobreposição (`base-protection.prevent-overlapping-homes: true`).
  - **Spawn do mundo:** controlado por `spawn-protection.enabled` (padrão `true`) e `spawn-protection.radius` (padrão `100`, com fallback para `base-protection.radius`). Consulta `world.getSpawnLocation()` dinamicamente (apenas em `World.Environment.NORMAL`), atualizando automaticamente ao rodar `/setworldspawn`.
  - Protege contra quebra/colocação de blocos, baldes, pistões cruzando a borda, fluxo de líquidos, dispensers, `EntityChangeBlockEvent`, pisoteio em `FARMLAND`, entidades (`Hanging`, `ArmorStand`, animais e aldeões), explosões (`prevent-explosions`), fogo (`prevent-fire`) e acesso a containers/blocos interativos (`block-container-access`, considerando `block-ally-interaction` apenas em bases de guilda).
  - Bypass exclusivamente via permissões `lostguilds.admin` ou `lostguilds.bypass` (no spawn, não há liberação para membros/aliados).
- **Controle do The End (`EndDimensionListener`):**
  - Controlado por `dimensions.end` no `config.yml` (padrão `false`), lido dinamicamente (reativável com `/g reload`).
  - Enquanto `false`, cancela `PlayerInteractEvent` (`END_PORTAL_FRAME` + `ENDER_EYE`), `PlayerPortalEvent` (`END_PORTAL`, `END_GATEWAY` ou destino `THE_END`) e `EntityPortalEvent` com destino `THE_END`.
- **Death Chest (`DeathChestListener`):**
  - Pré-carrega chunks descarregados de forma assíncrona (`world.getChunkAtAsync`) antes de posicionar ou reutilizar o baú.
  - Se o jogador já tiver um baú de espólio na base (`death_chest_owner`), os novos itens são inseridos no baú existente sem criar outro baú duplo.
  - Baú duplo orientado com `Chest.Type.RIGHT` e `Chest.Type.LEFT`, protegido contra explosões (`EntityExplodeEvent`/`BlockExplodeEvent`), contra extração por funis (`InventoryMoveItemEvent`) e contra farm de bloco (`event.setDropItems(false)`).
- **Boss Bar (`BossBarAnnouncementManager`):**
  - Comandos `/aviso` e `/pararaviso` (permissão `lostguilds.admin`) controlam uma `BossBar` global.
  - Sincronizada automaticamente no `PlayerJoinEvent` (e ocultada no `PlayerQuitEvent`) e encerrada com limpeza no `onDisable()` (`bossBarManager.shutdown()`).

---

## 6. Compatibilidade Crossplay (Java & Bedrock)

- Toda nova interface ou interação de menu deve passar pelo roteador `PlatformUI` (`isBedrockPlayer(player)`), implementando suporte tanto para inventários no Java (`JavaGui`) quanto para formulários nativos via Floodgate/Cumulus no Bedrock (`BedrockForms`).
- Evitar depender de componentes de hover ou clique (`HoverEvent`/`ClickEvent`) em mensagens essenciais; quando usados no Java (como em convites, pedidos de aliança ou solicitações de função), fornecer alternativa em texto simples com instruções de comando para jogadores Bedrock e usar códigos de cor `&` compatíveis via `VisualManager.colorize`.

---

## 7. Convenções e Fluxo de Entrega

- Manter textos, mensagens ao jogador e logs em **Português (PT-BR)**, seguindo o padrão de formatação de `VisualManager` e o prefixo configurado em `messages.prefix` no `config.yml`.
- Ao adicionar novas funcionalidades ou configurações:
  1. Atualizar `src/main/resources/config.yml` com valores padrão seguros.
  2. Atualizar `src/main/resources/plugin.yml` caso haja novos comandos, aliases ou permissões.
  3. Adicionar ou atualizar testes unitários em `src/test/java/com/lostguilds/service/GuildManagerTest.java` quando aplicável.
  4. Validar que `.\mvnw.cmd test` e `.\mvnw.cmd clean package` concluem sem erros antes de finalizar a entrega.
