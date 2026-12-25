package com.minxforge.rift.rift;

import com.minxforge.rift.MinxRift;
import com.minxforge.rift.core.ConfigManager;
import com.minxforge.rift.core.MessageManager;
import com.minxforge.rift.core.RiftRewardStorage;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

public final class BossDamageTracker implements Listener {

    private static final double BOSS_VIEW_RANGE_SQUARED = 48.0 * 48.0;
    private static final int MAX_REWARD_RANKS = 10;
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private record RewardTier(int shards, double tabletChance) {}

    private static final class BossSession {
        final UUID bossId;
        final String bossName;
        final RiftType riftType;
        final double rewardMultiplier;
        final BossBar bossBar;
        final Map<UUID, Double> damageMap = new HashMap<>();
        final Map<UUID, String> playerNames = new HashMap<>();
        final Map<UUID, Integer> cachedRanks = new HashMap<>();
        final Set<UUID> viewers = new HashSet<>();

        int remainingSeconds;
        double lastKnownHealth;
        double maxHealth;
        UUID lastKnownWorldId;
        Location lastKnownLocation;
        boolean finalized;

        BossSession(
                UUID bossId,
                String bossName,
                RiftType riftType,
                double maxHealth,
                double currentHealth,
                int durationSeconds,
                double rewardMultiplier,
                Location location
        ) {
            this.bossId = bossId;
            this.bossName = bossName;
            this.riftType = riftType;
            this.maxHealth = Math.max(1.0, maxHealth);
            this.lastKnownHealth = Math.max(0.0, currentHealth);
            this.remainingSeconds = Math.max(60, durationSeconds);
            this.rewardMultiplier = Math.max(1.0, rewardMultiplier);
            this.lastKnownLocation = location == null ? null : location.clone();
            this.lastKnownWorldId = (location != null && location.getWorld() != null) ? location.getWorld().getUID() : null;
            this.bossBar = BossBar.bossBar(
                    Component.text(bossName),
                    1.0f,
                    BossBar.Color.RED,
                    BossBar.Overlay.NOTCHED_10
            );
        }
    }

    private final MinxRift plugin;
    private final ConfigManager configManager;
    private final MessageManager messageManager;
    private final RiftRewardStorage rewardStorage;
    private final NamespacedKey tabletTierKey;
    private final Random random = new Random();

    private final Map<UUID, BossSession> activeSessions = new HashMap<>();
    private RiftScheduleManager scheduleManager;
    private BukkitTask updateTask;
    private int tickCounter;

    public BossDamageTracker(
            MinxRift plugin,
            ConfigManager configManager,
            MessageManager messageManager,
            RiftRewardStorage rewardStorage
    ) {
        this.plugin = plugin;
        this.configManager = configManager;
        this.messageManager = messageManager;
        this.rewardStorage = rewardStorage;
        this.tabletTierKey = new NamespacedKey(plugin, "bonus_tablet_tier");
    }

    public void setScheduleManager(RiftScheduleManager scheduleManager) {
        this.scheduleManager = scheduleManager;
    }

    public void start() {
        stop();
        this.tickCounter = 0;
        this.updateTask = new BukkitRunnable() {
            @Override
            public void run() {
                tickSessions();
            }
        }.runTaskTimer(plugin, 10L, 10L);
    }

    public void stop() {
        if (updateTask != null) {
            updateTask.cancel();
            updateTask = null;
        }
        for (BossSession session : new ArrayList<>(activeSessions.values())) {
            clearBossBar(session);
        }
        activeSessions.clear();
    }

    public void registerBoss(LivingEntity boss, String bossName, RiftType type, int durationSeconds, double rewardMultiplier) {
        if (boss == null || !boss.isValid() || boss.isDead()) {
            return;
        }
        double maxHp = resolveMaxHealth(boss);
        double curHp = Math.max(0.0, boss.getHealth());
        String resolvedName = (bossName == null || bossName.isBlank()) ? getBossNameForType(type) : bossName;
        BossSession session = new BossSession(
                boss.getUniqueId(),
                resolvedName,
                type,
                maxHp,
                curHp,
                durationSeconds,
                rewardMultiplier,
                boss.getLocation()
        );
        activeSessions.put(boss.getUniqueId(), session);
        refreshSessionBossBar(session, boss);
        syncViewers(session);
    }

    public void endSessionsForRiftType(RiftType type, boolean distributeRewards) {
        if (activeSessions.isEmpty()) {
            return;
        }
        List<BossSession> matches = new ArrayList<>();
        for (BossSession session : activeSessions.values()) {
            if (session.riftType == type) {
                matches.add(session);
            }
        }
        for (BossSession session : matches) {
            activeSessions.remove(session.bossId);
            if (distributeRewards && !session.damageMap.isEmpty()) {
                finalizeSession(session, null, false);
            } else {
                clearBossBar(session);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBossDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof LivingEntity target) || target instanceof Player) {
            return;
        }

        Player attacker = resolvePlayerDamager(event.getDamager());
        if (attacker == null) {
            return;
        }

        BossSession session = activeSessions.get(target.getUniqueId());
        if (session == null) {
            session = tryAutoRegisterBoss(target);
            if (session == null) {
                return;
            }
        }

        if (session.finalized) {
            return;
        }

        double finalDamage = Math.max(0.0, event.getFinalDamage());
        double cappedDamage = Math.min(finalDamage, Math.max(0.0, target.getHealth()));
        if (cappedDamage <= 0.0) {
            return;
        }

        UUID attackerId = attacker.getUniqueId();
        session.damageMap.merge(attackerId, cappedDamage, Double::sum);
        session.playerNames.put(attackerId, attacker.getName());

        double afterHp = Math.max(0.0, target.getHealth() - cappedDamage);
        session.lastKnownHealth = afterHp;
        session.lastKnownLocation = target.getLocation();
        if (target.getWorld() != null) {
            session.lastKnownWorldId = target.getWorld().getUID();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBossDeath(EntityDeathEvent event) {
        LivingEntity entity = event.getEntity();
        BossSession session = activeSessions.remove(entity.getUniqueId());
        if (session == null || session.finalized) {
            return;
        }
        finalizeSession(session, entity.getKiller(), true);
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        boolean inDungeon = isDungeonWorld(player.getWorld().getName());
        for (BossSession session : activeSessions.values()) {
            if (inDungeon && isPlayerInBossRange(player, session)) {
                addViewer(session, player);
            } else if (!isPlayerInBossRange(player, session)) {
                removeViewer(session, player);
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        for (BossSession session : activeSessions.values()) {
            removeViewer(session, player);
        }
    }

    private void tickSessions() {
        if (activeSessions.isEmpty()) {
            return;
        }

        tickCounter++;
        boolean decrementSecond = (tickCounter % 2 == 0);

        Iterator<Map.Entry<UUID, BossSession>> iterator = activeSessions.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, BossSession> entry = iterator.next();
            BossSession session = entry.getValue();

            if (session.finalized) {
                clearBossBar(session);
                iterator.remove();
                continue;
            }

            if (decrementSecond) {
                session.remainingSeconds = Math.max(0, session.remainingSeconds - 1);
            }

            Entity entity = Bukkit.getEntity(session.bossId);
            LivingEntity living = (entity instanceof LivingEntity le) ? le : null;

            if (living != null) {
                if (living.isDead() || !living.isValid()) {
                    iterator.remove();
                    finalizeSession(session, living.getKiller(), true);
                    continue;
                }
                session.maxHealth = resolveMaxHealth(living);
                session.lastKnownHealth = Math.max(0.0, living.getHealth());
                session.lastKnownLocation = living.getLocation();
                if (living.getWorld() != null) {
                    session.lastKnownWorldId = living.getWorld().getUID();
                }
            }

            if (session.remainingSeconds <= 0) {
                iterator.remove();
                if (living != null && living.isValid() && !living.isDead()) {
                    living.remove();
                }
                finalizeSession(session, null, false);
                continue;
            }

            recomputeRanks(session);
            refreshSessionBossBar(session, living);
            syncViewers(session);
            sendActionBars(session);
        }
    }

    private BossSession tryAutoRegisterBoss(LivingEntity target) {
        if (target.getWorld() == null || !isDungeonWorld(target.getWorld().getName())) {
            return null;
        }

        RiftType detectedType = detectBossRiftType(target);
        if (detectedType == null) {
            return null;
        }

        int duration = defaultDurationSeconds(detectedType);
        double multiplier = 1.0;
        if (scheduleManager != null && scheduleManager.isActive() && scheduleManager.getActiveRank() == detectedType) {
            duration = Math.max(60, scheduleManager.getActiveRemainingSeconds());
            multiplier = scheduleManager.getActiveRewardMultiplier();
        }

        String bossName = extractPlainName(target);
        if (bossName.isBlank()) {
            bossName = getBossNameForType(detectedType);
        }

        double maxHp = resolveMaxHealth(target);
        BossSession session = new BossSession(
                target.getUniqueId(),
                bossName,
                detectedType,
                maxHp,
                target.getHealth(),
                duration,
                multiplier,
                target.getLocation()
        );
        activeSessions.put(target.getUniqueId(), session);
        refreshSessionBossBar(session, target);
        syncViewers(session);
        return session;
    }

    private RiftType detectBossRiftType(LivingEntity entity) {
        String plainName = extractPlainName(entity).toLowerCase(Locale.ROOT);
        if (!plainName.isEmpty()) {
            if (plainName.contains("crimson sovereign")) {
                return RiftType.S_RANK_RED_GATE;
            }
            if (plainName.contains("void archon")) {
                return RiftType.A_RANK;
            }
            if (plainName.contains("azure vanguard")) {
                return RiftType.B_RANK;
            }
            if (plainName.contains("crypt warden")) {
                return RiftType.C_RANK;
            }
            if (plainName.contains("rift stalker")) {
                return RiftType.E_RANK;
            }
        }

        double maxHp = resolveMaxHealth(entity);
        if (maxHp >= 400.0) {
            return RiftType.S_RANK_RED_GATE;
        }
        if (maxHp >= 250.0) {
            return RiftType.A_RANK;
        }
        if (maxHp >= 180.0) {
            return RiftType.B_RANK;
        }
        if (maxHp >= 120.0) {
            return RiftType.C_RANK;
        }
        if (maxHp >= 75.0) {
            return RiftType.E_RANK;
        }
        return null;
    }

    private void recomputeRanks(BossSession session) {
        session.cachedRanks.clear();
        if (session.damageMap.isEmpty()) {
            return;
        }
        List<Map.Entry<UUID, Double>> sorted = new ArrayList<>(session.damageMap.entrySet());
        sorted.sort(Map.Entry.<UUID, Double>comparingByValue(Comparator.reverseOrder()));
        int rank = 1;
        for (Map.Entry<UUID, Double> entry : sorted) {
            session.cachedRanks.put(entry.getKey(), rank++);
        }
    }

    private void refreshSessionBossBar(BossSession session, LivingEntity liveEntity) {
        double hp = liveEntity != null ? Math.max(0.0, liveEntity.getHealth()) : session.lastKnownHealth;
        double maxHp = Math.max(1.0, session.maxHealth);
        float progress = (float) Math.max(0.0, Math.min(1.0, hp / maxHp));

        BossBar.Color color;
        if (progress <= 0.25f) {
            color = BossBar.Color.RED;
        } else if (progress <= 0.50f) {
            color = BossBar.Color.YELLOW;
        } else {
            color = switch (session.riftType) {
                case S_RANK_RED_GATE -> BossBar.Color.RED;
                case A_RANK -> BossBar.Color.PURPLE;
                case B_RANK -> BossBar.Color.BLUE;
                case C_RANK -> BossBar.Color.GREEN;
                case E_RANK -> BossBar.Color.WHITE;
            };
        }

        String title = "&c&l" + session.bossName
                + " &7| &c" + formatNumber(hp) + "&7/&c" + formatNumber(maxHp) + " HP"
                + " &7| &e" + formatTimer(session.remainingSeconds);
        session.bossBar.name(messageManager.colorize(title));
        session.bossBar.progress(progress);
        session.bossBar.color(color);
    }

    private void syncViewers(BossSession session) {
        Set<UUID> keep = new HashSet<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (isPlayerInBossRange(player, session)) {
                keep.add(player.getUniqueId());
                addViewer(session, player);
            }
        }

        Iterator<UUID> it = session.viewers.iterator();
        while (it.hasNext()) {
            UUID id = it.next();
            if (!keep.contains(id)) {
                Player player = Bukkit.getPlayer(id);
                if (player != null) {
                    player.hideBossBar(session.bossBar);
                }
                it.remove();
            }
        }
    }

    private void addViewer(BossSession session, Player player) {
        if (session.viewers.add(player.getUniqueId())) {
            player.showBossBar(session.bossBar);
        }
    }

    private void removeViewer(BossSession session, Player player) {
        if (session.viewers.remove(player.getUniqueId())) {
            player.hideBossBar(session.bossBar);
        }
    }

    private void clearBossBar(BossSession session) {
        for (UUID id : new HashSet<>(session.viewers)) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                player.hideBossBar(session.bossBar);
            }
        }
        session.viewers.clear();
    }

    private void sendActionBars(BossSession session) {
        if (session.cachedRanks.isEmpty()) {
            return;
        }
        for (UUID viewerId : session.viewers) {
            Double dmg = session.damageMap.get(viewerId);
            Integer rank = session.cachedRanks.get(viewerId);
            if (dmg == null || rank == null || dmg <= 0.0) {
                continue;
            }
            Player player = Bukkit.getPlayer(viewerId);
            if (player != null && player.isOnline()) {
                messageManager.sendActionBar(player, "broadcasts.actionbar-damage", Map.of(
                        "damage", formatNumber(dmg),
                        "rank", String.valueOf(rank)
                ));
            }
        }
    }

    private void finalizeSession(BossSession session, Player killer, boolean bossDefeated) {
        if (session.finalized) {
            return;
        }
        session.finalized = true;
        clearBossBar(session);

        if (session.damageMap.isEmpty()) {
            return;
        }

        List<Map.Entry<UUID, Double>> sorted = new ArrayList<>(session.damageMap.entrySet());
        sorted.sort(Map.Entry.<UUID, Double>comparingByValue(Comparator.reverseOrder()));

        int displayCount = Math.min(MAX_REWARD_RANKS, sorted.size());
        UUID killerId = killer == null ? null : killer.getUniqueId();

        messageManager.broadcastRaw("broadcasts.leaderboard-header", Map.of(
                "boss", session.bossName
        ));

        for (int i = 0; i < displayCount; i++) {
            int rank = i + 1;
            Map.Entry<UUID, Double> entry = sorted.get(i);
            UUID playerId = entry.getKey();
            double totalDamage = entry.getValue();
            String playerName = session.playerNames.getOrDefault(playerId, resolveOfflineName(playerId));

            RewardTier tier = rewardForRank(rank);
            int totalShards = (int) Math.round(tier.shards() * session.rewardMultiplier);
            boolean isKiller = killerId != null && killerId.equals(playerId);

            rewardStorage.recordBossReward(
                    playerId,
                    playerName,
                    totalShards,
                    totalDamage,
                    bossDefeated,
                    isKiller,
                    session.riftType.name()
            );

            messageManager.broadcastRaw("broadcasts.leaderboard-entry", Map.of(
                    "rank", String.valueOf(rank),
                    "player", playerName,
                    "damage", formatNumber(totalDamage),
                    "shards", String.valueOf(totalShards)
            ));

            Player online = Bukkit.getPlayer(playerId);
            if (online != null && online.isOnline()) {
                messageManager.send(online, "rewards.shards-received", Map.of(
                        "amount", String.valueOf(totalShards)
                ));
                online.playSound(online.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.9f, 1.2f);

                if (random.nextDouble() < tier.tabletChance()) {
                    awardOrUpgradeTablet(online);
                }
            }
        }

        // Record damage for participants ranked below top 10 as well (without top-10 shards)
        for (int i = MAX_REWARD_RANKS; i < sorted.size(); i++) {
            Map.Entry<UUID, Double> entry = sorted.get(i);
            UUID playerId = entry.getKey();
            String playerName = session.playerNames.getOrDefault(playerId, resolveOfflineName(playerId));
            boolean isKiller = killerId != null && killerId.equals(playerId);
            rewardStorage.recordBossReward(
                    playerId,
                    playerName,
                    0L,
                    entry.getValue(),
                    bossDefeated,
                    isKiller,
                    session.riftType.name()
            );
        }

        messageManager.broadcastRaw("broadcasts.leaderboard-footer", Map.of(
                "boss", session.bossName
        ));
    }

    private void awardOrUpgradeTablet(Player player) {
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack stack = contents[i];
            if (stack == null || !stack.hasItemMeta()) {
                continue;
            }
            ItemMeta meta = stack.getItemMeta();
            PersistentDataContainer pdc = meta.getPersistentDataContainer();
            Integer currentTier = pdc.get(tabletTierKey, PersistentDataType.INTEGER);
            if (currentTier != null) {
                int newTier = currentTier + 1;
                pdc.set(tabletTierKey, PersistentDataType.INTEGER, newTier);
                applyTabletAppearance(meta, newTier);
                stack.setItemMeta(meta);
                player.getInventory().setItem(i, stack);
                messageManager.send(player, "rewards.tablet-upgraded", Map.of(
                        "tier", String.valueOf(newTier)
                ));
                return;
            }
        }

        ItemStack tablet = new ItemStack(Material.AMETHYST_SHARD, 1);
        ItemMeta meta = tablet.getItemMeta();
        if (meta != null) {
            meta.getPersistentDataContainer().set(tabletTierKey, PersistentDataType.INTEGER, 1);
            applyTabletAppearance(meta, 1);
            tablet.setItemMeta(meta);
        }

        Map<Integer, ItemStack> overflow = player.getInventory().addItem(tablet);
        if (!overflow.isEmpty()) {
            for (ItemStack leftover : overflow.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), leftover);
            }
        }
        messageManager.send(player, "rewards.tablet-upgraded", Map.of(
                "tier", "1"
        ));
    }

    private void applyTabletAppearance(ItemMeta meta, int tier) {
        meta.displayName(messageManager.colorize("&b&lRift Upgrade Tablet &7(Tier " + tier + ")"));
        meta.lore(List.of(
                messageManager.colorize("&7A crystalline relic forged from a fallen Rift boss."),
                messageManager.colorize("&eCurrent Tier: &f" + tier),
                messageManager.colorize("&8Bonus reward from MinxRift Top 10 Damage")
        ));
        meta.setEnchantmentGlintOverride(true);
    }

    private RewardTier rewardForRank(int rank) {
        if (rank == 1) {
            return new RewardTier(200, 1.00);
        }
        if (rank == 2) {
            return new RewardTier(150, 0.75);
        }
        if (rank == 3) {
            return new RewardTier(100, 0.50);
        }
        if (rank <= 5) {
            return new RewardTier(60, 0.25);
        }
        return new RewardTier(30, 0.10);
    }

    private boolean isPlayerInBossRange(Player player, BossSession session) {
        if (player == null || !player.isOnline() || player.getWorld() == null) {
            return false;
        }
        if (isDungeonWorld(player.getWorld().getName())) {
            return true;
        }
        if (session.lastKnownLocation != null
                && session.lastKnownWorldId != null
                && player.getWorld().getUID().equals(session.lastKnownWorldId)) {
            return player.getLocation().distanceSquared(session.lastKnownLocation) <= BOSS_VIEW_RANGE_SQUARED;
        }
        return false;
    }

    private boolean isDungeonWorld(String worldName) {
        return worldName != null && worldName.equalsIgnoreCase(configManager.getDungeonWorldName());
    }

    private Player resolvePlayerDamager(Entity damager) {
        if (damager instanceof Player player) {
            return player;
        }
        if (damager instanceof Projectile projectile) {
            ProjectileSource shooter = projectile.getShooter();
            if (shooter instanceof Player player) {
                return player;
            }
        }
        if (damager instanceof TNTPrimed tnt && tnt.getSource() instanceof Player player) {
            return player;
        }
        if (damager instanceof Tameable tameable && tameable.getOwner() instanceof Player player) {
            return player;
        }
        if (damager instanceof AreaEffectCloud cloud && cloud.getSource() instanceof Player player) {
            return player;
        }
        return null;
    }

    private double resolveMaxHealth(LivingEntity entity) {
        AttributeInstance attr = entity.getAttribute(Attribute.MAX_HEALTH);
        return attr != null ? Math.max(1.0, attr.getValue()) : Math.max(1.0, entity.getHealth());
    }

    private String extractPlainName(LivingEntity entity) {
        Component name = entity.customName();
        return name == null ? "" : PLAIN.serialize(name);
    }

    private String resolveOfflineName(UUID playerId) {
        String name = Bukkit.getOfflinePlayer(playerId).getName();
        return (name == null || name.isBlank()) ? playerId.toString().substring(0, 8) : name;
    }

    private int defaultDurationSeconds(RiftType type) {
        return switch (type) {
            case E_RANK -> 4 * 60;
            case C_RANK -> 5 * 60;
            case B_RANK -> 15 * 60;
            case A_RANK -> 20 * 60;
            case S_RANK_RED_GATE -> 30 * 60;
        };
    }

    public static String getBossNameForType(RiftType type) {
        return switch (type) {
            case E_RANK -> "Rift Stalker";
            case C_RANK -> "Crypt Warden";
            case B_RANK -> "Azure Vanguard";
            case A_RANK -> "Void Archon";
            case S_RANK_RED_GATE -> "Crimson Sovereign";
        };
    }

    private String formatNumber(double value) {
        return String.format(Locale.US, "%.0f", Math.max(0.0, value));
    }

    private String formatTimer(int totalSeconds) {
        int clamped = Math.max(0, totalSeconds);
        int mins = clamped / 60;
        int secs = clamped % 60;
        return String.format(Locale.US, "%02d:%02d", mins, secs);
    }
}
