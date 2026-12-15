package io.ksmc.bridge.bukkit;

import io.ksmc.bridge.NetworkSanctions;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

/** Bloque le chat et les commandes de message des joueurs mute (sur le serveur : un proxy ne peut pas retenir un message signé). */
final class BukkitMutes implements Listener {
    private final NetworkSanctions sanctions;

    BukkitMutes(NetworkSanctions sanctions) {
        this.sanctions = sanctions;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent event) {
        refuse(event, event.getPlayer(), sanctions.muteMessage(event.getPlayer().getUniqueId().toString()));
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        refuse(event, event.getPlayer(),
                sanctions.mutedCommand(event.getPlayer().getUniqueId().toString(), event.getMessage()));
    }

    private static void refuse(Cancellable event, Player player, String message) {
        if (message != null) {
            event.setCancelled(true);
            player.sendMessage(ChatColor.translateAlternateColorCodes('&', message));
        }
    }
}
