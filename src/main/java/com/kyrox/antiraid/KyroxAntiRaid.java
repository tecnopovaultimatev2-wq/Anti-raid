package com.kyrox.antiraid;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * KYROX SMP - ANTI RAID SYSTEM
 *
 * Features:
 *  1. Lava on spawn alert (WorldGuard is still the real protection)
 *  2. Rapid /bc detection -> auto ban + cooldown for normal use
 *  3. Anti /give + anti command block
 *  4. Anti /tpall (whitelist only)
 *  5. /perm check <player>
 *  6. LuckPerms lock (/lp = console only, no bypass)
 *  + KYROX whitelist group, log file for every trigger,
 *  + staff menu /kyroxgui (native dialog screen on Paper 1.21.7+, chest menu on older)
 *
 * Permissions:
 *  kyrox.antiraid.alert -> receive staff alerts
 *  kyrox.antiraid.staff -> /perm check and /kyroxgui
 *  Whitelist = UUID list in config.yml, managed with /kyroxwl in the CONSOLE.
 */
public class KyroxAntiRaid extends JavaPlugin implements Listener, CommandExecutor {

    // ---------- branding ----------
    private static final String DASH = "\u2011"; // the hyphen used in "ANTI RAID-"
    private static final String BRAND = "KYROX ANTI RAID" + DASH + " ";
    private static final String PREFIX = "&8[&c&lKYROX SMP&8]&r ";
    private static final String PERM_ALERT = "kyrox.antiraid.alert";
    private static final String PERM_STAFF = "kyrox.antiraid.staff";
    private static final String BAN_REASON = "RAPID BROADCAST ANTI RAID DETECTED";
    private static final int MAX_HISTORY = 45;
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    // ---------- settings (loaded from config.yml) ----------
    String spawnWorld;
    int minX, maxX, minY, maxY, minZ, maxZ;
    int bcLimit;
    long bcWindowMs;
    long bcCooldownMs;
    private String banCommand;
    private Set<String> bcCommands = new HashSet<>();
    private Set<String> giveCommands = new HashSet<>();
    private Set<String> tpallCommands = new HashSet<>();
    private Set<String> lpCommands = new HashSet<>();

    // ---------- runtime state ----------
    private final Map<UUID, String> whitelist = new LinkedHashMap<>();
    private final Map<UUID, BcState> bcStates = new HashMap<>();
    final Deque<Hit> history = new ArrayDeque<>();
    private int hitCounter = 0;
    String lastLavaPlacer = "UNKNOWN";
    long lastLavaTime = 0L;
    Location lastLavaLoc = null;
    private long lastFlowAlert = 0L;
    int lavaCount = 0;
    int cmdBlockCount = 0;
    String lastCmdBlockWho = "none";
    Location lastCmdBlockLoc = null;
    long lastCmdBlockTime = 0L;
    int bcBanCount = 0;
    private Path logPath;
    private DialogMenu dialogMenu = null; // only set when the server supports dialogs

    // =====================================================================
    // STARTUP
    // =====================================================================
    @Override
    public void onEnable() {
        getDataFolder().mkdirs();
        logPath = getDataFolder().toPath().resolve("antiraid.log");

        // default config (written to plugins/KyroxAntiRaid/config.yml on first start)
        getConfig().addDefault("spawn.world", "world");
        getConfig().addDefault("spawn.min-x", -100);
        getConfig().addDefault("spawn.max-x", 100);
        getConfig().addDefault("spawn.min-y", 0);
        getConfig().addDefault("spawn.max-y", 320);
        getConfig().addDefault("spawn.min-z", -100);
        getConfig().addDefault("spawn.max-z", 100);
        getConfig().addDefault("bc.limit", 3);
        getConfig().addDefault("bc.window-seconds", 10);
        getConfig().addDefault("bc.cooldown-seconds", 30);
        getConfig().addDefault("bc.commands", Arrays.asList("bc", "broadcast", "ebroadcast", "bcast"));
        getConfig().addDefault("ban-command", "ban %player% %reason%");
        getConfig().addDefault("commands.give", Arrays.asList("give", "egive"));
        getConfig().addDefault("commands.tpall", Arrays.asList("tpall", "etpall"));
        getConfig().addDefault("commands.luckperms", Arrays.asList("lp", "luckperms", "lpb"));
        getConfig().addDefault("whitelist", new ArrayList<String>());
        getConfig().options().copyDefaults(true);
        saveConfig();

        loadSettings();
        loadWhitelist();

        getServer().getPluginManager().registerEvents(this, this);
        for (String name : new String[]{"perm", "kyroxgui", "kyroxwl"}) {
            PluginCommand pc = getCommand(name);
            if (pc != null) {
                pc.setExecutor(this);
            }
        }

        // native dialog menu (Paper 1.21.7+). On older servers we use the chest menu.
        try {
            Class.forName("io.papermc.paper.dialog.Dialog");
            dialogMenu = new DialogMenu(this);
            getLogger().info("Dialog menu enabled (Paper 1.21.7+ detected).");
        } catch (Throwable ex) {
            dialogMenu = null;
            getLogger().info("Dialogs not supported on this server version - using the chest menu.");
        }

        logEvent("STARTUP", "KYROX ANTI RAID enabled. Spawn world=" + spawnWorld);
        getLogger().info("KYROX SMP Anti Raid enabled.");
    }

    @Override
    public void onDisable() {
        logEvent("SHUTDOWN", "KYROX ANTI RAID disabled.");
    }

    private void loadSettings() {
        reloadConfig();
        spawnWorld = getConfig().getString("spawn.world", "world");
        minX = getConfig().getInt("spawn.min-x");
        maxX = getConfig().getInt("spawn.max-x");
        minY = getConfig().getInt("spawn.min-y");
        maxY = getConfig().getInt("spawn.max-y");
        minZ = getConfig().getInt("spawn.min-z");
        maxZ = getConfig().getInt("spawn.max-z");
        bcLimit = Math.max(2, getConfig().getInt("bc.limit", 3));
        bcWindowMs = getConfig().getInt("bc.window-seconds", 10) * 1000L;
        bcCooldownMs = getConfig().getInt("bc.cooldown-seconds", 30) * 1000L;
        banCommand = getConfig().getString("ban-command", "ban %player% %reason%");
        bcCommands = lowerSet(getConfig().getStringList("bc.commands"));
        giveCommands = lowerSet(getConfig().getStringList("commands.give"));
        tpallCommands = lowerSet(getConfig().getStringList("commands.tpall"));
        lpCommands = lowerSet(getConfig().getStringList("commands.luckperms"));
    }

    private Set<String> lowerSet(List<String> in) {
        Set<String> out = new HashSet<>();
        for (String s : in) {
            out.add(s.toLowerCase(Locale.ROOT));
        }
        return out;
    }

    private void loadWhitelist() {
        whitelist.clear();
        for (String s : getConfig().getStringList("whitelist")) {
            String[] parts = s.split("=", 2);
            try {
                whitelist.put(UUID.fromString(parts[0]), parts.length > 1 ? parts[1] : "?");
            } catch (IllegalArgumentException ignored) {
                // bad line in config, skip it
            }
        }
    }

    private void saveWhitelist() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<UUID, String> en : whitelist.entrySet()) {
            out.add(en.getKey() + "=" + en.getValue());
        }
        getConfig().set("whitelist", out);
        saveConfig();
    }

    // =====================================================================
    // HELPERS
    // =====================================================================
    private String color(String s) {
        return ChatColor.translateAlternateColorCodes('&', s);
    }

    void msg(CommandSender to, String text) {
        to.sendMessage(color(PREFIX + text));
    }

    /** Staff alert: everyone with kyrox.antiraid.alert + console. */
    private void alert(String text) {
        String line = color(PREFIX + "&c" + BRAND + text);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.hasPermission(PERM_ALERT)) {
                p.sendMessage(line);
            }
        }
        Bukkit.getConsoleSender().sendMessage(line);
    }

    /** Append one line to plugins/KyroxAntiRaid/antiraid.log */
    synchronized void logEvent(String type, String details) {
        String line = "[" + LocalDateTime.now().format(TIME_FMT) + "] [" + type + "] " + details
                + System.lineSeparator();
        try {
            Files.writeString(logPath, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            getLogger().warning("Could not write antiraid.log: " + ex.getMessage());
        }
    }

    /** Save a trigger for the menu (newest first, max 45). */
    private void record(String type, String who, Location loc, String info) {
        hitCounter++;
        history.addFirst(new Hit(hitCounter, type, who, info, loc.clone(), System.currentTimeMillis()));
        while (history.size() > MAX_HISTORY) {
            history.removeLast();
        }
    }

    private boolean isWhitelisted(Player p) {
        return whitelist.containsKey(p.getUniqueId());
    }

    String coords(Location l) {
        return l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ();
    }

    String ago(long time) {
        long s = (System.currentTimeMillis() - time) / 1000L;
        if (s < 60) {
            return s + "s";
        }
        if (s < 3600) {
            return (s / 60) + "m " + (s % 60) + "s";
        }
        return (s / 3600) + "h " + ((s % 3600) / 60) + "m";
    }

    int trackedBcPlayers() {
        return bcStates.size();
    }

    /** True if the location is inside the spawn box (m = extra margin). */
    private boolean inSpawn(Location l, int m) {
        if (l.getWorld() == null || !l.getWorld().getName().equals(spawnWorld)) {
            return false;
        }
        int x = l.getBlockX();
        int y = l.getBlockY();
        int z = l.getBlockZ();
        return x >= minX - m && x <= maxX + m
                && y >= minY - m && y <= maxY + m
                && z >= minZ - m && z <= maxZ + m;
    }

    // =====================================================================
    // FEATURE 1 - LAVA ON SPAWN (extra alert; WorldGuard is the main protection)
    // =====================================================================
    @EventHandler(priority = EventPriority.MONITOR)
    public void onBucket(PlayerBucketEmptyEvent e) {
        if (e.getBucket() != Material.LAVA_BUCKET) {
            return;
        }
        Player p = e.getPlayer();
        if (isWhitelisted(p)) {
            return;
        }
        Location l = e.getBlock().getLocation();
        if (!inSpawn(l, 1)) {
            return;
        }
        lastLavaPlacer = p.getName();
        lastLavaTime = System.currentTimeMillis();
        lastLavaLoc = l.clone();
        lavaCount++;
        String c = coords(l);
        alert("LAVA ON SPAWN DETECTED (COORDINATE: " + c + ")");
        alert("LAVA PLACED BY: " + p.getName());
        logEvent("LAVA PLACED", "PLAYER=" + p.getName() + " COORD=" + c);
        record("LAVA PLACED", p.getName(), l, "Lava bucket used on spawn");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onFlow(BlockFromToEvent e) {
        if (e.getBlock().getType() != Material.LAVA) {
            return;
        }
        Location to = e.getToBlock().getLocation();
        if (!inSpawn(to, 0) && !inSpawn(e.getBlock().getLocation(), 0)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastFlowAlert < 5000L) { // throttle: one flow alert per 5 seconds
            return;
        }
        lastFlowAlert = now;
        lavaCount++;
        lastLavaLoc = to.clone();
        String who = (now - lastLavaTime < 10 * 60 * 1000L) ? lastLavaPlacer : "UNKNOWN";
        String c = coords(to);
        alert("LAVA ON SPAWN DETECTED (COORDINATE: " + c + ")");
        alert("LAST LAVA PLACED BY: " + who);
        logEvent("LAVA FLOW", "LAST PLACER=" + who + " COORD=" + c);
        record("LAVA FLOW", who, to, "Lava flowing on spawn (last placer)");
    }

    // =====================================================================
    // FEATURE 3 - ANTI COMMAND BLOCK
    // =====================================================================
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlace(BlockPlaceEvent e) {
        Material m = e.getBlockPlaced().getType();
        if (m != Material.COMMAND_BLOCK && m != Material.CHAIN_COMMAND_BLOCK
                && m != Material.REPEATING_COMMAND_BLOCK) {
            return;
        }
        Player p = e.getPlayer();
        if (isWhitelisted(p)) {
            return;
        }
        e.setCancelled(true);
        Location l = e.getBlockPlaced().getLocation();
        String c = coords(l);
        cmdBlockCount++;
        lastCmdBlockWho = p.getName();
        lastCmdBlockLoc = l.clone();
        lastCmdBlockTime = System.currentTimeMillis();
        msg(p, "&cCommand blocks are blocked by KYROX ANTI RAID.");
        alert("COMMAND BLOCK PLACEMENT BLOCKED: " + p.getName() + " (COORDINATE: " + c + ")");
        logEvent("COMMAND BLOCK", "PLAYER=" + p.getName() + " COORD=" + c);
        record("COMMAND BLOCK", p.getName(), l, "Placement cancelled");
    }

    // =====================================================================
    // COMMAND FILTER: Feature 2 (/bc), 3 (/give), 4 (/tpall), 6 (/lp)
    // =====================================================================
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        String full = e.getMessage().trim();
        if (full.startsWith("/")) {
            full = full.substring(1).trim();
        }
        if (full.isEmpty()) {
            return;
        }
        String label = full.split("\\s+")[0].toLowerCase(Locale.ROOT);
        int colon = label.lastIndexOf(':'); // minecraft:give -> give
        if (colon >= 0) {
            label = label.substring(colon + 1);
        }

        // ---------------- FEATURE 6 - LUCKPERMS LOCK (no bypass at all) ----------------
        if (lpCommands.contains(label)) {
            e.setCancelled(true);
            msg(p, "&cLuckPerms is locked. Console only.");
            alert("LUCKPERMS LOCK: " + p.getName() + " TRIED /" + full);
            logEvent("LUCKPERMS LOCK", "PLAYER=" + p.getName() + " CMD=/" + full);
            record("LUCKPERMS LOCK", p.getName(), p.getLocation(), "/" + full);
            return;
        }

        // whitelisted senior staff bypass everything below
        if (isWhitelisted(p)) {
            return;
        }

        // ---------------- FEATURE 3 - ANTI /GIVE ----------------
        if (giveCommands.contains(label)) {
            e.setCancelled(true);
            msg(p, "&c/give is restricted to KYROX whitelisted staff.");
            alert("/GIVE BLOCKED: " + p.getName() + " TRIED /" + full);
            logEvent("ANTI GIVE", "PLAYER=" + p.getName() + " CMD=/" + full);
            record("ANTI GIVE", p.getName(), p.getLocation(), "/" + full);
            return;
        }

        // ---------------- FEATURE 4 - ANTI /TPALL ----------------
        if (tpallCommands.contains(label)) {
            e.setCancelled(true);
            msg(p, "&c/tpall is restricted to KYROX pre-approved operators.");
            alert("/TPALL BLOCKED: " + p.getName() + " (OP: " + p.isOp() + ")");
            logEvent("ANTI TPALL", "PLAYER=" + p.getName() + " OP=" + p.isOp());
            record("ANTI TPALL", p.getName(), p.getLocation(), "/" + full + " (OP: " + p.isOp() + ")");
            return;
        }

        // ---------------- FEATURE 2 - RAPID /BC ----------------
        if (bcCommands.contains(label)) {
            long now = System.currentTimeMillis();
            BcState s = bcStates.computeIfAbsent(p.getUniqueId(), k -> new BcState());

            // every attempt counts, even ones blocked by the cooldown
            if (s.first == 0L || now - s.first > bcWindowMs) {
                s.first = now;
                s.count = 0;
            }
            s.count++;

            if (s.count >= bcLimit) {
                e.setCancelled(true);
                int count = s.count;
                bcStates.remove(p.getUniqueId());
                bcBanCount++;
                alert("RAPID BROADCAST DETECTED: " + p.getName() + " CAUGHT AND BANNED ("
                        + count + " /BC IN " + (bcWindowMs / 1000L) + "s)");
                logEvent("RAPID BC BAN", "PLAYER=" + p.getName() + " COUNT=" + count);
                record("RAPID BC BAN", p.getName(), p.getLocation(), "Banned for rapid /bc");
                String cmd = banCommand.replace("%player%", p.getName()).replace("%reason%", BAN_REASON);
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
                if (p.isOnline()) {
                    p.kickPlayer(BAN_REASON);
                }
                return;
            }

            // normal cooldown so legit announcements still work
            if (s.cooldownStart != 0L && now - s.cooldownStart < bcCooldownMs) {
                e.setCancelled(true);
                long left = (bcCooldownMs - (now - s.cooldownStart)) / 1000L + 1L;
                msg(p, "&cBroadcast cooldown! Wait &e" + left + "s &cbefore using it again.");
                logEvent("BC COOLDOWN", "PLAYER=" + p.getName() + " ATTEMPT=" + s.count);
                return;
            }
            s.cooldownStart = now;
        }
    }

    // =====================================================================
    // COMMANDS: /perm, /kyroxgui, /kyroxwl
    // =====================================================================
    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        switch (cmd.getName().toLowerCase(Locale.ROOT)) {
            case "perm":
                return cmdPerm(sender, args);
            case "kyroxgui":
                return cmdGui(sender);
            case "kyroxwl":
                return cmdWhitelist(sender, args);
            default:
                return false;
        }
    }

    // ---------- FEATURE 5: /perm check <player> [page] ----------
    private boolean cmdPerm(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERM_STAFF)) {
            msg(sender, "&cStaff only.");
            return true;
        }
        if (args.length < 2 || !args[0].equalsIgnoreCase("check")) {
            msg(sender, "&cUsage: /perm check <player> [page]");
            return true;
        }
        Player t = Bukkit.getPlayerExact(args[1]);
        if (t == null) {
            msg(sender, "&cPlayer must be online.");
            return true;
        }
        int page = 1;
        if (args.length >= 3) {
            try {
                page = Integer.parseInt(args[2]);
            } catch (NumberFormatException ignored) {
                page = 1;
            }
        }

        boolean all = false;
        Set<String> nodes = new TreeSet<>();
        for (PermissionAttachmentInfo info : t.getEffectivePermissions()) {
            if (!info.getValue()) {
                continue;
            }
            if (info.getPermission().equals("*")) {
                all = true;
            }
            nodes.add(info.getPermission());
        }
        List<String> list = new ArrayList<>(nodes);

        if (all) {
            msg(sender, "&fPlayer &e" + t.getName() + " &fPermissions: &a* (ALL PERMISSIONS)");
        } else if (t.isOp()) {
            msg(sender, "&fPlayer &e" + t.getName()
                    + " &fPermissions: &6OP (ALL DEFAULT OP PERMISSIONS) &7+ " + list.size() + " node(s)");
        } else {
            msg(sender, "&fPlayer &e" + t.getName() + " &fPermissions: &7(" + list.size() + " node(s))");
        }

        final int perPage = 20;
        if (!list.isEmpty()) {
            int pages = (list.size() + perPage - 1) / perPage;
            page = Math.max(1, Math.min(page, pages));
            int start = (page - 1) * perPage;
            int end = Math.min(start + perPage, list.size());
            for (int i = start; i < end; i++) {
                sender.sendMessage(color("&7- &f" + list.get(i)));
            }
            sender.sendMessage(color("&7Page &e" + page + "&7/&e" + pages
                    + " &7- use /perm check " + t.getName() + " <page>"));
        }
        logEvent("PERM CHECK", "STAFF=" + sender.getName() + " TARGET=" + t.getName());
        return true;
    }

    // ---------- /kyroxwl add|remove|list (CONSOLE ONLY) ----------
    @SuppressWarnings("deprecation")
    private boolean cmdWhitelist(CommandSender sender, String[] args) {
        if (!(sender instanceof ConsoleCommandSender)) {
            msg(sender, "&cConsole only.");
            return true;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("list")) {
            msg(sender, "&fKYROX WHITELIST (" + whitelist.size() + "):");
            for (String name : whitelist.values()) {
                sender.sendMessage(color("&7- &f" + name));
            }
            return true;
        }
        if (args.length >= 2 && args[0].equalsIgnoreCase("add")) {
            OfflinePlayer op = Bukkit.getOfflinePlayer(args[1]);
            whitelist.put(op.getUniqueId(), args[1]);
            saveWhitelist();
            msg(sender, "&a" + args[1] + " added to the KYROX WHITELIST.");
            logEvent("WHITELIST", "ADDED " + args[1] + " (" + op.getUniqueId() + ")");
            return true;
        }
        if (args.length >= 2 && args[0].equalsIgnoreCase("remove")) {
            OfflinePlayer op = Bukkit.getOfflinePlayer(args[1]);
            whitelist.remove(op.getUniqueId());
            saveWhitelist();
            msg(sender, "&e" + args[1] + " removed from the KYROX WHITELIST.");
            logEvent("WHITELIST", "REMOVED " + args[1] + " (" + op.getUniqueId() + ")");
            return true;
        }
        msg(sender, "&cUsage: /kyroxwl <add|remove|list> [player]");
        return true;
    }

    // =====================================================================
    // ANTI RAID MENU - /kyroxgui
    // Dialog screen on Paper 1.21.7+, chest menu as fallback
    // =====================================================================
    private boolean cmdGui(CommandSender sender) {
        if (!(sender instanceof Player)) {
            msg(sender, "&cPlayers only.");
            return true;
        }
        Player p = (Player) sender;
        if (!p.hasPermission(PERM_STAFF)) {
            msg(p, "&cStaff only.");
            return true;
        }

        // 1) native dialog menu
        if (dialogMenu != null) {
            try {
                dialogMenu.openMain(p);
                return true;
            } catch (Throwable ex) {
                getLogger().warning("Dialog menu failed, using the chest menu instead: " + ex);
            }
        }

        // 2) fallback chest menu
        GuiHolder holder = new GuiHolder();
        Inventory inv = Bukkit.createInventory(holder, 54, color("&c&lKYROX SMP &8- &4ANTI RAID"));
        holder.inv = inv;
        fillGui(holder);
        p.openInventory(inv);
        return true;
    }

    private void fillGui(GuiHolder h) {
        Inventory inv = h.inv;
        inv.clear();
        h.slotToId.clear();

        ItemStack filler = makeItem(Material.GRAY_STAINED_GLASS_PANE, " ", new ArrayList<>());
        for (int s = 45; s < 54; s++) {
            inv.setItem(s, filler);
        }

        int slot = 0;
        for (Hit hit : history) {
            if (slot >= MAX_HISTORY) {
                break;
            }
            List<String> lore = new ArrayList<>();
            lore.add(color("&7Player: &f" + hit.who));
            lore.add(color("&7Info: &f" + hit.info));
            String world = hit.loc.getWorld() == null ? "?" : hit.loc.getWorld().getName();
            lore.add(color("&7World: &f" + world));
            lore.add(color("&7Coord: &f" + coords(hit.loc)));
            lore.add(color("&7When: &f" + ago(hit.time) + " ago"));
            lore.add(color("&e&lClick &7to teleport"));
            inv.setItem(slot, makeItem(iconFor(hit.type),
                    color("&c&lEvent " + hit.id + " &8- &f" + hit.type), lore));
            h.slotToId.put(slot, hit.id);
            slot++;
        }

        List<String> refreshLore = new ArrayList<>();
        refreshLore.add(color("&7Reload the list"));
        inv.setItem(48, makeItem(Material.EMERALD, color("&a&lRefresh"), refreshLore));

        List<String> infoLore = new ArrayList<>();
        infoLore.add(color("&7Entries: &f" + history.size()));
        infoLore.add(color("&7Click an entry to teleport"));
        inv.setItem(49, makeItem(Material.BOOK, color("&e&lKYROX ANTI RAID LOG"), infoLore));

        List<String> clearLore = new ArrayList<>();
        clearLore.add(color("&7Deletes every entry in this menu"));
        clearLore.add(color("&7(the log file is kept)"));
        inv.setItem(50, makeItem(Material.TNT, color("&c&lClear History"), clearLore));
    }

    private Material iconFor(String type) {
        switch (type) {
            case "LAVA PLACED":
            case "LAVA FLOW":
                return Material.LAVA_BUCKET;
            case "COMMAND BLOCK":
                return Material.COMMAND_BLOCK;
            case "ANTI GIVE":
                return Material.DIAMOND;
            case "ANTI TPALL":
                return Material.ENDER_PEARL;
            case "LUCKPERMS LOCK":
                return Material.BARRIER;
            case "RAPID BC BAN":
                return Material.WRITABLE_BOOK;
            default:
                return Material.PAPER;
        }
    }

    private ItemStack makeItem(Material mat, String name, List<String> lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    @EventHandler
    public void onGuiClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (!(top.getHolder() instanceof GuiHolder)) {
            return;
        }
        e.setCancelled(true); // nothing can be taken or moved
        if (!(e.getWhoClicked() instanceof Player)) {
            return;
        }
        final Player p = (Player) e.getWhoClicked();
        if (!p.hasPermission(PERM_STAFF)) {
            p.closeInventory();
            return;
        }
        // ignore clicks in the player's own inventory (bottom half)
        if (e.getClickedInventory() == null || e.getClickedInventory() != top) {
            return;
        }
        GuiHolder h = (GuiHolder) top.getHolder();
        int slot = e.getRawSlot();

        if (slot == 48) { // refresh
            fillGui(h);
            return;
        }
        if (slot == 50) { // clear history
            history.clear();
            fillGui(h);
            logEvent("GUI", "HISTORY CLEARED BY " + p.getName());
            msg(p, "&eAnti raid history cleared.");
            return;
        }
        Integer id = h.slotToId.get(slot);
        if (id == null) {
            return;
        }
        for (Hit hit : history) {
            if (hit.id == id) {
                final Location target = hit.loc.clone();
                final int eventId = hit.id;
                Bukkit.getScheduler().runTask(this, () -> {
                    p.closeInventory();
                    p.teleport(target);
                    msg(p, "&aTeleported to event &e" + eventId + "&a (" + coords(target) + ").");
                });
                logEvent("GUI", p.getName() + " TELEPORTED TO EVENT " + eventId + " COORD=" + coords(target));
                return;
            }
        }
    }

    @EventHandler
    public void onGuiDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof GuiHolder) {
            e.setCancelled(true);
        }
    }

    // =====================================================================
    // SMALL DATA CLASSES
    // =====================================================================
    private static final class BcState {
        long first = 0L;
        int count = 0;
        long cooldownStart = 0L;
    }

    /** One recorded trigger (also used by DialogMenu). */
    static final class Hit {
        final int id;
        final String type;
        final String who;
        final String info;
        final Location loc;
        final long time;

        Hit(int id, String type, String who, String info, Location loc, long time) {
            this.id = id;
            this.type = type;
            this.who = who;
            this.info = info;
            this.loc = loc;
            this.time = time;
        }
    }

    private static final class GuiHolder implements InventoryHolder {
        Inventory inv;
        final Map<Integer, Integer> slotToId = new HashMap<>();

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }
            }
