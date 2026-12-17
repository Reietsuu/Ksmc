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
        assertThat(settings("{}").otherServersFormat).isEmpty();
        assertThat(settings("{}").sidebar).isEmpty();
        assertThat(settings("{\"sidebar\": [\"a\"], \"sidebarTasks\": [\"lobby\"]}").sidebarTasks).containsExactly("lobby");
        assertThat(settings("{\"otherServersFormat\": \"{player} {server}\"}").otherServersFormat).isEqualTo("{player} {server}");
        TablistSettings s = settings("{\"header\": [], \"footer\": [\"a\", \"b\"], \"playerFormat\": \"\", \"sortByGroup\": false}");
        assertThat(s.header).isEmpty();
        assertThat(s.footer).containsExactly("a", "b");
        assertThat(s.playerFormat).isEmpty();
        assertThat(s.sortByGroup).isFalse();
        assertThat(s.refreshSeconds).isEqualTo(2);
    }

    @Test
    void refusesMistakes() {
        for (String bad : new String[] {"{\"header\": \"texte\"}", "{\"playerFormat\": \"{prefix}\"}", "{\"refreshSeconds\": 0}",
                "{\"otherServersFormat\": \"{server}\"}",
                "{\"sidebar\": [" + "\"x\",".repeat(15) + "\"x\"]}"}) {
            assertThatThrownBy(() -> settings(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
