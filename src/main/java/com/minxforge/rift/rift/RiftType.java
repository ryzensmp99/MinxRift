package com.minxforge.rift.rift;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.EntityType;

import java.util.Locale;

public enum RiftType {
    E_RANK(
            "E-Rank Gate",
            1,
            NamedTextColor.GRAY,
            BossBar.Color.WHITE,
            Color.fromRGB(160, 195, 220),
            Color.fromRGB(90, 120, 160),
            Particle.END_ROD,
            Particle.PORTAL,
            240,
            EntityType.ZOMBIE,
            "Rift Stalker",
            80.0,
            14,
            Material.COBBLESTONE,
            Material.MOSSY_COBBLESTONE,
            Material.STONE_BRICKS,
            Material.STONE_BRICK_WALL,
            Material.GLOWSTONE
    ),
    C_RANK(
            "C-Rank Gate",
            2,
            NamedTextColor.GREEN,
            BossBar.Color.GREEN,
            Color.fromRGB(60, 220, 160),
            Color.fromRGB(30, 130, 100),
            Particle.ELECTRIC_SPARK,
            Particle.PORTAL,
            300,
            EntityType.SKELETON,
            "Crypt Warden",
            140.0,
            16,
            Material.STONE_BRICKS,
            Material.CRACKED_STONE_BRICKS,
            Material.POLISHED_ANDESITE,
            Material.DEEPSLATE_BRICK_WALL,
            Material.SEA_LANTERN
    ),
    B_RANK(
            "B-Rank Gate",
            3,
            NamedTextColor.AQUA,
            BossBar.Color.BLUE,
            Color.fromRGB(60, 165, 255),
            Color.fromRGB(40, 80, 210),
            Particle.SOUL_FIRE_FLAME,
            Particle.REVERSE_PORTAL,
            360,
            EntityType.WITHER_SKELETON,
            "Azure Vanguard",
            210.0,
            18,
            Material.DEEPSLATE_BRICKS,
            Material.POLISHED_DEEPSLATE,
            Material.CHISELED_DEEPSLATE,
            Material.POLISHED_DEEPSLATE_WALL,
            Material.SOUL_LANTERN
    ),
    A_RANK(
            "A-Rank Gate",
            4,
            NamedTextColor.LIGHT_PURPLE,
            BossBar.Color.PURPLE,
            Color.fromRGB(190, 70, 255),
            Color.fromRGB(100, 25, 190),
            Particle.WITCH,
            Particle.DRAGON_BREATH,
            420,
            EntityType.BLAZE,
            "Void Archon",
            300.0,
            20,
            Material.BLACKSTONE,
            Material.POLISHED_BLACKSTONE_BRICKS,
            Material.GILDED_BLACKSTONE,
            Material.POLISHED_BLACKSTONE_WALL,
            Material.AMETHYST_BLOCK
    ),
    S_RANK_RED_GATE(
            "S-Rank Red Gate",
            5,
            NamedTextColor.RED,
            BossBar.Color.RED,
            Color.fromRGB(255, 35, 35),
            Color.fromRGB(120, 0, 15),
            Particle.FLAME,
            Particle.SOUL_FIRE_FLAME,
            540,
            EntityType.WARDEN,
            "Crimson Sovereign",
            480.0,
            22,
            Material.NETHER_BRICKS,
            Material.CRIMSON_HYPHAE,
            Material.OBSIDIAN,
            Material.RED_NETHER_BRICK_WALL,
            Material.SHROOMLIGHT
    );

    private final String displayName;
    private final int tierLevel;
    private final NamedTextColor chatColor;
    private final BossBar.Color barColor;
    private final Color primaryColor;
    private final Color secondaryColor;
    private final Particle primaryParticle;
    private final Particle secondaryParticle;
    private final int defaultDurationSeconds;
    private final EntityType bossEntityType;
    private final String bossName;
    private final double bossHealth;
    private final int arenaRadius;
    private final Material floorMaterial;
    private final Material accentMaterial;
    private final Material pillarMaterial;
    private final Material wallMaterial;
    private final Material ambientGlowMaterial;

    RiftType(
            String displayName,
            int tierLevel,
            NamedTextColor chatColor,
            BossBar.Color barColor,
            Color primaryColor,
            Color secondaryColor,
            Particle primaryParticle,
            Particle secondaryParticle,
            int defaultDurationSeconds,
            EntityType bossEntityType,
            String bossName,
            double bossHealth,
            int arenaRadius,
            Material floorMaterial,
            Material accentMaterial,
            Material pillarMaterial,
            Material wallMaterial,
            Material ambientGlowMaterial
    ) {
        this.displayName = displayName;
        this.tierLevel = tierLevel;
        this.chatColor = chatColor;
        this.barColor = barColor;
        this.primaryColor = primaryColor;
        this.secondaryColor = secondaryColor;
        this.primaryParticle = primaryParticle;
        this.secondaryParticle = secondaryParticle;
        this.defaultDurationSeconds = defaultDurationSeconds;
        this.bossEntityType = bossEntityType;
        this.bossName = bossName;
        this.bossHealth = bossHealth;
        this.arenaRadius = arenaRadius;
        this.floorMaterial = floorMaterial;
        this.accentMaterial = accentMaterial;
        this.pillarMaterial = pillarMaterial;
        this.wallMaterial = wallMaterial;
        this.ambientGlowMaterial = ambientGlowMaterial;
    }

    public static RiftType fromString(String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        String normalized = input.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        return switch (normalized) {
            case "E", "E_RANK" -> E_RANK;
            case "C", "C_RANK" -> C_RANK;
            case "B", "B_RANK" -> B_RANK;
            case "A", "A_RANK" -> A_RANK;
            case "S", "S_RANK", "RED", "RED_GATE", "S_RANK_RED_GATE" -> S_RANK_RED_GATE;
            default -> null;
        };
    }

    public String getDisplayName() {
        return displayName;
    }

    public int getTierLevel() {
        return tierLevel;
    }

    public NamedTextColor getChatColor() {
        return chatColor;
    }

    public BossBar.Color getBarColor() {
        return barColor;
    }

    public Color getPrimaryColor() {
        return primaryColor;
    }

    public Color getSecondaryColor() {
        return secondaryColor;
    }

    public Particle getPrimaryParticle() {
        return primaryParticle;
    }

    public Particle getSecondaryParticle() {
        return secondaryParticle;
    }

    public int getDefaultDurationSeconds() {
        return defaultDurationSeconds;
    }

    public EntityType getBossEntityType() {
        return bossEntityType;
    }

    public String getBossName() {
        return bossName;
    }

    public double getBossHealth() {
        return bossHealth;
    }

    public int getArenaRadius() {
        return arenaRadius;
    }

    public Material getFloorMaterial() {
        return floorMaterial;
    }

    public Material getAccentMaterial() {
        return accentMaterial;
    }

    public Material getPillarMaterial() {
        return pillarMaterial;
    }

    public Material getWallMaterial() {
        return wallMaterial;
    }

    public Material getAmbientGlowMaterial() {
        return ambientGlowMaterial;
    }
}
