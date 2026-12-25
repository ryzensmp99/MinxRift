package com.minxforge.rift.rift;

import net.kyori.adventure.text.format.NamedTextColor;

public enum RiftState {
    SPAWNING("Spawning", NamedTextColor.AQUA),
    ACTIVE("Active", NamedTextColor.GREEN),
    BOSS_PHASE("Boss Phase", NamedTextColor.GOLD),
    COLLAPSING("Collapsing", NamedTextColor.RED),
    ENDED("Ended", NamedTextColor.DARK_GRAY);

    private final String displayName;
    private final NamedTextColor color;

    RiftState(String displayName, NamedTextColor color) {
        this.displayName = displayName;
        this.color = color;
    }

    public String getDisplayName() {
        return displayName;
    }

    public NamedTextColor getColor() {
        return color;
    }

    public boolean isEnterable() {
        return this == ACTIVE || this == BOSS_PHASE;
    }

    public boolean isActive() {
        return this != ENDED;
    }
}
