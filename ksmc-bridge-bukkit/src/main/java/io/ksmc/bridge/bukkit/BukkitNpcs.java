package io.ksmc.bridge.bukkit;

import io.ksmc.bridge.NetworkSigns;
import io.ksmc.bridge.Router;
import io.ksmc.wire.signs.NpcInfo;
import io.ksmc.wire.signs.SignBoard;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;

/**
 * PNJ de connexion sur un serveur Bukkit : entités immobiles et invulnérables, recréées si elles disparaissent, et commande
 * {@code /cloudnpc}. Sans PNJ pour cette task, ne fait rien.
 */
final class BukkitNpcs implements Listener, TabExecutor {
    static final String PERMISSION = "ksmc.command.npc";
    /** Début invisible du nom : reconnaît nos entités laissées dans un monde sauvegardé (avant Minecraft 1.13). */
    private static final String MARK = "§k§l§m§c§r";
    private static final double REACH = 4;

    private final KsmcBukkitBridge plugin;
    private final NetworkSigns signs;
    private final ClickGuard clicks;
    /** PNJ affichés, par identifiant. */
    private final Map<String, Entity> entities = new ConcurrentHashMap<String, Entity>();
    /** Dernier nom donné : les versions récentes réécrivent les codes de couleur, le relire ne suffit pas. */
    private final Map<String, String> texts = new ConcurrentHashMap<String, String>();
    /** Identifiant du PNJ par UUID d'entité. */
    private final Map<UUID, String> ids = new ConcurrentHashMap<UUID, String>();
    /** Apparence donnée à chaque mannequin. */
    private final Map<String, String> skins = new ConcurrentHashMap<String, String>();
    private final Set<String> unknownTypes = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private final ThreadLocal<Boolean> spawning = new ThreadLocal<Boolean>();

    BukkitNpcs(KsmcBukkitBridge plugin, NetworkSigns signs, ClickGuard clicks) {
        this.plugin = plugin;
        this.signs = signs;
        this.clicks = clicks;
    }

    // ---- Affichage -------------------------------------------------------------------------------

    /** Appelé chaque seconde, hors du thread principal. */
    void refresh() {
        Set<String> wanted = new HashSet<String>();
        for (final SignBoard.NpcView v : signs.npcs()) {
            World world = Bukkit.getWorld(v.npc.world);
            if (world == null) {
                continue;
            }
            wanted.add(v.npc.id);
            final Location at = new Location(world, v.npc.x, v.npc.y, v.npc.z, v.npc.yaw, 0);
            plugin.runAt(at, new Runnable() {
                public void run() {
                    show(v, at);
                }
            });
        }
        for (Map.Entry<String, Entity> e : entities.entrySet()) {
            if (!wanted.contains(e.getKey())) {
                remove(e.getKey(), e.getValue());
            }
        }
    }

    /** Arrêt du plugin : rien ne doit rester dans le monde sauvegardé. */
    void clear() {
        for (Map.Entry<String, Entity> e : entities.entrySet()) {
            try {
                e.getValue().remove();
            } catch (RuntimeException folia) {
                // autre région : l'entité n'est de toute façon pas enregistrée
            }
        }
        entities.clear();
        ids.clear();
    }

    private void remove(String id, final Entity entity) {
        entities.remove(id);
        texts.remove(id);
        skins.remove(id);
        ids.remove(entity.getUniqueId());
        plugin.runAt(entity.getLocation(), new Runnable() {
            public void run() {
                entity.remove();
            }
        });
    }

    private void show(SignBoard.NpcView v, Location at) {
        if (!at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) {
            return; // ne jamais charger un chunk pour un PNJ que personne ne voit
        }
        EntityType type = type(v.npc);
        Entity e = entities.get(v.npc.id);
        if (e != null && e.isValid() && e.getType() != type) {
            remove(v.npc.id, e);
            e = null;
        }
        if (e == null || !e.isValid()) {
            if (e != null) {
                ids.remove(e.getUniqueId());
            }
            e = spawn(type, at);
            if (e == null) {
                return;
            }
            entities.put(v.npc.id, e);
            texts.remove(v.npc.id);
            skins.remove(v.npc.id);
            ids.put(e.getUniqueId(), v.npc.id);
        }
        if (!v.text.equals(texts.put(v.npc.id, v.text))) {
            boolean marked = method(Entity.class, "setPersistent", boolean.class) == null;
            e.setCustomName((marked ? MARK : "") + ChatColor.translateAlternateColorCodes('&', v.text));
            e.setCustomNameVisible(!v.text.isEmpty());
        }
        String skin = v.npc.skin == null ? "" : v.npc.skin;
        if (type.name().equals("MANNEQUIN") && !skin.equals(skins.put(v.npc.id, skin))) {
            dress(e, skin);
        }
        if (e.getLocation().distanceSquared(at) > 0.01 && !plugin.isFolia()) {
            e.teleport(at); // poussé par un piston ou l'eau
        }
    }

    /** API de Paper 1.21.9 et plus récent. Le serveur demande le skin à Mojang ; en attendant, ou sans ce pseudo, skin par défaut. */
    private void dress(Entity e, String skin) {
        try {
            Class<?> mannequin = Class.forName("org.bukkit.entity.Mannequin");
            mannequin.getMethod("setImmovable", boolean.class).invoke(e, true);
            // « PNJ » écrit sous le nom
            mannequin.getMethod("setDescription", Class.forName("net.kyori.adventure.text.Component")).invoke(e, (Object) null);
            Class<?> profile = Class.forName("io.papermc.paper.datacomponent.item.ResolvableProfile");
            Object value;
            if (skin.isEmpty()) {
                value = mannequin.getMethod("defaultProfile").invoke(null);
            } else {
                Object builder = profile.getMethod("resolvableProfile").invoke(null);
                Class.forName("io.papermc.paper.datacomponent.item.ResolvableProfile$Builder").getMethod("name", String.class)
                        .invoke(builder, skin);
                value = Class.forName("io.papermc.paper.datacomponent.DataComponentBuilder").getMethod("build").invoke(builder);
            }
            mannequin.getMethod("setProfile", profile).invoke(e, value);
        } catch (ReflectiveOperationException | LinkageError unsupported) {
            if (!skin.isEmpty() && unknownTypes.add("skin")) {
                plugin.getLogger().warning("[ksmc] PNJ : skin non pris en charge par ce serveur (Paper 1.21.9 ou plus récent)");
            }
        }
    }

    /** Type demandé s'il existe dans cette version ; sans {@code setAI} (avant 1.9), seul le porte-armure reste immobile. */
    private EntityType type(NpcInfo npc) {
        EntityType fallback = EntityType.ARMOR_STAND;
        if (method(LivingEntity.class, "setAI", boolean.class) == null) {
            return fallback;
        }
        try {
            EntityType t = EntityType.valueOf(npc.type == null ? "VILLAGER" : npc.type);
            if (t.isSpawnable() && t.getEntityClass() != null && LivingEntity.class.isAssignableFrom(t.getEntityClass())) {
                return t;
            }
        } catch (IllegalArgumentException unknown) {
            // signalé ci-dessous
        }
        if (unknownTypes.add(npc.type)) {
            plugin.getLogger().warning("[ksmc] PNJ : type " + npc.type + " indisponible dans cette version, porte-armure à la place");
        }
        return fallback;
    }

    private Entity spawn(EntityType type, Location at) {
        for (Entity near : at.getWorld().getNearbyEntities(at, 2, 2, 2)) {
            if (near.getCustomName() != null && near.getCustomName().startsWith(MARK) && !ids.containsKey(near.getUniqueId())) {
                near.remove();
            }
        }
        Entity e;
        spawning.set(true);
        try {
            e = at.getWorld().spawnEntity(at, type);
        } finally {
            spawning.remove();
        }
        if (e == null || !e.isValid()) {
            return null; // refusé par un plugin de protection : nouvel essai à la seconde suivante
        }
        call(e, "setPersistent", false);
        call(e, "setInvulnerable", true);
        call(e, "setSilent", true);
        call(e, "setGravity", false);
        call(e, "setAI", false);
        call(e, "setCollidable", false);
        if (e instanceof LivingEntity) {
            ((LivingEntity) e).setRemoveWhenFarAway(false);
            ((LivingEntity) e).setCanPickupItems(false);
        }
        if (e instanceof ArmorStand) {
            ((ArmorStand) e).setGravity(false);
            ((ArmorStand) e).setBasePlate(false);
            ((ArmorStand) e).setArms(true);
        }
        return e;
    }

    private static java.lang.reflect.Method method(Class<?> type, String name, Class<?>... args) {
        try {
            return type.getMethod(name, args);
        } catch (NoSuchMethodException absent) {
            return null;
        }
    }

    /** Réglage absent de l'API 1.8.8 : sans effet s'il n'existe pas dans cette version. */
    private static void call(Entity e, String name, boolean value) {
        java.lang.reflect.Method m = method(e.getClass(), name, boolean.class);
        if (m != null) {
            try {
                m.setAccessible(true);
                m.invoke(e, value);
            } catch (ReflectiveOperationException ignored) {
                // réglage de confort
            }
        }
    }

    // ---- Jeu -------------------------------------------------------------------------------------

    private boolean ours(Entity e) {
        return !ids.isEmpty() && ids.containsKey(e.getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEntityEvent event) {
        click(event, event.getPlayer(), event.getRightClicked());
    }

    /** Porte-armure : événement distinct, avec ses propres écouteurs. */
    @EventHandler(priority = EventPriority.LOW)
    public void onInteractAt(PlayerInteractAtEntityEvent event) {
        click(event, event.getPlayer(), event.getRightClicked());
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onManipulate(PlayerArmorStandManipulateEvent event) {
        if (ours(event.getRightClicked())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onDamage(EntityDamageEvent event) {
        if (!ours(event.getEntity())) {
            return;
        }
        event.setCancelled(true);
        if (event instanceof EntityDamageByEntityEvent && ((EntityDamageByEntityEvent) event).getDamager() instanceof Player) {
            click(event, (Player) ((EntityDamageByEntityEvent) event).getDamager(), event.getEntity());
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onCombust(EntityCombustEvent event) {
        if (ours(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    /** Les protections qui interdisent les créatures ne visent pas nos PNJ. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSpawn(CreatureSpawnEvent event) {
        if (Boolean.TRUE.equals(spawning.get())) {
            event.setCancelled(false);
        }
    }

    private void click(Cancellable event, final Player player, Entity entity) {
        String id = ids.isEmpty() ? null : ids.get(entity.getUniqueId());
        if (id == null) {
            return;
        }
        event.setCancelled(true);
        if (!clicks.allow(player)) {
            return;
        }
        for (SignBoard.NpcView v : signs.npcs()) {
            if (!v.npc.id.equals(id)) {
                continue;
            }
            String refusal = signs.clickRefusal(v.destination, new Router.Permissions() {
                public boolean has(String permission) {
                    return player.hasPermission(permission);
                }
            });
            if (refusal != null) {
                player.sendMessage(ChatColor.RED + refusal);
                return;
            }
            final String service = v.destination.service.name;
            BukkitSigns.async(player, new Supplier<String>() {
                public String get() {
                    return signs.connect(player.getUniqueId().toString(), service);
                }
            }, null);
            return;
        }
    }

    // ---- Commande --------------------------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, final String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            sender.sendMessage(ChatColor.RED + "Tu n'as pas la permission.");
            return true;
        }
        boolean create = args.length >= 2 && args.length <= 4 && args[0].equalsIgnoreCase("create");
        if (!create && !(args.length == 1 && args[0].equalsIgnoreCase("remove"))) {
            sender.sendMessage(ChatColor.YELLOW + "Usage, là où se tient le PNJ : /cloudnpc create <task> [type] [pseudo du skin] ou /cloudnpc remove");
            return true;
        }
        if (!(sender instanceof Player)) {
            sender.sendMessage("En jeu seulement ; depuis la console du cloud : ksmc signs --help");
            return true;
        }
        Location at = ((Player) sender).getLocation();
        final NpcInfo npc;
        if (create) {
            npc = new NpcInfo();
            npc.world = at.getWorld().getName();
            npc.x = Math.floor(at.getX()) + 0.5;
            npc.y = at.getY();
            npc.z = Math.floor(at.getZ()) + 0.5;
            npc.yaw = Math.round(at.getYaw());
            npc.type = args.length >= 3 ? args[2].toUpperCase(Locale.ROOT) : "VILLAGER";
            npc.skin = args.length == 4 ? args[3] : null;
            npc.target = args[1];
        } else {
            npc = nearest(at);
            if (npc == null) {
                sender.sendMessage(ChatColor.RED + "Aucun PNJ à moins de " + (int) REACH + " blocs.");
                return true;
            }
        }
        final boolean creating = create;
        BukkitSigns.async(sender, new Supplier<String>() {
            public String get() {
                return creating ? signs.createNpc(npc) : signs.removeNpc(npc);
            }
        }, ChatColor.GREEN + (create ? "PNJ créé pour " + npc.target + ", sur tous les serveurs de cette task." : "PNJ retiré."));
        return true;
    }

    private NpcInfo nearest(Location at) {
        NpcInfo best = null;
        double distance = REACH * REACH;
        for (SignBoard.NpcView v : signs.npcs()) {
            double dx = v.npc.x - at.getX();
            double dy = v.npc.y - at.getY();
            double dz = v.npc.z - at.getZ();
            double d = dx * dx + dy * dy + dz * dz;
            if (d <= distance && v.npc.world.equals(at.getWorld().getName())) {
                best = v.npc;
                distance = d;
            }
        }
        return best;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return args.length == 1 ? Arrays.asList("create", "remove") : Collections.<String>emptyList();
    }

    /** Un clic par seconde et par joueur, panneaux et PNJ confondus. */
    static final class ClickGuard {
        private static final long DELAY_MS = 1000;
        private final Map<UUID, Long> last = new HashMap<UUID, Long>();

        synchronized boolean allow(Player player) {
            long now = System.currentTimeMillis();
            Long before = last.get(player.getUniqueId());
            if (before != null && now - before < DELAY_MS) {
                return false;
            }
            last.put(player.getUniqueId(), now);
            return true;
        }

        synchronized void forget(Player player) {
            last.remove(player.getUniqueId());
        }
    }
}
