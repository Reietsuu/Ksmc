package io.ksmc.bridge.vanilla;

import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.ksmc.bridge.NetworkPermissions;
import java.lang.reflect.Field;
import java.util.function.Predicate;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionProviderCheck;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Permissions {@code minecraft.command.<nom>} sur un serveur moddé : Minecraft n'y connaît que des niveaux d'opérateur. La condition des
 * commandes racines, sans accès officiel, est remplacée par un relais ; en cas d'échec, le serveur garde son comportement.
 */
public final class CommandPermissions {
    private static final Logger LOG = LoggerFactory.getLogger("ksmc-bridge");
    private static final String PREFIX = "minecraft.command.";

    private final NetworkPermissions network;
    private Field requirement;
    private Field source;
    private boolean unsupported;

    public CommandPermissions(NetworkPermissions network) {
        this.network = network;
        try {
            requirement = field(CommandNode.class, Predicate.class);
            source = field(CommandSourceStack.class, CommandSource.class);
        } catch (ReflectiveOperationException | RuntimeException e) {
            unsupported(e);
        }
    }

    /** Au démarrage et après chaque {@code /reload}, qui recrée toutes les commandes. */
    public void install(MinecraftServer server) {
        if (unsupported) {
            return;
        }
        try {
            for (CommandNode<CommandSourceStack> node : server.getCommands().getDispatcher().getRoot().getChildren()) {
                if (node instanceof LiteralCommandNode && !(node.getRequirement() instanceof Relay)) {
                    requirement.set(node, new Relay(PREFIX + name(node), node.getRequirement()));
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            unsupported(e);
        }
    }

    /** Un alias suit sa commande : {@code tp} → {@code teleport}. */
    private static String name(CommandNode<CommandSourceStack> node) {
        return node.getRedirect() instanceof LiteralCommandNode<CommandSourceStack> target ? target.getName() : node.getName();
    }

    /** Commandes proposées aux joueurs, recalculées d'après les nouveaux droits ; thread du serveur. */
    public void refresh(MinecraftServer server) {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            server.getCommands().sendCommands(p);
        }
    }

    /**
     * Joueur qui a tapé la commande, ou {@code null} (console, panneau, bloc de commande). Surtout pas l'entité de la source :
     * {@code /execute as Admin run …} la remplace, et un mod qui vérifie un droit pendant l'exécution verrait ceux d'Admin.
     */
    public String author(CommandSourceStack stack) {
        if (unsupported || stack.getServer() == null) {
            return null;
        }
        try {
            Object origin = source.get(stack);
            if (stack.getEntity() instanceof ServerPlayer p && p.commandSource() == origin) {
                return p.getUUID().toString();
            }
            for (ServerPlayer p : stack.getServer().getPlayerList().getPlayers()) {
                if (p.commandSource() == origin) {
                    return p.getUUID().toString();
                }
            }
        } catch (IllegalAccessException e) {
            unsupported(e);
        }
        return null;
    }

    /** Réponse du réseau pour l'auteur d'une commande, {@code null} s'il ne se prononce pas. */
    public Boolean check(CommandSourceStack stack, String permission) {
        if (network.resolver().isEmpty()) {
            return null;
        }
        String uuid = author(stack);
        return uuid == null ? null : network.check(uuid, permission);
    }

    private void unsupported(Exception e) {
        unsupported = true;
        LOG.warn("[ksmc] permissions du réseau non appliquées aux commandes de base sur cette version du serveur", e);
    }

    private static Field field(Class<?> owner, Class<?> type) throws NoSuchFieldException {
        for (Field f : owner.getDeclaredFields()) {
            if (f.getType() == type) {
                f.setAccessible(true);
                return f;
            }
        }
        throw new NoSuchFieldException(type.getName() + " (" + owner.getName() + ")");
    }

    private final class Relay implements Predicate<CommandSourceStack> {
        private final String permission;
        private final Predicate<CommandSourceStack> original;

        Relay(String permission, Predicate<CommandSourceStack> original) {
            this.permission = permission;
            this.original = original;
        }

        /** Un accord ne remplace qu'un niveau d'opérateur, jamais la condition propre à un mod. */
        @Override
        public boolean test(CommandSourceStack stack) {
            Boolean b = check(stack, permission);
            if (b == null || (b && !(original instanceof PermissionProviderCheck))) {
                return original.test(stack);
            }
            return b;
        }
    }
}
