package io.ksmc.bridge.bukkit;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SignBacksTest {
    @Test
    void onlyDyedBlocksChangeAndKeepTheirMaterial() {
        assertThat(SignBacks.dyed("WHITE_WOOL", "lime")).isEqualTo("LIME_WOOL");
        assertThat(SignBacks.dyed("LIGHT_BLUE_STAINED_GLASS", "red")).isEqualTo("RED_STAINED_GLASS");
        assertThat(SignBacks.dyed("RED_TERRACOTTA", "light_gray")).isEqualTo("LIGHT_GRAY_TERRACOTTA");
        for (String decor : new String[] {"STONE", "TERRACOTTA", "WHITE_GLAZED_TERRACOTTA", "OAK_PLANKS", "WHITE_CONCRETE_POWDER"}) {
            assertThat(SignBacks.dyed(decor, "lime")).as(decor).isNull();
        }
    }
}
