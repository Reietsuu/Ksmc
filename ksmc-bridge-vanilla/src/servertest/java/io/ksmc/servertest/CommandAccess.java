package io.ksmc.servertest;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.CommandNode;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

/** Droit d'utiliser une commande racine. Par réflexion : Minecraft 26.4 a supprimé {@code Commands.getDispatcher()}. */
final class CommandAccess {
    private CommandAccess() {
    }

    static boolean canUse(Commands commands, CommandSourceStack source, String command) {
        try {
            Method dispatcher;
            try {
                dispatcher = Commands.class.getMethod("getDispatcher");
            } catch (NoSuchMethodException e) {
                return since264(commands, source, command);
            }
            return canUse((CommandDispatcher<?>) dispatcher.invoke(commands), source, command);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("commandes illisibles sur cette version de Minecraft", e);
        }
    }

    private static boolean since264(Commands commands, CommandSourceStack source, String command) throws ReflectiveOperationException {
        Object box = Commands.class.getMethod("parseBox").invoke(commands);
        Field dispatcher = Class.forName("net.minecraft.commands.CommandBox").getDeclaredField("dispatcher");
        dispatcher.setAccessible(true);
        Object context = Class.forName("net.minecraft.commands.ParseContext").getMethod("of", CommandSourceStack.class).invoke(null, source);
        return canUse((CommandDispatcher<?>) dispatcher.get(box), context, command);
    }

    @SuppressWarnings("unchecked")
    private static <S> boolean canUse(CommandDispatcher<S> dispatcher, Object source, String command) {
        CommandNode<S> node = dispatcher.getRoot().getChild(command);
        return node.canUse((S) source);
    }
}
