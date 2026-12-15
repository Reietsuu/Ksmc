package io.ksmc.bridge.vanilla;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.mojang.serialization.MapCodec;
import io.ksmc.bridge.NetworkPermissions;
import java.lang.reflect.Field;
import java.util.function.Predicate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.PermissionProviderCheck;
import net.minecraft.server.permissions.PermissionSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Permissions {@code minecraft.command.<nom>} sur un serveur moddé : Minecraft n'y connaît que des niveaux d'opérateur. La condition des
 * commandes racines, sans accès officiel, est remplacée. Version de Minecraft incompatible : avertissement, serveur intact.
 */
public final class CommandPermissions {
    private static final Logger LOG = LoggerFactory.getLogger("ksmc-bridge");
    private static final String PREFIX = "minecraft.command.";
    /** Condition d'une commande ouverte à tous. */
    private static final Predicate<?> OPEN = LiteralArgumentBuilder.literal("ksmc").getRequirement();

    private final NetworkPermissions network;
    private volatile boolean unsupported;

    public CommandPermissions(NetworkPermissions network) {
        this.network = network;
    }

    /** À chaque enregistrement des commandes : démarrage et {@code /reload}. La condition propre à un mod est laissée telle quelle. */
    public void install(CommandDispatcher<CommandSourceStack> dispatcher) {
        if (unsupported) {
            return;
        }
        try {
            Field requirement = CommandNode.class.getDeclaredField("requirement");
            requirement.setAccessible(true);
            for (CommandNode<CommandSourceStack> node : dispatcher.getRoot().getChildren()) {
                if (!(node instanceof LiteralCommandNode)) {
                    continue;
                }
                PermissionCheck original;
                if (node.getRequirement() == OPEN) {
                    original = PermissionCheck.AlwaysPass.INSTANCE;
                } else if (node.getRequirement() instanceof PermissionProviderCheck<?> level) {
                    original = level.test();
                } else {
                    continue;
                }
                if (!(original instanceof NetworkCheck)) {
                    requirement.set(node, new PermissionProviderCheck<CommandSourceStack>(new NetworkCheck(PREFIX + name(node), original)));
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            unsupported(e);
        }
    }

    /** Un alias suit sa commande : {@code tp} → {@code teleport}. */
    private static String name(CommandNode<CommandSourceStack> node) {
        return node.getRedirect() instanceof LiteralCommandNode<CommandSourceStack> target ? target.getName() : node.getName();
    }

    /** Commandes proposées aux joueurs, recalculées d'après les nouveaux droits ; thread du serveur. */
    public void refresh(MinecraftServer server) {
        if (unsupported) {
            return;
        }
        try {
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (!(p.permissions() instanceof PlayerPermissions)) {
                    throw new IllegalStateException("droits du joueur sans identité");
                }
                server.getCommands().sendCommands(p);
            }
        } catch (RuntimeException | LinkageError e) {
            unsupported(e);
        }
    }

    /**
     * Réponse du réseau pour le joueur qui a tapé une commande, {@code null} s'il ne se prononce pas ou si ce n'est pas un joueur.
     * Surtout pas l'entité de la source : {@code /execute as Admin run …} la remplace, et un mod verrait les droits d'Admin.
     */
    public Boolean check(CommandSourceStack stack, String permission) {
        return check(stack.permissions(), permission);
    }

    private Boolean check(PermissionSet author, String permission) {
        return author instanceof PlayerPermissions p ? network.check(p.player().toString(), permission) : null;
    }

    private void unsupported(Throwable e) {
        unsupported = true;
        LOG.warn("[ksmc] permissions du réseau non appliquées aux commandes de base sur cette version de Minecraft", e);
    }

    private final class NetworkCheck implements PermissionCheck {
        private final String permission;
        private final PermissionCheck original;

        NetworkCheck(String permission, PermissionCheck original) {
            this.permission = permission;
            this.original = original;
        }

        @Override
        public boolean check(PermissionSet author) {
            Boolean b = CommandPermissions.this.check(author, permission);
            return b == null ? original.check(author) : b;
        }

        @Override
        public MapCodec<? extends PermissionCheck> codec() {
            return original.codec();
        }
    }
}
