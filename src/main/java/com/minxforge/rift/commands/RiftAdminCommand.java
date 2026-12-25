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
import java.util.Arrays;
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
        this.vortexParticleEngine;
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
            sender.sendMessage(configManager.format("<red>Could not spawn rift. Maximum active rifts (" + configManager.getMaxActiveRifts() + ") may have been reached.</red>"));
            return;
        }

        sender.sendMessage(configManager.format(
                "<green>Spawned </green><white>" + type.getDisplayName() + "</white>"
                        + "<gray> (ID: </gray><aqua>" + rift.getShortId() + "</aqua><gray>)</gray>"
        ));
    }

    private void handleStop(CommandSender sender, String[] args) {
        if (args.length >= 2) {
            String targetId = args[1];
            boolean removed = riftManager.stopRiftByPrefix(targetId);
            if (removed) {
                sender.sendMessage(configManager.format("<green>Closed rift matching ID </green><aqua>" + targetId + "</aqua><green>.</green>"));
            } else {
                sender.sendMessage(configManager.format("<red>No active rift found matching ID </red><white>" + targetId + "</white><red>.</red>"));
            }
            return;
        }
        int count = riftManager.stopAllRifts();
        sender.sendMessage(configManager.format("<green>Closed </green><white>" + count + "</white><green> active rift(s).</green>"));
    }

    private void handleList(CommandSender sender) {
        Collection<RiftInstance> rifts = riftManager.getActiveRifts();
        if (rifts.isEmpty()) {
            sender.sendMessage(configManager.format("<gray>There are currently no active dimensional rifts.</gray>"));
            return;
        }
        sender.sendMessage(configManager.format("<aqua>Active Rifts (" + rifts.size() + "):</aqua>"));
        for (RiftInstance rift : rifts) {
            sender.sendMessage(configManager.format(
                    "<dark_gray>- </dark_gray><white>" + rift.getShortId() + "</white>"
                            + " <gray>|</gray> <yellow>" + rift.getType().name() + "</yellow>"
                            + " <gray>|</gray> <aqua>" + rift.getState().name() + "</aqua>"
                            + " <gray>|</gray> <green>" + rift.getParticipants().size() + " inside</green>"
            ));
        }
    }

    private void handleReload(CommandSender sender) {
        configManager.load();
        vortexParticleEngine.start();
        sender.sendMessage(configManager.format("<green>MinxRift configuration reloaded successfully.</green>"));
    }

    private void sendUsage(CommandSender sender) {
        sender.sendMessage(configManager.format("<yellow>Usage: /riftadmin <spawn <rank>|stop [id]|list|reload></yellow>"));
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
            return filterPrefix(SUBCOMMANDS, args[0]);
        }
        if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("spawn")) {
                List<String> ranks = Arrays.stream(RiftType.values()).map(Enum::name).toList();
                return filterPrefix(ranks, args[1]);
            }
            if (sub.equals("stop")) {
                List<String> ids = new ArrayList<>();
                for (RiftInstance rift : riftManager.getActiveRifts()) {
                    ids.add(rift.getShortId());
                }
                return filterPrefix(ids, args[1]);
            }
        }
        return Collections.emptyList();
    }

    private List<String> filterPrefix(List<String> candidates, String prefix) {
        String lowered = prefix.toLowerCase(Locale.ROOT);
        List<String> result = new ArrayList<>();
        for (String candidate : candidates) {
            if (candidate.toLowerCase(Locale.ROOT).startsWith(lowered)) {
                result.add(candidate);
            }
        }
        return result;
    }
}
