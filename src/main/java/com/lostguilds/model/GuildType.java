package com.lostguilds.model;

/**
 * Deterministic guild government/power structure classification based on member role distribution.
 */
public enum GuildType {
    EM_FORMACAO("Em Formação", "FOR", false, "&7"),
    COMUNA("Comuna", "COM", true, "&a"),
    ANARQUIA("Anarquia", "ANA", true, "&e"),
    MILITARISMO("Militarismo", "MIL", true, "&c"),
    AUTOCRACIA("Autocracia", "AUT", true, "&6"),
    OLIGARQUIA("Oligarquia", "OLI", true, "&5"),
    REPUBLICA("República", "REP", true, "&b");

    private final String displayName;
    private final String tag;
    private final boolean official;
    private final String colorCode;

    GuildType(String displayName, String tag, boolean official, String colorCode) {
        this.displayName = displayName;
        this.tag = tag;
        this.official = official;
        this.colorCode = colorCode;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getTag() {
        return tag;
    }

    public boolean isOfficial() {
        return official;
    }

    public String getColorCode() {
        return colorCode;
    }

    public String getFormattedName() {
        return colorCode + displayName + " &8(" + tag + ")";
    }

    /**
     * Classifies a guild deterministically from role counts:
     * L = leaders, O = officers, M = regular members.
     */
    public static GuildType classify(int leaders, int officers, int members) {
        int l = Math.max(0, leaders);
        int o = Math.max(0, officers);
        int m = Math.max(0, members);
        int total = l + o + m;

        if (total < 3) {
            return EM_FORMACAO;
        }
        if (l == total) {
            return COMUNA;
        }
        if (m == total) {
            return ANARQUIA;
        }
        if (l == 0 && o > 0) {
            return MILITARISMO;
        }
        if (l == 1 && o == 0 && m > 0) {
            return AUTOCRACIA;
        }
        if (l >= 1 && o > 0 && o > m) {
            return MILITARISMO;
        }
        if (l >= 1 && o > 0 && o < m) {
            return OLIGARQUIA;
        }
        if (l >= 1 && o == m) {
            return REPUBLICA;
        }
        // Fallback: L > 1 && O == 0 && M > 0
        return OLIGARQUIA;
    }
}
