package com.minxforge.rift.commands;

import com.minxforge.rift.MinxRift;
import com.minxforge.rift.core.ConfigManager;
import com.minxforge.rift.fx.VortexParticleEngine;
import com.minxforge.rift.rift.RiftInstance;
import com.minxforge.rift.rift.RiftManager;
import com.minxforge.rift.rift.RiftState;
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
            sender.sendMessage(configManager.format("<red>Could not spawn rift. Maximum active rifts (" + configManager.getMaxActiveRifts() + ") may have been reached.</red>"));
            return;
        }

        sender.sendMessage(configManager.format(
                "<green>Spawned </green><white>" + rift.getType().name()
                        + "</white><green> gate </green><aqua>#" + rift.getShortId()
                        + "</aqua><green> at </green><white>"
                        + base.getBlockX() + ", " + base.getBlockY() + ", " + base.getBlockZ()
                        + "</white><green> (" + rift.getRemainingActiveSeconds() + "s).</green>"
        ));
    }

    private void handleStop(CommandSender sender, String[] args) {
        Collection<RiftInstance> active = new ArrayList<>(riftManager.getActiveRifts());
        if (active.isEmpty()) {
            sender.sendMessage(configManager.format("<yellow>There are no active dimensional rifts.</yellow>"));
            return;
        }

        if (args.length >= 2) {
            String query = args[1].toLowerCase(Locale.ROOT);
            RiftInstance matched = null;
            for (RiftInstance rift : active) {
                if (rift.getShortId().toLowerCase(Locale.ROOT).startsWith(query)
                        || rift.getId().toString().toLowerCase(Locale.ROOT).startsWith(query)) {
                    matched = rift;
                    break;
                }
            }

            if (matched == null) {
                sender.sendMessage(configManager.format("<red>No active rift found matching ID: </red><white>" + args[1] + "</white>"));
                return;
            }

            if (matched.getState() == RiftState.COLLAPSING || matched.getState() == RiftState.ENDED) {
                sender.sendMessage(configManager.format("<yellow>Rift #" + matched.getShortId() + " is already collapsing or ended.</yellow>"));
                return;
            }

            matched.setState(RiftState.COLLAPSING);
            sender.sendMessage(configManager.format("<green>Initiated collapse for rift </green><aqua>#" + matched.getShortId() + "</aqua><green>.</green>"));
            return;
        }

        int collapsed = 0;
        for (RiftInstance rift : active) {
            if (rift.getState() != RiftState.COLLAPSING && rift.getState() != RiftState.ENDED) {
                rift.setState(RiftState.COLLAPSING);
                collapsed++;
            }
        }

        if (collapsed == 0) {
            sender.sendMessage(configManager.format("<yellow>All active rifts are already collapsing.</yellow>"));
        } else {
            sender.sendMessage(configManager.format("<green>Initiated collapse for </green><white>" + collapsed + "</white><green> active rift(s).</green>"));
        }
    }

    private void handleList(CommandSender sender) {
        Collection<RiftInstance> active = riftManager.getActiveRifts();
        if (active.isEmpty()) {
            sender.sendMessage(configManager.format("<yellow>There are no active dimensional rifts.</yellow>"));
            return;
        }

        sender.sendMessage(configManager.format("<gold>Active Rifts (" + active.size() + "/" + configManager.getMaxActiveRifts() + "):</gold>"));
        for (RiftInstance rift : active) {
            Location loc = rift.getGateLocation();
            String worldName = loc.getWorld() != null ? loc.getWorld().getName() : "unknown";
            int remaining = rift.getState() == RiftState.COLLAPSING
                    ? rift.getRemainingCollapseSeconds()
                    : rift.getRemainingActiveSeconds();

            sender.sendMessage(configManager.format(
                    "<dark_gray>-</dark_gray> <aqua>#" + rift.getShortId() + "</aqua> "
                            + "<white>" + rift.getType().name() + "</white> "
                            + "<gray>[" + rift.getState().getDisplayName() + "]</gray> "
                            + "<dark_gray>@</dark_gray> <white>" + worldName + " "
                            + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ() + "</white> "
                            + "<gray>(" + remaining + "s)</gray>"
            ));
        }
    }

    private void handleReload(CommandSender sender) {
        configManager.load();
        vortexParticleEngine.stop();
        vortexParticleEngine.start();
        riftManager.start();
        sender.sendMessage(configManager.format("<green>MinxRift configuration and visual tasks reloaded.</green>"));
    }

    private void sendUsage(CommandSender sender) {
        sender.sendMessage(configManager.format("<yellow>Usage: /riftadmin spawn|stop|list|reload</yellow>"));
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
            return SUBCOMMANDS.stream()
                    .filter(s -> s.startsWith(prefix))
                    .toList();
        }

        if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            String prefix = args[1].toLowerCase(Locale.ROOT);
            if ("spawn".equals(sub)) {
                return Arrays.stream(RiftType.values())
                        .map(Enum::name)
                        .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                        .toList();
            }
            if ("stop".equals(sub)) {
                List<String> ids = new ArrayList<>();
                for (RiftInstance rift : riftManager.getActiveRifts()) {
                    String shortId = rift.getShortId();
                    if (shortId.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                        ids.add(shortId);
                    }
                }
                return ids;
            }
        }

        return Collections.emptyList();
    }
}
