package com.lostguilds.model;

public enum GuildVoteAction {
    KICK_MEMBER("Expulsar membro"),
    INVITE_PLAYER("Convidar jogador"),
    PROMOTE_MEMBER("Promover membro"),
    DEMOTE_MEMBER("Rebaixar membro"),
    TRANSFER_LEADERSHIP("Transferir liderança"),
    SET_FUNCTION("Definir função"),
    APPROVE_FUNCTION("Aprovar função"),
    REJECT_FUNCTION("Recusar função"),
    SET_HOME("Definir base"),
    CLEAR_HOME("Remover base"),
    UPDATE_APPEARANCE("Editar visual"),
    SET_BANNER("Definir bandeira"),
    CLEAR_BANNER("Remover bandeira"),
    DISBAND_GUILD("Desfazer guilda"),
    SET_OPEN("Alterar entrada aberta/fechada"),
    REQUEST_ALLY("Pedir/aceitar aliança"),
    ACCEPT_ALLY("Aceitar aliança"),
    SET_RIVAL("Marcar rival"),
    SET_NEUTRAL("Tornar neutra"),
    REQUEST_PEACE("Pedir/aceitar paz");

    private final String displayName;

    GuildVoteAction(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    public static GuildVoteAction fromName(String name) {
        if (name == null) {
            return null;
        }
        try {
            return GuildVoteAction.valueOf(name.toUpperCase());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
