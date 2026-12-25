package com.minxforge.rift.core;

import com.minxforge.rift.MinxRift;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.Map;
import java.util.logging.Level;

public final class MessageManager {

    private static final String FILE_NAME = "messages.yml";
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character('&')
            .hexColors()
            .useUnusualXRepeatedCharacterHexFormat()
            .build();

    private final MinxRift plugin;
    private File messagesFile;
    private YamlConfiguration config;

    public MessageManager(MinxRift plugin) {
        this.plugin = plugin;
    }

    public void load() {
        File dataFolder = plugin.getDataFolder();
        if (!dataFolder.exists() && !dataFolder.mkdirs()) {
            plugin.getLogger().warning("Could not create plugin data folder for " + FILE_NAME);
        }

        this.messagesFile = new File(dataFolder, FILE_NAME);
        if (!messagesFile.exists()) {
            try {
                plugin.saveResource(FILE_NAME, false);
            } catch (IllegalArgumentException ex) {
                plugin.getLogger().log(Level.WARNING, "Default messages.yml resource missing from JAR", ex);
                try {
                    if (messagesFile.createNewFile()) {
                        plugin.getLogger().info("Created empty " + FILE_NAME);
                    }
                } catch (IOException ioEx) {
                    plugin.getLogger().log(Level.SEVERE, "Failed to create " + FILE_NAME, ioEx);
                }
            }
        }

        this.config = YamlConfiguration.loadConfiguration(messagesFile);

        try (InputStream defaultStream = plugin.getResource(FILE_NAME)) {
            if (defaultStream != null) {
                YamlConfiguration defaults = YamlConfiguration.loadConfiguration(
                        new InputStreamReader(defaultStream, StandardCharsets.UTF_8)
                );
                this.config.setDefaults(defaults);
            }
        } catch (IOException ex) {
            plugin.getLogger().log(Level.WARNING, "Failed to read bundled defaults for " + FILE_NAME, ex);
        }
    }

    public void reload() {
        load();
    }

    public boolean isBroadcastsEnabled() {
        return config == null || config.getBoolean("broadcasts.enabled", true);
    }

    public String getRaw(String path, String fallback) {
        if (config == null) {
            return fallback;
        }
        String value = config.getString(path);
        return value != null ? value : fallback;
    }

    public String getRaw(String path) {
        return getRaw(path, "&cMissing message: " + path);
    }

    public String getPrefix() {
        return getRaw("prefix", "&5[MinxRift] &r");
    }

    public String formatString(String path, Map<String, String> placeholders) {
        return applyPlaceholders(getRaw(path), placeholders);
    }

    public Component colorize(String legacyText) {
        if (legacyText == null || legacyText.isEmpty()) {
            return Component.empty();
        }
        return LEGACY.deserialize(legacyText);
    }

    public Component getComponent(String path) {
        return getComponent(path, Collections.emptyMap());
    }

    public Component getComponent(String path, Map<String, String> placeholders) {
        return colorize(applyPlaceholders(getRaw(path), placeholders));
    }

    public Component getPrefixedComponent(String path) {
        return getPrefixedComponent(path, Collections.emptyMap());
    }

    public Component getPrefixedComponent(String path, Map<String, String> placeholders) {
        return colorize(getPrefix() + applyPlaceholders(getRaw(path), placeholders));
    }

    public void send(CommandSender sender, String path) {
        send(sender, path, Collections.emptyMap());
    }

    public void send(CommandSender sender, String path, Map<String, String> placeholders) {
        if (sender == null) {
            return;
        }
        sender.sendMessage(getPrefixedComponent(path, placeholders));
    }

    public void sendRaw(CommandSender sender, String path, Map<String, String> placeholders) {
        if (sender == null) {
            return;
        }
        sender.sendMessage(getComponent(path, placeholders));
    }

    public void sendActionBar(Player player, String path, Map<String, String> placeholders) {
        if (player == null || !player.isOnline()) {
            return;
        }
        player.sendActionBar(getComponent(path, placeholders));
    }

    public void broadcastRaw(String path, Map<String, String> placeholders) {
        if (!isBroadcastsEnabled()) {
            return;
        }
        Component component = getComponent(path, placeholders);
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.sendMessage(component);
        }
        Bukkit.getConsoleSender().sendMessage(component);
    }

    public void broadcastPrefixed(String path, Map<String, String> placeholders) {
        if (!isBroadcastsEnabled()) {
            return;
        }
        Component component = getPrefixedComponent(path, placeholders);
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.sendMessage(component);
        }
        Bukkit.getConsoleSender().sendMessage(component);
    }

    public void broadcastTitle(
            String mainPath,
            String subPath,
            Map<String, String> placeholders,
            long fadeInMillis,
            long stayMillis,
            long fadeOutMillis
    ) {
        if (!isBroadcastsEnabled()) {
            return;
        }
        Component main = getComponent(mainPath, placeholders);
        Component sub = getComponent(subPath, placeholders);
        Title title = Title.title(
                main,
                sub,
                Title.Times.times(
                        Duration.ofMillis(fadeInMillis),
                        Duration.ofMillis(stayMillis),
                        Duration.ofMillis(fadeOutMillis)
                )
        );
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.showTitle(title);
        }
    }

    private String applyPlaceholders(String text, Map<String, String> placeholders) {
        if (text == null || text.isEmpty() || placeholders == null || placeholders.isEmpty()) {
            return text == null ? "" : text;
        }
        String result = text;
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            String key = "{" + entry.getKey() + "}";
            String value = entry.getValue() == null ? "" : entry.getValue();
            result = result.replace(key, value);
        }
        return result;
    }
}
