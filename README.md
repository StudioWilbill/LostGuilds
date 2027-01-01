# Lost Guilds
<img width="256" height="256" alt="Ícone do plugin: Lost Guilds" src="https://github.com/user-attachments/assets/5f7a0c06-886b-41b1-9699-9a60726c43f5" />

Plugin de guildas para Paper 1.21+ com suporte a Geyser e Floodgate.

O plugin exibe a tag colorida da guilda no chat, acima da cabeça do jogador e na lista do TAB. No celular (Bedrock), o comando `/g` abre menus nativos com botões e formulários. No PC (Java), abre um menu de baú clicável, além dos comandos no chat com Tab Complete.

## O que tem no plugin

- Criação e gerenciamento de guildas com nome, tag (2 a 5 caracteres), 12 opções de cor e hierarquia de 3 cargos (Líder, Oficial e Membro), com suporte a múltiplos Líderes ou 0 Líderes.
- **Sistema Genérico de Guildas (SGG):**
  - Classificação automática da estrutura de poder (`Em Formação [FOR]`, `Autocracia [AUT]`, `Militarismo [MIL]`, `Oligarquia [OLI]`, `República [REP]`, `Comuna [COM]` e `Anarquia [ANA]`).
  - **Votação da Maioria (`/g votacoes` / `/g votar`):** quando um cargo de decisão possui 2+ membros, ações administrativas abrem votação por maioria estrita com persistência em SQLite. Em guildas sem Líderes, a decisão passa para os Oficiais (`Militarismo`) ou para votação entre todos os Membros (`Anarquia`).
  - **Status Automático "Em Guerra" (`/g paz`):** matar um Líder ou Oficial de outra guilda coloca ambas em guerra automática até que ambos os lados assinem a paz.
- **Guilda Aberta (`/g aberta` / `/g entrar <tag>`):** permite entrada livre sem convite; guildas em `Anarquia` ficam abertas automaticamente.
- **1 Cargo de Hierarquia + 1 Cargo de Função:** cada membro pode ter uma função opcional (`Construtor`, `Sentinela`, `Fazendeiro`, `Caçador`, `Minerador`, `Alquimista`, `Ferreiro`) com benefícios ativos apenas dentro da Safe Area da própria base e troca mediante aprovação do Líder.
- Bandeira da guilda: o líder segura qualquer bandeira feita no tear e salva ela como bandeira oficial da guilda.
- Baú da guilda (`/g chest`): inventário compartilhado de 27 slots salvo em SQLite, com travas contra duplicação.
- Mapa Web embutido (`/g mapa`): servidor HTTP próprio na porta `8123` (configurável em `web-map`) com visão 2D e 2.5D inclinada, atualização de construções em tempo real, Safe Areas coloridas, linhas de guerra/aliança e cabeça dos jogadores online no hover.
- Base da guilda (`/g sethome` / `/g home`): o líder salva as coordenadas da base para os membros consultarem (apenas exibição de coordenadas, sem teleporte).
- Área protegida da base (Safe Area): protege um raio configurável ao redor da base (padrão de 100 blocos horizontais) contra quebra/colocação de blocos, fogo, baldes, explosões, pistões, fluidos, dispensers, pisoteio de plantações, entidades decorativas/animais/aldeões e acesso a baús/containers por não-membros, além de impedir bases sobrepostas.
- Área protegida do spawn do mundo (`spawn-protection`): aplica as mesmas regras da Safe Area ao redor do `/setworldspawn` (atualiza automaticamente se o spawn do mundo mudar, apenas em mundos Overworld; bypass via `lostguilds.admin`/`lostguilds.bypass`).
- Controle do The End (`dimensions.end`): desativado por padrão (`false`), impedindo colocar Olhos do Ender em molduras do portal e atravessar portais para o The End; basta mudar para `true` no `config.yml` e usar `/g reload` para reativar.
- Baú de recuperação ao morrer: se a guilda tiver uma base definida, os itens do jogador são guardados em um baú duplo (54 slots) na base, com título na cor da guilda, acesso exclusivo do dono e proteção contra explosões e funis. Se o jogador já tiver um baú de espólio na base, os novos itens são inseridos nele em vez de criar outro baú.
- Avisos globais na Boss Bar (`/aviso` / `/pararaviso`): administradores exibem comunicados globais para jogadores Java e Bedrock com códigos de cor `&`, com exibição automática para quem entrar durante o aviso.
- Diplomacia: pedidos de aliança entre guildas e marcação de guildas rivais.
- Chat privado da guilda (`/gc`) com opção de deixar ativado ou desativado.
- Integração opcional com PlaceholderAPI e salvamento automático em `plugins/LostGuilds/guilds.db`.

## Instalação

1. Compile o projeto:
   - Windows: `.\mvnw.cmd clean package`
   - Linux/macOS: `./mvnw clean package`
2. Coloque o arquivo `target/LostGuilds.jar` na pasta `plugins/` do servidor Paper.
3. Deixe o Geyser e o Floodgate instalados caso queira os menus nativos no Bedrock.
4. Inicie o servidor para gerar o `plugins/LostGuilds/config.yml` e o banco `guilds.db`.

Se você preferir formatar o chat ou o TAB com outro plugin (EssentialsChat, LPC, TAB), basta desativar a exibição nativa no `config.yml` e usar os placeholders abaixo.

## Comandos

| Comando | Função |
|---|---|
| `/g` (ou `/guild`, `/guilda`) | Abre o menu da guilda |
| `/g criar <TAG> <Nome>` | Cria uma nova guilda |
| `/g convidar <jogador>` | Convida um jogador online |
| `/g aceitar [tag]` / `/g recusar [tag]` | Aceita ou recusa um convite |
| `/g entrar <tag\|nome>` / `/g aberta` | Entra em uma guilda aberta ou alterna entrada livre (Líder) |
| `/g tag <nova>` / `/g cor <cor>` / `/g renomear <nome>` | Altera o visual da guilda (Líder) |
| `/g bandeira [definir\|pegar\|remover]` | Define a bandeira na mão, pega uma cópia ou remove |
| `/g chest` (ou `/g bau`) | Abre o baú compartilhado da guilda (27 slots) |
| `/g sethome` / `/g home` / `/g delhome` | Marca, exibe ou remove as coordenadas da base da guilda (sem teleporte) |
| `/g aliada <tag>` / `/g rival <tag>` / `/g neutra <tag>` | Gerencia guildas aliadas e rivais |
| `/g paz <tag\|nome>` / `/g cancelarpaz <tag\|nome>` | Solicita, aceita ou cancela acordo de paz em guerra |
| `/g votacoes` / `/g votar <id> <sim\|nao>` | Lista ou registra voto em decisões da maioria |
| `/g diplomacia` | Abre o menu de diplomacia |
| `/g promover` / `/g rebaixar` / `/g expulsar <membro>` | Gerencia cargos e membros |
| `/g transferir <membro>` | Passa a liderança para outro membro |
| `/g funcao [pedir\|definir\|aprovar\|recusar]` | Abre o menu de funções, solicita troca ou gerencia funções (Líder) |
| `/g mapa` | Gera o link do Mapa Web já centralizado na base da guilda ou posição atual |
| `/g info [tag]` / `/g listar` | Mostra informações de uma guilda ou lista todas |
| `/g sair` / `/g desfazer` | Sai ou apaga a guilda |
| `/gc [mensagem]` | Envia mensagem no chat da guilda ou alterna o modo chat da guilda |
| `/g reload` | Recarrega o `config.yml` (permissão `lostguilds.admin`) |
| `/aviso <mensagem>` (ou `/bossbar`) | Exibe ou atualiza um aviso global na Boss Bar (permissão `lostguilds.admin`) |
| `/pararaviso` (ou `/avisooff`, `/hidebossbar`) | Remove o aviso global da Boss Bar (permissão `lostguilds.admin`) |

## Placeholders (PlaceholderAPI)

- `%lostguilds_tag%` (tag pura, ex: `LOST`)
- `%lostguilds_tag_formatted%` (tag formatada com cor e colchetes)
- `%lostguilds_name%` (nome da guilda)
- `%lostguilds_color%` (código de cor da guilda)
- `%lostguilds_role%` (cargo do jogador)
- `%lostguilds_function%` (função do jogador na guilda)
- `%lostguilds_members%` (quantidade de membros)
- `%lostguilds_allies%` (quantidade de guildas aliadas)
- `%lostguilds_rivals%` (quantidade de guildas rivais)
- `%lostguilds_home%` (coordenadas da base da guilda, se marcada)
- `%lostguilds_has_guild%` (`true` ou `false`)
- `%lostguilds_type%` (nome do tipo de guilda, ex: `Comuna`)
- `%lostguilds_type_tag%` (sigla do tipo de guilda, ex: `COM`)
- `%lostguilds_official%` (`true` ou `false` se a guilda já é oficial com 3+ membros)
- `%lostguilds_wars%` (quantidade de guerras ativas)
- `%lostguilds_in_war%` (`true` ou `false` se a guilda está em guerra)

## Permissões

- `lostguilds.use` — Permite usar o sistema de guildas (`default: true`)
- `lostguilds.create` — Permite criar uma guilda (`default: true`)
- `lostguilds.admin` — Permite recarregar configurações e administrar guildas (`default: op`)
- `lostguilds.bypass` — Ignora a proteção de área das bases de guildas e do spawn do mundo (`default: op`)
