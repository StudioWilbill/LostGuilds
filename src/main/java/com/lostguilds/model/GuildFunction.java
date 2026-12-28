package com.lostguilds.model;

import org.bukkit.Material;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

public enum GuildFunction {
    NONE("Nenhuma", "&7", Material.BARRIER, "Sem função definida"),
    BUILDER("Construtor", "&e", Material.IRON_PICKAXE, "Haste I na base e -50% dano de queda"),
    SENTINEL("Sentinela", "&c", Material.SHIELD, "Resistência I + Velocidade I contra invasores"),
    FARMER("Fazendeiro", "&a", Material.WHEAT, "20% de chance de drop extra em plantações maduras"),
    HUNTER("Caçador", "&6", Material.BOW, "+20% dano PvE na base e 20% drop extra em animais"),
    MINER("Minerador", "&b", Material.DIAMOND_PICKAXE, "Visão Noturna (Y < 45) e 15% minério bruto extra"),
    ALCHEMIST("Alquimista", "&d", Material.BREWING_STAND, "Regeneração I na base e 25% economia de pó de blaze"),
    BLACKSMITH("Ferreiro", "&7", Material.ANVIL, "Resistência ao Fogo I e -20% custo na bigorna");

    private final String displayName;
    private final String colorCode;
    private final Material icon;
    private final String summary;

    GuildFunction(String displayName, String colorCode, Material icon, String summary) {
        this.displayName = displayName;
        this.colorCode = colorCode;
        this.icon = icon;
        this.summary = summary;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getColorCode() {
        return colorCode;
    }

    public Material getIcon() {
        return icon;
    }

    public String getSummary() {
        return summary;
    }

    public boolean isAssigned() {
        return this != NONE;
    }

    public static List<GuildFunction> selectableValues() {
        return Arrays.stream(values())
                .filter(f -> f != NONE)
                .toList();
    }

    public static Optional<GuildFunction> parse(String input) {
        if (input == null || input.isBlank()) {
            return Optional.empty();
        }
        String normalized = normalize(input);
        return switch (normalized) {
            case "NONE", "NENHUM", "NENHUMA", "SEM", "LIMPAR", "REMOVER" -> Optional.of(NONE);
            case "BUILDER", "CONSTRUTOR" -> Optional.of(BUILDER);
            case "SENTINEL", "SENTINELA" -> Optional.of(SENTINEL);
            case "FARMER", "FAZENDEIRO" -> Optional.of(FARMER);
            case "HUNTER", "CACADOR" -> Optional.of(HUNTER);
            case "MINER", "MINERADOR" -> Optional.of(MINER);
            case "ALCHEMIST", "ALQUIMISTA" -> Optional.of(ALCHEMIST);
            case "BLACKSMITH", "FERREIRO" -> Optional.of(BLACKSMITH);
            default -> Optional.empty();
        };
    }

    public static GuildFunction fromNameOrDefault(String name) {
        return parse(name).orElse(NONE);
    }

    private static String normalize(String input) {
        String upper = input.trim().toUpperCase(Locale.ROOT);
        return upper
                .replace('Ç', 'C')
                .replace('Ã', 'A')
                .replace('Á', 'A')
                .replace('Â', 'A')
                .replace('É', 'E')
                .replace('Ê', 'E')
                .replace('Í', 'I')
                .replace('Ó', 'O')
                .replace('Ô', 'O')
                .replace('Õ', 'O')
                .replace('Ú', 'U');
    }
}
