package io.ksmc.bridge.bukkit;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;

/**
 * Couleur du bloc qui porte un panneau. Seul un bloc déjà teint (laine, béton, verre, terre cuite) change, et il garde sa matière : le décor
 * du lobby n'est jamais remplacé.
 */
final class SignBacks {
    /** Matières teintes depuis Minecraft 1.13 : {@code <COULEUR>_<MATIÈRE>}. */
    private static final List<String> KINDS = Arrays.asList("WOOL", "CONCRETE", "STAINED_GLASS", "TERRACOTTA");
    /** Avant 1.13 : une matière, et la couleur dans les données du bloc, dans l'ordre de {@link io.ksmc.wire.signs.SignSettings#COLORS}. */
    private static final List<String> LEGACY = Arrays.asList("WOOL", "CONCRETE", "STAINED_GLASS", "STAINED_CLAY");

    private SignBacks() {
    }

    static void paint(BlockState sign, String color) {
        Block back = sign.getBlock().getRelative(support(sign));
        if (!back.getWorld().isChunkLoaded(back.getX() >> 4, back.getZ() >> 4)) {
            return;
        }
        String now = back.getType().name();
        if (LEGACY.contains(now)) {
            paintLegacy(back, (byte) io.ksmc.wire.signs.SignSettings.COLORS.indexOf(color));
            return;
        }
        String wanted = dyed(now, color);
        Material material = wanted == null || wanted.equals(now) ? null : Material.getMaterial(wanted);
        if (material != null) {
            back.setType(material, false); // sans physique : le panneau reste accroché
        }
    }

    /** Même matière dans cette couleur, ou {@code null} si {@code material} n'est pas un bloc teint. */
    static String dyed(String material, String color) {
        for (String kind : KINDS) {
            if (material.endsWith("_" + kind)) {
                String dye = material.substring(0, material.length() - kind.length() - 1);
                return io.ksmc.wire.signs.SignSettings.COLORS.contains(dye.toLowerCase(java.util.Locale.ROOT))
                        ? color.toUpperCase(java.util.Locale.ROOT) + "_" + kind : null;
            }
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private static void paintLegacy(Block back, byte data) {
        if (back.getData() == data) {
            return;
        }
        try {
            // retiré de l'API 1.13
            Block.class.getMethod("setData", byte.class, boolean.class).invoke(back, data, false);
        } catch (ReflectiveOperationException absent) {
            // bloc laissé tel quel
        }
    }

    /** Bloc auquel un panneau mural est accroché ; celui du dessus pour un panneau suspendu, du dessous pour les autres. */
    private static BlockFace support(BlockState sign) {
        try {
            if (sign.getType().name().endsWith("_HANGING_SIGN")) {
                return BlockFace.UP;
            }
            Method data = Block.class.getMethod("getBlockData");
            Class<?> directional = Class.forName("org.bukkit.block.data.Directional");
            Object d = data.invoke(sign.getBlock());
            return directional.isInstance(d) ? ((BlockFace) directional.getMethod("getFacing").invoke(d)).getOppositeFace() : BlockFace.DOWN;
        } catch (ReflectiveOperationException before113) {
            return sign.getData() instanceof org.bukkit.material.Sign
                    ? ((org.bukkit.material.Sign) sign.getData()).getAttachedFace() : BlockFace.DOWN;
        }
    }
}
