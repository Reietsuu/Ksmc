package io.ksmc.module.tablist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.ksmc.wire.tablist.TablistSettings;
import org.junit.jupiter.api.Test;

class TablistModuleTest {
    private static TablistSettings settings(String json) throws Exception {
        return TablistModule.settings(new ObjectMapper().readTree(json));
    }

    @Test
    void readsTheConfigurationAndKeepsDefaults() throws Exception {
        assertThat(settings("{}").header).isNotEmpty();
        TablistSettings s = settings("{\"header\": [], \"footer\": [\"a\", \"b\"], \"playerFormat\": \"\", \"sortByGroup\": false}");
        assertThat(s.header).isEmpty();
        assertThat(s.footer).containsExactly("a", "b");
        assertThat(s.playerFormat).isEmpty();
        assertThat(s.sortByGroup).isFalse();
        assertThat(s.refreshSeconds).isEqualTo(2);
    }

    @Test
    void refusesMistakes() {
        for (String bad : new String[] {"{\"header\": \"texte\"}", "{\"playerFormat\": \"{prefix}\"}", "{\"refreshSeconds\": 0}"}) {
            assertThatThrownBy(() -> settings(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
