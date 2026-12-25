package com.minxforge.rift.commands;

import com.minxforge.rift.MinxRift;
import com.minxforge.rift.core.ConfigManager;
import com.minxforge.rift.core.MessageManager;
import com.minxforge.rift.rift.RiftInstance;
import com.minxforge.rift.rift.RiftManager;
import com.minxforge.rift.rift.RiftScheduleManager;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class RiftCommand implements TabExecutor {

    private static final List<String> SUBCOMMANDS = List.of("active", "schedule", "version", "reload");

    private final MinxRift plugin;
    private final ConfigManager configManager;
    private final MessageManager messageManager;
    private final RiftManager riftManager;
    private final RiftScheduleManager scheduleManager;

    public RiftCommand(
            MinxRift plugin,
            ConfigManager configManager,
            MessageManager messageManager,
            RiftManager riftManager,
            RiftScheduleManager scheduleManager
    ) {
        this.plugin = plugin;
        this.configManager = configManager;
        this.messageManager = messageManager;
        this.riftManager = riftManager;
        this.scheduleManager = scheduleManager;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args
    ) {
        if (!sender.hasPermission("minxrift.use")) {
            messageManager.send(sender, "general.no-permission");
            return true;
        }

        if (args.length == 0) {
            sendOverview(sender);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "active" -> handleActive(sender);
            case "schedule" -> handleSchedule(sender);
            case "version", "ver" -> handleVersion(sender);
            case "reload" -> handleReload(sender);
            default -> messageManager.send(sender, "general.invalid-usage", Map.of(
                    "usage", "/rift [active|schedule|version|reload]"
            ));
        }
        return true;
    }

    private void sendOverview(CommandSender sender) {
        String version = plugin.getPluginVersion();
        sender.sendMessage(messageManager.colorize(
                messageManager.getPrefix() + "&dMinxRift &fv" + version
                        + " &7| &eActive Rifts: &f" + riftManager.getActiveRifts().size()
        ));
        messageManager.send(sender, "general.invalid-usage", Map.of(
                "usage", "/rift [active|schedule|version|reload]"
        ));
    }

    private void handleVersion(CommandSender sender) {
        String version = plugin.getPluginVersion();
        sender.sendMessage(messageManager.colorize(
                messageManager.getPrefix() + "&aRunning MinxRift &fv" + version
        ));
    }

    private void handleReload(CommandSender sender) {
        if (!sender.hasPermission("minxrift.admin")) {
            messageManager.send(sender, "general.no-permission");
            return;
        }
        configManager.load();
        messageManager.reload();
        messageManager.send(sender, "general.reload-success", Map.of(
                "version", plugin.getPluginVersion()
        ));
    }

    private void handleActive(CommandSender sender) {
        Collection<RiftInstance> active = riftManager.getActiveRifts();
        if (active.isEmpty()) {
            sender.sendMessage(messageManager.colorize(messageManager.getPrefix() + "&7There are no active Rifts right now."));
            return;
        }
        sender.sendMessage(messageManager.colorize(messageManager.getPrefix() + "&dActive Rifts (&f" + active.size() + "&d):"));
        for (RiftInstance rift : active) {
            Location loc = rift.getGateLocation();
            String coords = loc == null ? "Unknown" : (loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ());
            sender.sendMessage(messageManager.colorize(
                    "&7- &f[" + rift.getShortId() + "] "
                            + RiftScheduleManager.formatRankBadge(rift.getType())
                            + " &7(" + rift.getState().name() + ") &bat " + coords
                            + " &7| &e" + RiftScheduleManager.formatReadableTime(rift.getRemainingActiveSeconds()) + " left"
            ));
        }
    }

    private void handleSchedule(CommandSender sender) {
        RiftScheduleManager.ScheduleState state = scheduleManager.getState();
        String formatted = RiftScheduleManager.formatReadableTime(scheduleManager.getTimerSeconds());
        switch (state) {
            case WAITING -> sender.sendMessage(messageManager.colorize(
                    messageManager.getPrefix() + "&eNext random Rift in &f" + formatted + "&e."
            ));
            case PREPARING_LOCATION -> sender.sendMessage(messageManager.colorize(
                    messageManager.getPrefix() + "&eLocating a safe spawn for the next Rift..."
            ));
            case COUNTDOWN -> {
                Location loc = scheduleManager.getScheduledLocation();
                String coords = loc == null ? "TBD" : (loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ());
                sender.sendMessage(messageManager.colorize(
                        messageManager.getPrefix() + RiftScheduleManager.formatRankBadge(scheduleManager.getActiveRank())
                                + " &eRift opens in &f" + formatted + " &eat &b" + coords
                ));
            }
            case ACTIVE -> sender.sendMessage(messageManager.colorize(
                    messageManager.getPrefix() + RiftScheduleManager.formatRankBadge(scheduleManager.getActiveRank())
                            + " &dRift is currently OPEN! &7(&e" + formatted + " left&7)"
            ));
        }
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String alias,
            @NotNull String[] args
    ) {
        if (args.length != 1) {
            return Collections.emptyList();
        }
        String prefix = args[0].toLowerCase(Locale.ROOT);
        List<String> matches = new ArrayList<>();
        for (String sub : SUBCOMMANDS) {
            if (sub.equals("reload") && !sender.hasPermission("minxrift.admin")) {
                continue;
            }
            if (sub.startsWith(prefix)) {
                matches.add(sub);
            }
        }
        return matches;
    }
}
