package com.minxforge.rift.commands;

import com.minxforge.rift.MinxRift;
import com.minxforge.rift.core.ConfigManager;
import com.minxforge.rift.fx.VortexParticleEngine;
import com.minxforge.rift.rift.RiftInstance;
import com.minxforge.rift.rift.RiftManager;
import com.minxforge.rift.rift.RiftType;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class RiftAdminCommand implements TabExecutor {

    private static final List<String> SUBCOMMANDS = List.of("spawn", "stop", "list", "reload");

    private final MinxRift plugin;
    private final ConfigManager configManager;
    private final RiftManager riftManager;
    private final VortexParticleEngine vortexParticleEngine;

    public RiftAdminCommand(
            MinxRift plugin,
            ConfigManager configManager,
            RiftManager riftManager,
            VortexParticleEngine vortexParticleEngine
    ) {
        this.plugin = plugin;
        this.configManager = configManager;
        this.riftManager = riftManager;
        this.vortexParticleEngine = vortexParticleEngine;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args
    ) {
        if (!sender.hasPermission("minxrift.admin")) {
            sender.sendMessage(configManager.format("<red>You do not have permission to execute this command.</red>"));
            return true;
        }

        if (args.length == 0) {
            sendUsage(sender);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "spawn" -> handleSpawn(sender, args);
            case "stop" -> handleStop(sender, args);
            case "list" -> handleList(sender);
            case "reload" -> handleReload(sender);
            default -> sendUsage(sender);
        }
        return true;
    }

    private void handleSpawn(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(configManager.format("<red>Only in-game players can spawn a rift gate at their facing location.</red>"));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(configManager.format("<yellow>Usage: /riftadmin spawn <E_RANK|C_RANK|B_RANK|A_RANK|S_RANK_RED_GATE></yellow>"));
            return;
        }

        RiftType type = RiftType.fromString(args[1]);
        if (type == null) {
            sender.sendMessage(configManager.format("<red>Unknown rank: </red><white>" + args[1] + "</white><red>. Valid: E_RANK, C_RANK, B_RANK, A_RANK, S_RANK_RED_GATE</red>"));
            return;
        }

        if (plugin.getDungeonDimensionManager().isDungeonWorld(player.getWorld())) {
            sender.sendMessage(configManager.format("<red>You cannot spawn an outer-world gate inside the dungeon dimension.</red>"));
            return;
        }

        Location base = player.getLocation().clone();
        Vector forward = base.getDirection().setY(0);
        if (forward.lengthSquared() < 0.001) {
            forward = new Vector(0, 0, 1);
        }
        forward.normalize().multiply(4.0);
        base.add(forward);
        base.setYaw(player.getLocation().getYaw() + 180.0f);
        base.setPitch(0.0f);

        RiftInstance rift = riftManager.spawnRift(type, base);
        if (rift == null) {
            sender.sendMessage(configManager.format("<red>Could not spawn rift. Maximum active rifts (" + configManager.getMaxActiveRifts() + ") reached.</red>"));
            return;
        }

        sender.sendMessage(configManager.format("<green>Spawned </green><white>" + type.getDisplayName()
                + "</white><green> gate [</green><aqua>" + rift.getShortId() + "</aqua><green>].</green>"));
    }

    private void handleStop(CommandSender sender, String[] args) {
        if (args.length < 2 || "all".equalsIgnoreCase(args[1])) {
            int stopped = riftManager.stopAllRifts();
            sender.sendMessage(configManager.format("<yellow>Stopped </yellow><white>" + stopped + "</white><yellow> active rift gate(s).</yellow>"));
            return;
        }

        String targetId = args[1];
        if (riftManager.stopRift(targetId)) {
            sender.sendMessage(configManager.format("<green>Stopped rift gate </green><aqua>" + targetId + "</aqua><green>.</green>"));
        } else {
            sender.sendMessage(configManager.format("<red>No active rift found matching ID: </red><white>" + targetId + "</white>"));
        }
    }

    private void handleList(CommandSender sender) {
        Collection<RiftInstance> rifts = riftManager.getActiveRifts();
        if (rifts.isEmpty()) {
            sender.sendMessage(configManager.format("<gray>There are currently no active rift gates.</gray>"));
            return;
        }

        sender.sendMessage(configManager.format("<aqua>Active Rift Gates (" + rifts.size() + "):</aqua>"));
        for (RiftInstance rift : rifts) {
            Location loc = rift.getGateLocation();
            String worldName = loc.getWorld() != null ? loc.getWorld().getName() : "unknown";
            sender.sendMessage(configManager.format("<dark_gray>- </dark_gray><aqua>[" + rift.getShortId() + "]</aqua> "
                    + "<white>" + rift.getType().getDisplayName() + "</white> "
                    + "<gray>(" + rift.getState().getDisplayName() + ", " + rift.getRemainingActiveSeconds() + "s) @ "
                    + worldName + " " + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ() + "</gray>"));
        }
    }

    private void handleReload(CommandSender sender) {
        configManager.load();
        vortexParticleEngine.start();
        sender.sendMessage(configManager.format("<green>MinxRift configuration reloaded.</green>"));
    }

    private void sendUsage(CommandSender sender) {
        sender.sendMessage(configManager.format("<yellow>Usage: /riftadmin <spawn <rank>|stop [id|all]|list|reload></yellow>"));
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String alias,
            @NotNull String[] args
    ) {
        if (!sender.hasPermission("minxrift.admin")) {
            return Collections.emptyList();
        }

        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> matches = new ArrayList<>();
            for (String sub : SUBCOMMANDS) {
                if (sub.startsWith(prefix)) {
                    matches.add(sub);
                }
            }
            return matches;
        }

        if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            String prefix = args[1].toLowerCase(Locale.ROOT);
            List<String> matches = new ArrayList<>();
            if ("spawn".equals(sub)) {
                for (RiftType type : RiftType.values()) {
                    if (type.name().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                        matches.add(type.name());
                    }
                }
            } else if ("stop".equals(sub)) {
                if ("all".startsWith(prefix)) {
                    matches.add("all");
                }
                for (RiftInstance rift : riftManager.getActiveRifts()) {
                    if (rift.getShortId().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                        matches.add(rift.getShortId());
                    }
                }
            }
            return matches;
        }

        return Collections.emptyList();
    }
}
