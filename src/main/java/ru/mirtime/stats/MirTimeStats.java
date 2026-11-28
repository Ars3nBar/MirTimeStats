package ru.mirtime.stats;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MirTimeStats extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    public static class PlayerData {
        public String name;
        public int kills;
        public int deaths;
        public int streak;
        public int bestStreak;
        public long blocks;
        public long playSeconds;

        public PlayerData(String name) {
            this.name = name;
        }
    }

    public static class StatsHolder implements InventoryHolder {
        private Inventory inv;
        @Override public Inventory getInventory() { return inv; }
        public void setInventory(Inventory inv) { this.inv = inv; }
    }

    private final Map<UUID, PlayerData> stats = new ConcurrentHashMap<>();
    private final Map<UUID, Long> joinTimestamps = new ConcurrentHashMap<>();
    private File dataFile;
    private YamlConfiguration dataCfg;

    @Override
    public void onEnable() {
        loadStats();
        if (getCommand("stats") != null) {
            getCommand("stats").setExecutor(this);
            getCommand("stats").setTabCompleter(this);
        }
        Bukkit.getPluginManager().registerEvents(this, this);

        for (Player p : Bukkit.getOnlinePlayers()) {
            joinTimestamps.put(p.getUniqueId(), System.currentTimeMillis());
            getOrCreate(p.getUniqueId(), p.getName());
        }

        // Автосохранение каждые 5 минут
        Bukkit.getScheduler().runTaskTimerAsynchronously(this, this::saveStats, 6000L, 6000L);

        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new StatsExpansion().register();
        }
        getLogger().info("MirTimeStats v1.0.0 запущен!");
    }

    @Override
    public void onDisable() {
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            flushOnlineTime(p.getUniqueId(), now);
        }
        saveStats();
    }

    private PlayerData getOrCreate(UUID uuid, String name) {
        PlayerData pd = stats.computeIfAbsent(uuid, k -> new PlayerData(name));
        if (name != null) pd.name = name;
        return pd;
    }

    private void flushOnlineTime(UUID uuid, long now) {
        Long joined = joinTimestamps.get(uuid);
        if (joined != null) {
            long sec = Math.max(0, (now - joined) / 1000L);
            PlayerData pd = stats.get(uuid);
            if (pd != null) pd.playSeconds += sec;
            joinTimestamps.put(uuid, now);
        }
    }

    public long getTotalPlaySeconds(UUID uuid) {
        PlayerData pd = stats.get(uuid);
        long base = pd != null ? pd.playSeconds : 0;
        Long joined = joinTimestamps.get(uuid);
        if (joined != null) {
            base += Math.max(0, (System.currentTimeMillis() - joined) / 1000L);
        }
        return base;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        joinTimestamps.put(p.getUniqueId(), System.currentTimeMillis());
        getOrCreate(p.getUniqueId(), p.getName());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        flushOnlineTime(id, System.currentTimeMillis());
        joinTimestamps.remove(id);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent e) {
        Player victim = e.getEntity();
        PlayerData vData = getOrCreate(victim.getUniqueId(), victim.getName());
        vData.deaths++;
        vData.streak = 0;

        Player killer = victim.getKiller();
        if (killer != null && !killer.getUniqueId().equals(victim.getUniqueId())) {
            PlayerData kData = getOrCreate(killer.getUniqueId(), killer.getName());
            kData.kills++;
            kData.streak++;
            if (kData.streak > kData.bestStreak) {
                kData.bestStreak = kData.streak;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (p.getGameMode() == GameMode.CREATIVE) return;
        getOrCreate(p.getUniqueId(), p.getName()).blocks++;
    }
    public void openStatsMenu(Player viewer, OfflinePlayer target, boolean showTop) {
        StatsHolder holder = new StatsHolder();
        String title = showTop
                ? "&#0055ff&l🏆 &#00E5FF&lТОП-10 ИГРОКОВ &8| &#00FF66Mir-Time"
                : "&#0055ff&l📊 &#00E5FF&lСтатистика: &#00FF66" + target.getName();
        Inventory inv = Bukkit.createInventory(holder, 45, color(title));
        holder.setInventory(inv);

        ItemStack blue = makeItem(Material.BLUE_STAINED_GLASS_PANE, "&#0055ff▪", null);
        ItemStack dark = makeItem(Material.BLACK_STAINED_GLASS_PANE, " ", null);
        for (int i = 0; i < 45; i++) inv.setItem(i, dark);
        for (int s : new int[]{0, 1, 7, 8, 9, 17, 18, 26, 27, 35, 36, 37, 43, 44}) inv.setItem(s, blue);

        if (!showTop) {
            PlayerData pd = getOrCreate(target.getUniqueId(), target.getName());
            double kd = pd.deaths == 0 ? pd.kills : (double) pd.kills / pd.deaths;
            long totalSec = getTotalPlaySeconds(target.getUniqueId());

            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta sm = (SkullMeta) head.getItemMeta();
            if (sm != null) {
                sm.setOwningPlayer(target);
                sm.setDisplayName(color("&#0055ff&l⚡ &#00E5FF&lПРОФИЛЬ: &#00FF66" + pd.name));
                sm.setLore(List.of(
                        color("&#0055ff&m                              "),
                        color(" &#0055ff● &fУбийств: &#00FF66&l" + pd.kills),
                        color(" &#0055ff● &fСмертей: &c" + pd.deaths),
                        color(" &#0055ff● &fРейтинг K/D: &#00E5FF" + String.format(Locale.US, "%.2f", kd)),
                        color(" &#0055ff● &fТекущая серия: &e" + pd.streak + " &8(Рекорд: " + pd.bestStreak + ")"),
                        color(" &#0055ff● &fВскопано блоков: &#00FF66" + pd.blocks),
                        color(" &#0055ff● &fВремя в игре: &#00E5FF" + formatPlaytime(totalSec)),
                        color("&#0055ff&m                              ")
                ));
                head.setItemMeta(sm);
            }
            inv.setItem(13, head);

            inv.setItem(20, makeItem(Material.NETHERITE_SWORD, "&c&l⚔ Боевая сводка", List.of(
                    "&7Убийств: &#00FF66" + pd.kills,
                    "&7Смертей: &c" + pd.deaths,
                    "&7Соотношение K/D: &#00E5FF" + String.format(Locale.US, "%.2f", kd)
            )));

            inv.setItem(22, makeItem(Material.DIAMOND_PICKAXE, "&#00E5FF&l⛏ Активность в шахте", List.of(
                    "&7Всего вскопано блоков:",
                    "&#00FF66&l" + pd.blocks + " шт."
            )));

            inv.setItem(24, makeItem(Material.CLOCK, "&#00FF66&l⏳ Время на сервере", List.of(
                    "&7Наиграно за вайп:",
                    "&#00E5FF&l" + formatPlaytime(totalSec)
            )));

            inv.setItem(40, makeItem(Material.GOLD_INGOT, "&#FFD700&l🏆 ОТКРЫТЬ ТОП-10 УБИЙЦ", List.of(
                    "&7Нажмите, чтобы посмотреть лучших",
                    "&7PvP-игроков сервера Mir-Time!"
            )));
        } else {
            List<PlayerData> top = new ArrayList<>(stats.values());
            top.sort((a, b) -> Integer.compare(b.kills, a.kills));

            int[] slots = {11, 12, 13, 14, 15, 20, 21, 22, 23, 24};
            for (int i = 0; i < Math.min(top.size(), slots.length); i++) {
                PlayerData pd = top.get(i);
                double kd = pd.deaths == 0 ? pd.kills : (double) pd.kills / pd.deaths;
                String rankColor = i == 0 ? "&#FFD700&l#1 " : (i == 1 ? "&f&l#2 " : (i == 2 ? "&6&l#3 " : "&#00E5FF#" + (i + 1) + " "));

                ItemStack head = new ItemStack(Material.PLAYER_HEAD);
                SkullMeta sm = (SkullMeta) head.getItemMeta();
                if (sm != null) {
                    sm.setOwningPlayer(Bukkit.getOfflinePlayer(pd.name));
                    sm.setDisplayName(color(rankColor + "&f" + pd.name));
                    sm.setLore(List.of(
                            color(" &#0055ff● &fУбийств: &#00FF66&l" + pd.kills),
                            color(" &#0055ff● &fСмертей: &c" + pd.deaths + " &8(K/D: " + String.format(Locale.US, "%.2f", kd) + ")"),
                            color(" &#0055ff● &fРекорд серии: &e" + pd.bestStreak)
                    ));
                    head.setItemMeta(sm);
                }
                inv.setItem(slots[i], head);
            }

            inv.setItem(40, makeItem(Material.ARROW, "&#00E5FF&l⬅ Вернуться к моей статистике", null));
        }

        viewer.openInventory(inv);
    }
    @EventHandler
    public void onMenuClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (!(e.getView().getTopInventory().getHolder() instanceof StatsHolder)) return;
        e.setCancelled(true);

        if (e.getRawSlot() == 40) {
            p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 1f, 1.2f);
            boolean isCurrentlyTop = e.getView().getTitle().contains("ТОП-10");
            openStatsMenu(p, p, !isCurrentlyTop);
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) return true;
        List<String> list = Arrays.asList(args);
        if (!list.isEmpty()) {
            OfflinePlayer target = Bukkit.getOfflinePlayer(list.get(0));
            openStatsMenu(p, target, false);
        } else {
            openStatsMenu(p, p, false);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (args.length == 1) {
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) names.add(p.getName());
            return names;
        }
        return Collections.emptyList();
    }

    private String formatPlaytime(long totalSec) {
        long hours = totalSec / 3600L;
        long mins = (totalSec % 3600L) / 60L;
        return hours + " ч. " + mins + " мин.";
    }

    private void loadStats() {
        dataFile = new File(getDataFolder(), "stats.yml");
        if (!dataFile.exists()) {
            try { getDataFolder().mkdirs(); dataFile.createNewFile(); } catch (IOException ignored) {}
        }
        dataCfg = YamlConfiguration.loadConfiguration(dataFile);
        for (String key : dataCfg.getKeys(false)) {
            try {
                UUID u = UUID.fromString(key);
                PlayerData pd = new PlayerData(dataCfg.getString(key + ".name", "Unknown"));
                pd.kills = dataCfg.getInt(key + ".kills", 0);
                pd.deaths = dataCfg.getInt(key + ".deaths", 0);
                pd.streak = dataCfg.getInt(key + ".streak", 0);
                pd.bestStreak = dataCfg.getInt(key + ".bestStreak", 0);
                pd.blocks = dataCfg.getLong(key + ".blocks", 0L);
                pd.playSeconds = dataCfg.getLong(key + ".playSeconds", 0L);
                stats.put(u, pd);
            } catch (Exception ignored) {}
        }
    }

    private synchronized void saveStats() {
        if (dataCfg == null) return;
        for (Map.Entry<UUID, PlayerData> entry : stats.entrySet()) {
            String k = entry.getKey().toString();
            PlayerData pd = entry.getValue();
            dataCfg.set(k + ".name", pd.name);
            dataCfg.set(k + ".kills", pd.kills);
            dataCfg.set(k + ".deaths", pd.deaths);
            dataCfg.set(k + ".streak", pd.streak);
            dataCfg.set(k + ".bestStreak", pd.bestStreak);
            dataCfg.set(k + ".blocks", pd.blocks);
            dataCfg.set(k + ".playSeconds", pd.playSeconds);
        }
        try { dataCfg.save(dataFile); } catch (IOException ignored) {}
    }

    private ItemStack makeItem(Material mat, String name, List<String> lore) {
        ItemStack is = new ItemStack(mat);
        ItemMeta m = is.getItemMeta();
        if (m != null) {
            m.setDisplayName(color(name));
            if (lore != null) {
                List<String> l = new ArrayList<>();
                for (String s : lore) l.add(color(s));
                m.setLore(l);
            }
            m.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            is.setItemMeta(m);
        }
        return is;
    }

    public static String color(String text) {
        if (text == null) return "";
        Matcher m = Pattern.compile("&#([A-Fa-f0-9]{6})").matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            StringBuilder rep = new StringBuilder("§x");
            for (char c : m.group(1).toCharArray()) rep.append('§').append(c);
            m.appendReplacement(sb, rep.toString());
        }
        matcher.appendTail(sb);
        return ChatColor.translateAlternateColorCodes('&', sb.toString());
    }
}



    private class StatsExpansion extends PlaceholderExpansion {
        @Override public @NotNull String getIdentifier() { return "mirtimestats"; }
        @Override public @NotNull String getAuthor() { return "Ars3nBar"; }
        @Override public @NotNull String getVersion() { return "1.0.0"; }
        @Override public boolean persist() { return true; }

        @Override
        public String onRequest(OfflinePlayer p, @NotNull String params) {
            if (p == null) return "0";
            PlayerData pd = getOrCreate(p.getUniqueId(), p.getName());
            return switch (params.toLowerCase()) {
                case "kills" -> String.valueOf(pd.kills);
                case "deaths" -> String.valueOf(pd.deaths);
                case "streak" -> String.valueOf(pd.streak);
                case "best_streak" -> String.valueOf(pd.bestStreak);
                case "blocks" -> String.valueOf(pd.blocks);
                case "kd" -> String.format(Locale.US, "%.2f", pd.deaths == 0 ? pd.kills : (double) pd.kills / pd.deaths);
                case "playtime" -> formatPlaytime(getTotalPlaySeconds(p.getUniqueId()));
                default -> null;
            };
        }
    }
}
