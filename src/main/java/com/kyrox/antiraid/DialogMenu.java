package com.kyrox.antiraid;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachmentInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * KYROX SMP - ANTI-RAID MENU (native Minecraft dialog screen, Paper 1.21.7+).
 * Only loaded when the server supports dialogs.
 */
final class DialogMenu {

    private static final String PERM_STAFF = "kyrox.antiraid.staff";
    private static final int BTN_WIDTH = 150;

    private final KyroxAntiRaid plugin;

    DialogMenu(KyroxAntiRaid plugin) {
        this.plugin = plugin;
    }

    // =====================================================================
    // small helpers
    // =====================================================================
    private static DialogBody text(String t, NamedTextColor c) {
        return DialogBody.plainMessage(Component.text(t, c));
    }

    /** "Label: Value" - white label, green value */
    private static DialogBody status(String label, String value) {
        return DialogBody.plainMessage(
                Component.text(label + ": ", NamedTextColor.WHITE)
                        .append(Component.text(value, NamedTextColor.GREEN)));
    }

    /** One clickable button. The click runs on the main thread and re-checks the staff permission. */
    private ActionButton button(String label, String tip, NamedTextColor color, Consumer<Player> onClick) {
        DialogAction action = DialogAction.customClick((view, audience) -> {
            if (!(audience instanceof Player)) {
                return;
            }
            final Player p = (Player) audience;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!p.hasPermission(PERM_STAFF)) {
                    plugin.msg(p, "&cStaff only.");
                    return;
                }
                onClick.accept(p);
            });
        }, ClickCallback.Options.builder().build());
        return ActionButton.create(Component.text(label, color),
                Component.text(tip, NamedTextColor.GRAY), BTN_WIDTH, action);
    }

    private ActionButton backButton() {
        return button("Back", "Return to the menu", NamedTextColor.WHITE, this::openMain);
    }

    private void show(Player p, String title, List<DialogBody> body, List<ActionButton> buttons,
                      ActionButton exit, int columns) {
        Dialog dialog = Dialog.create(f -> f.empty()
                .base(DialogBase.builder(Component.text(title, NamedTextColor.GREEN, TextDecoration.BOLD))
                        .body(body)
                        .canCloseWithEscape(true)
                        .build())
                .type(DialogType.multiAction(buttons, exit, columns)));
        p.showDialog(dialog);
    }

    private void teleportTo(Player p, Location loc, String what) {
        if (loc == null) {
            plugin.msg(p, "&cNothing to teleport to yet.");
            return;
        }
        p.teleport(loc.clone());
        plugin.msg(p, "&aTeleported to " + what + " (" + plugin.coords(loc) + ").");
        plugin.logEvent("GUI", p.getName() + " TELEPORTED TO " + what.toUpperCase() + " COORD=" + plugin.coords(loc));
    }

    // =====================================================================
    // MAIN SCREEN
    // =====================================================================
    void openMain(Player p) {
        List<DialogBody> body = new ArrayList<>();
        body.add(text("Protection Active", NamedTextColor.GREEN));
        body.add(status("Lava Spawn", "Protected"));
        body.add(status("Broadcast Spam", "Monitored"));
        body.add(status("Command Blocks", "Blocked"));
        body.add(status("LP Access", "Console Only"));

        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("Anti-Raid Logs", "Recent triggers", NamedTextColor.WHITE, this::openLogs));
        buttons.add(button("Lava Alerts", "Lava on spawn info", NamedTextColor.WHITE, this::openLava));
        buttons.add(button("Broadcast Monitor", "Rapid /bc info", NamedTextColor.WHITE, this::openBroadcast));
        buttons.add(button("Command Block Alert", "Blocked command blocks", NamedTextColor.WHITE, this::openCommandBlocks));
        buttons.add(button("Perm Check", "Inspect a player's permissions", NamedTextColor.WHITE, this::openPermPlayers));
        buttons.add(button("Refresh Status", "Reload this screen", NamedTextColor.WHITE, this::openMain));

        show(p, "KYROX SMP ANTI-RAID MENU", body, buttons, null, 2);
    }

    // =====================================================================
    // ANTI-RAID LOGS
    // =====================================================================
    void openLogs(Player p) {
        List<DialogBody> body = new ArrayList<>();
        body.add(text("Anti-Raid Logs (" + plugin.history.size() + " entries)", NamedTextColor.GREEN));
        if (plugin.history.isEmpty()) {
            body.add(text("No triggers recorded yet.", NamedTextColor.GRAY));
        }
        int shown = 0;
        for (KyroxAntiRaid.Hit h : plugin.history) {
            if (shown >= 8) {
                break;
            }
            body.add(text("#" + h.id + " " + h.type + " - " + h.who + " <" + plugin.coords(h.loc) + "> ("
                    + plugin.ago(h.time) + " ago)", NamedTextColor.WHITE));
            shown++;
        }

        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("Teleport #1", "Teleport to the newest trigger", NamedTextColor.WHITE, v -> {
            KyroxAntiRaid.Hit newest = plugin.history.peekFirst();
            teleportTo(v, newest == null ? null : newest.loc, "event " + (newest == null ? "-" : newest.id));
        }));
        buttons.add(button("Clear History", "Deletes the menu history (log file is kept)", NamedTextColor.RED, v -> {
            plugin.history.clear();
            plugin.logEvent("GUI", "HISTORY CLEARED BY " + v.getName());
            plugin.msg(v, "&eAnti raid history cleared.");
            openLogs(v);
        }));
        buttons.add(button("Refresh", "Reload the list", NamedTextColor.WHITE, this::openLogs));

        show(p, "Anti-Raid Logs", body, buttons, backButton(), 2);
    }

    // =====================================================================
    // LAVA ALERTS
    // =====================================================================
    void openLava(Player p) {
        List<DialogBody> body = new ArrayList<>();
        body.add(status("Spawn world", plugin.spawnWorld));
        body.add(status("Spawn box X", plugin.minX + " to " + plugin.maxX));
        body.add(status("Spawn box Z", plugin.minZ + " to " + plugin.maxZ));
        body.add(status("Lava alerts this session", String.valueOf(plugin.lavaCount)));
        body.add(status("Last lava placer", plugin.lastLavaTime == 0L
                ? "none yet"
                : plugin.lastLavaPlacer + " (" + plugin.ago(plugin.lastLavaTime) + " ago)"));
        body.add(text("WorldGuard does the real protection. This is the alert layer.", NamedTextColor.GRAY));

        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("Teleport to last lava", "Go to the last lava alert",
                NamedTextColor.WHITE, v -> teleportTo(v, plugin.lastLavaLoc, "last lava alert")));
        buttons.add(button("Refresh", "Reload", NamedTextColor.WHITE, this::openLava));

        show(p, "Lava Alerts", body, buttons, backButton(), 2);
    }

    // =====================================================================
    // BROADCAST MONITOR
    // =====================================================================
    void openBroadcast(Player p) {
        List<DialogBody> body = new ArrayList<>();
        body.add(status("Auto-ban rule", plugin.bcLimit + " /bc within " + (plugin.bcWindowMs / 1000L) + "s"));
        body.add(status("Normal cooldown", (plugin.bcCooldownMs / 1000L) + "s"));
        body.add(status("Players tracked", String.valueOf(plugin.trackedBcPlayers())));
        body.add(status("Rapid /bc bans this session", String.valueOf(plugin.bcBanCount)));
        body.add(text("Ban reason: RAPID BROADCAST ANTI RAID DETECTED", NamedTextColor.GRAY));

        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("Refresh", "Reload", NamedTextColor.WHITE, this::openBroadcast));

        show(p, "Broadcast Monitor", body, buttons, backButton(), 1);
    }

    // =====================================================================
    // COMMAND BLOCK ALERT
    // =====================================================================
    void openCommandBlocks(Player p) {
        List<DialogBody> body = new ArrayList<>();
        body.add(status("Blocked placements this session", String.valueOf(plugin.cmdBlockCount)));
        body.add(status("Last attempt", plugin.lastCmdBlockTime == 0L
                ? "none yet"
                : plugin.lastCmdBlockWho + " (" + plugin.ago(plugin.lastCmdBlockTime) + " ago)"));
        body.add(text("Only KYROX whitelisted staff can place command blocks.", NamedTextColor.GRAY));

        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("Teleport to last", "Go to the last blocked placement",
                NamedTextColor.WHITE, v -> teleportTo(v, plugin.lastCmdBlockLoc, "last command block attempt")));
        buttons.add(button("Refresh", "Reload", NamedTextColor.WHITE, this::openCommandBlocks));

        show(p, "Command Block Alert", body, buttons, backButton(), 2);
    }

    // =====================================================================
    // PERM CHECK (pick an online player, then see the permissions)
    // =====================================================================
    void openPermPlayers(Player p) {
        List<DialogBody> body = new ArrayList<>();
        body.add(text("Pick an online player to inspect.", NamedTextColor.WHITE));

        List<ActionButton> buttons = new ArrayList<>();
        int count = 0;
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (count >= 40) {
                break;
            }
            final String name = online.getName();
            buttons.add(button(name, "Show permissions of " + name, NamedTextColor.WHITE,
                    v -> openPerms(v, name)));
            count++;
        }

        show(p, "Perm Check", body, buttons, backButton(), 2);
    }

    void openPerms(Player viewer, String targetName) {
        Player t = Bukkit.getPlayerExact(targetName);
        if (t == null) {
            plugin.msg(viewer, "&cPlayer must be online.");
            openPermPlayers(viewer);
            return;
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

        List<DialogBody> body = new ArrayList<>();
        String head;
        if (all) {
            head = "Player " + t.getName() + " Permissions: * (ALL PERMISSIONS)";
        } else if (t.isOp()) {
            head = "Player " + t.getName() + " Permissions: OP (ALL DEFAULT OP PERMISSIONS) + "
                    + nodes.size() + " node(s)";
        } else {
            head = "Player " + t.getName() + " Permissions: " + nodes.size() + " node(s)";
        }
        body.add(text(head, NamedTextColor.GREEN));

        final int max = 25;
        int shown = 0;
        for (String node : nodes) {
            if (shown >= max) {
                break;
            }
            body.add(text("- " + node, NamedTextColor.GRAY));
            shown++;
        }
        if (nodes.size() > max) {
            body.add(text("... and " + (nodes.size() - max) + " more. Use /perm check " + t.getName() + " <page>",
                    NamedTextColor.YELLOW));
        }

        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("Refresh", "Reload", NamedTextColor.WHITE, v -> openPerms(v, targetName)));
        ActionButton back = button("Back", "Back to the player list", NamedTextColor.WHITE, this::openPermPlayers);

        plugin.logEvent("PERM CHECK", "STAFF=" + viewer.getName() + " TARGET=" + t.getName() + " (GUI)");
        show(viewer, "Perm Check", body, buttons, back, 1);
    }
}
