package io.ksmc.servertest;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;

/**
 * Contrôles du bridge dans un vrai serveur moddé, avec de faux joueurs. Les droits et le mute viennent de {@code ModdedServersTest}
 * (ksmc-e2e), qui lit les lignes {@code KSMC-TEST} de la sortie du serveur ; {@code KSMC-TEST RETRAIT} lui demande de retirer Bob de son groupe.
 */
final class Scenario {
    /** Réponse d'un mod qui vérifie {@code ksmctest.a.<nom>} : {@code true}, {@code false} ou {@link #UNSET}. */
    interface ModPermission {
        String check(ServerPlayer player, String name);
    }

    static final String UNSET = "défaut";

    private final MinecraftServer server;
    private final ModPermission mod;
    private final Map<String, EmbeddedChannel> channels = new HashMap<>();

    private Scenario(MinecraftServer server, ModPermission mod) {
        this.server = server;
        this.mod = mod;
    }

    static void start(MinecraftServer server, ModPermission mod) {
        Thread t = new Thread(() -> {
            try {
                new Scenario(server, mod).run();
            } catch (Throwable e) {
                print("KO exception " + e);
                e.printStackTrace();
            }
            print("FIN");
            server.halt(false);
        }, "ksmc-servertest");
        t.setDaemon(true);
        t.start();
    }

    private void run() throws InterruptedException {
        ServerPlayer bob = join("Bob", 1);
        ServerPlayer admin = join("Admin", 2);
        ServerPlayer eve = join("Eve", 3);
        join("Victim", 4);
        command(null, "op Admin");

        check("permissions reçues", until(() -> can(bob, "kick")), true);
        check("Bob ban", can(bob, "ban"), false);
        check("Bob tp, alias de teleport", can(bob, "tp"), true);
        check("Bob me, refusé par le réseau", can(bob, "me"), false);
        check("Bob help", can(bob, "help"), true);
        check("Eve kick", can(eve, "kick"), false);
        check("Eve me", can(eve, "me"), true);
        check("Admin stop, opérateur", can(admin, "stop"), true);
        check("Admin gamemode, refusé par le réseau", can(admin, "gamemode"), false);

        command(eve, "kick Victim");
        check("Eve n'expulse pas", channels.get("Victim").isOpen(), true);
        command(bob, "kick Victim");
        check("Bob expulse", until(() -> !channels.get("Victim").isOpen()), true);

        // /execute as ne doit pas prêter les droits d'un autre joueur
        command(bob, "execute as Admin run op Bob");
        check("Bob execute as Admin run op Bob", isOp(bob), false);
        command(admin, "execute as Bob run op Eve");
        check("Admin execute as Bob run op Eve", isOp(eve), true);
        command(null, "deop Eve");
        check("source de Bob, entité Admin", can(bob.createCommandSourceStack().withEntity(admin), "op"), false);
        check("source d'Admin, entité Bob", can(admin.createCommandSourceStack().withEntity(bob), "op"), true);

        check("mod : Bob home", mod.check(bob, "home"), "true");
        check("mod : Bob secret", mod.check(bob, "secret"), "false");
        check("mod : Bob other", mod.check(bob, "other"), UNSET);
        check("mod : Eve home", mod.check(eve, "home"), UNSET);

        clear("Eve");
        command(eve, "me coucou");
        check("mute : Eve reçoit le motif", until(() -> sent("Eve").contains("MOTIF-TEST")), true);

        long before = commandLists("Bob");
        command(null, "reload");
        check("reload : liste des commandes renvoyée", until(() -> commandLists("Bob") > before), true);
        check("reload : Bob kick", can(bob, "kick"), true);
        check("reload : Bob me", can(bob, "me"), false);
        check("reload : Bob ban", can(bob, "ban"), false);

        long reloaded = commandLists("Bob");
        print("RETRAIT");
        check("retrait du groupe : Bob kick", until(() -> !can(bob, "kick")), true);
        check("retrait du groupe : Bob me", can(bob, "me"), true);
        check("retrait du groupe : mod, Bob home", mod.check(bob, "home"), UNSET);
        check("retrait du groupe : liste des commandes renvoyée", until(() -> commandLists("Bob") > reloaded), true);
    }

    private ServerPlayer join(String name, int id) {
        return onServer(() -> {
            CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(new UUID(0, id), name), false);
            ServerPlayer p = new ServerPlayer(server, server.overworld(), cookie.gameProfile(), cookie.clientInformation());
            Connection connection = new Connection(PacketFlow.SERVERBOUND);
            channels.put(name, new EmbeddedChannel(connection));
            server.getPlayerList().placeNewPlayer(connection, p, cookie);
            return p;
        });
    }

    private <T> T onServer(Supplier<T> task) {
        return server.submit(task).join();
    }

    private boolean can(ServerPlayer p, String command) {
        return can(p.createCommandSourceStack(), command);
    }

    private boolean can(CommandSourceStack source, String command) {
        return onServer(() -> CommandAccess.canUse(server.getCommands(), source, command));
    }

    /** {@code null} : console. */
    private void command(ServerPlayer p, String line) {
        onServer(() -> {
            server.getCommands().performPrefixedCommand(p == null ? server.createCommandSourceStack() : p.createCommandSourceStack(), line);
            return null;
        });
    }

    private boolean isOp(ServerPlayer p) {
        return onServer(() -> server.getPlayerList().isOp(p.nameAndId()));
    }

    private void clear(String player) {
        onServer(() -> {
            channels.get(player).flushOutbound();
            channels.get(player).outboundMessages().clear();
            return null;
        });
    }

    private String sent(String player) {
        return onServer(() -> {
            channels.get(player).flushOutbound();
            return channels.get(player).outboundMessages().toString();
        });
    }

    private long commandLists(String player) {
        return onServer(() -> {
            channels.get(player).flushOutbound();
            return channels.get(player).outboundMessages().stream().filter(ClientboundCommandsPacket.class::isInstance).count();
        });
    }

    private static boolean until(BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 300; i++) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(100);
        }
        return false;
    }

    private static void check(String what, Object got, Object want) {
        print(Objects.equals(got, want) ? "ok " + what : "KO " + what + " : " + got + " au lieu de " + want);
    }

    private static void print(String line) {
        System.out.println("KSMC-TEST " + line);
    }
}
