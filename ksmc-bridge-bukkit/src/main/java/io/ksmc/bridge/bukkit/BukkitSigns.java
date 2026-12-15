package io.ksmc.bridge.bukkit;

import io.ksmc.bridge.NetworkSigns;
import io.ksmc.bridge.Router;
import io.ksmc.wire.signs.SignBoard;
import io.ksmc.wire.signs.SignInfo;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Panneaux de connexion sur un serveur Bukkit : texte rafraîchi chaque seconde, clic, protection et commande
 * {@code /cloudsign}. Sans panneau pour cette task, ne fait rien.
 */
final class BukkitSigns implements Listener, TabExecutor {
    static final String PERMISSION = "ksmc.command.sign";
    private static final long CLICK_DELAY_MS = 1000;
    private static final int REACH = 6;

    private final KsmcBukkitBridge plugin;
    private final NetworkSigns signs;
    /** Panneaux connus, par bloc. */
    private volatile Map<String, SignBoard.View> views = Collections.emptyMap();
    private final Map<UUID, Long> lastClick = new ConcurrentHashMap<UUID, Long>();

    BukkitSigns(KsmcBukkitBridge plugin, NetworkSigns signs) {
        this.plugin = plugin;
        this.signs = signs;
    }

    private static String key(String world, int x, int y, int z) {
        return world + "\n" + x + "\n" + y + "\n" + z;
    }

    private static String key(Block b) {
        return key(b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
    }

    private static String color(String s) {
        return ChatColor.translateAlternateColorCodes('&', s);
    }

    // ---- Affichage -------------------------------------------------------------------------------

    /** Appelé chaque seconde, hors du thread principal. */
    void refresh() {
        Map<String, SignBoard.View> next = new HashMap<String, SignBoard.View>();
        for (SignBoard.View v : signs.update()) {
            next.put(key(v.sign.world, v.sign.x, v.sign.y, v.sign.z), v);
        }
        views = next;
        for (final SignBoard.View v : next.values()) {
            SignInfo s = v.sign;
            World world = Bukkit.getWorld(s.world);
            if (world == null) {
                continue;
            }
            final Location at = new Location(world, s.x, s.y, s.z);
            plugin.runAt(at, new Runnable() {
                public void run() {
                    draw(at, v.lines);
                }
            });
        }
    }

    private static void draw(Location at, List<String> lines) {
        if (!at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) {
            return; // ne jamais charger un chunk pour un panneau que personne ne voit
        }
        BlockState state = at.getBlock().getState();
        if (!(state instanceof Sign)) {
            return;
        }
        Sign sign = (Sign) state;
        boolean changed = false;
        for (int i = 0; i < 4; i++) {
            String line = color(lines.get(i));
            if (ChatColor.stripColor(line).isEmpty()) {
                line = ""; // le serveur oublie une couleur sans texte : le panneau serait redessiné sans fin
            }
            if (!line.equals(sign.getLine(i))) {
                sign.setLine(i, line);
                changed = true;
            }
        }
        if (changed) {
            sign.update(false, false);
        }
    }

    // ---- Jeu -------------------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.LOW)
    public void onClick(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || views.isEmpty()) {
            return;
        }
        SignBoard.View view = views.get(key(event.getClickedBlock()));
        if (view == null) {
            return;
        }
        event.setCancelled(true); // sinon les versions récentes ouvrent l'édition du panneau
        final Player player = event.getPlayer();
        long now = System.currentTimeMillis();
        Long last = lastClick.get(player.getUniqueId());
        if (last != null && now - last < CLICK_DELAY_MS) {
            return;
        }
        lastClick.put(player.getUniqueId(), now);
        String refusal = NetworkSigns.refusal(view, new Router.Permissions() {
            public boolean has(String permission) {
                return player.hasPermission(permission);
            }
        });
        if (refusal != null) {
            player.sendMessage(color("&c") + refusal);
            return;
        }
        final String service = view.service.name;
        async(player, new java.util.function.Supplier<String>() {
            public String get() {
                return signs.connect(player.getUniqueId().toString(), service);
            }
        }, null);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (views.containsKey(key(event.getBlock()))) {
            event.setCancelled(true);
            if (event.getPlayer().hasPermission(PERMISSION)) {
                event.getPlayer().sendMessage(color("&ePanneau de connexion : /cloudsign remove avant de le casser."));
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastClick.remove(event.getPlayer().getUniqueId());
    }

    /** Attend le réseau hors du thread principal ; le joueur reçoit l'erreur ou, si c'est fait, {@code done}. */
    private void async(final CommandSender to, java.util.function.Supplier<String> request, final String done) {
        CompletableFuture.supplyAsync(request).thenAccept(new java.util.function.Consumer<String>() {
            public void accept(String error) {
                String message = error != null ? color("&c") + error : done;
                if (message != null) {
                    to.sendMessage(message);
                }
            }
        });
    }

    // ---- Commande --------------------------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, final String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            sender.sendMessage(color("&cTu n'as pas la permission."));
            return true;
        }
        boolean create = args.length == 2 && args[0].equalsIgnoreCase("create");
        if (!create && !(args.length == 1 && args[0].equalsIgnoreCase("remove"))) {
            sender.sendMessage(color("&eUsage, en regardant un panneau : /cloudsign create <task> ou /cloudsign remove"));
            return true;
        }
        if (!(sender instanceof Player)) {
            sender.sendMessage("En jeu seulement ; depuis la console du cloud : ksmc signs --help");
            return true;
        }
        final Block block = ((Player) sender).getTargetBlock((Set<Material>) null, REACH);
        if (block == null || !(block.getState() instanceof Sign)) {
            sender.sendMessage(color("&cRegarde un panneau à moins de " + REACH + " blocs."));
            return true;
        }
        final String world = block.getWorld().getName();
        final int x = block.getX();
        final int y = block.getY();
        final int z = block.getZ();
        if (create) {
            async(sender, new java.util.function.Supplier<String>() {
                public String get() {
                    return signs.create(world, x, y, z, args[1]);
                }
            }, color("&aPanneau créé pour " + args[1] + ", sur tous les serveurs de cette task."));
        } else {
            async(sender, new java.util.function.Supplier<String>() {
                public String get() {
                    return signs.remove(world, x, y, z);
                }
            }, color("&aPanneau de connexion retiré."));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return args.length == 1 ? Arrays.asList("create", "remove") : Collections.<String>emptyList();
    }
}
