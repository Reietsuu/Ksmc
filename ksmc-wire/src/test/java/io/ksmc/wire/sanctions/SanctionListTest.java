package io.ksmc.wire.sanctions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SanctionListTest {
    private static Sanction mute(long expiresAt) {
        Sanction s = new Sanction();
        s.id = "ab12";
        s.type = Sanction.Type.MUTE;
        s.uuid = "u1";
        s.reason = "spam {end}";
        s.issuer = "Alice";
        s.expiresAt = expiresAt;
        return s;
    }

    @Test
    void parsesDurations() {
        assertThat(Durations.parse("1d12h")).isEqualTo(36 * 3600_000L);
        assertThat(Durations.parse("2W")).isEqualTo(14 * 86400_000L);
        assertThat(Durations.parse("perm")).isZero();
        assertThat(Durations.parse(null)).isZero();
        for (String bad : new String[] {"7", "d", "1y", "0m", "-1d", "1d x"}) {
            assertThatThrownBy(() -> Durations.parse(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(Durations.end(0, 5)).isEqualTo("jamais");
        assertThat(Durations.end(90 * 60_000L, 0)).isEqualTo("dans 1 h 30 min (01/01/1970 01:30 UTC)");
    }

    @Test
    void appliesOnlyWhileTheModuleIsActiveAndUntilTheEnd() {
        SanctionList list = new SanctionList();
        String published = SanctionList.published(mute(1000));
        assertThat(published).doesNotContain("Alice");
        list.apply(SanctionList.key(Sanction.Type.MUTE, "u1"), published);
        assertThat(list.active(Sanction.Type.MUTE, "u1", 1)).isNull();
        list.apply(SanctionList.SETTINGS_KEY, "{}");
        Sanction s = list.active(Sanction.Type.MUTE, "u1", 999);
        assertThat(list.message(s, 1)).contains("spam {end}").contains("dans 1 min");
        assertThat(list.active(Sanction.Type.MUTE, "u1", 1000)).isNull();
        assertThat(list.active(Sanction.Type.BAN, "u1", 1)).isNull();
        list.apply(SanctionList.key(Sanction.Type.MUTE, "u1"), null);
        assertThat(list.active(Sanction.Type.MUTE, "u1", 1)).isNull();
    }

    @Test
    void recognisesMutedCommands() {
        SanctionList list = new SanctionList();
        assertThat(list.mutedCommand("/msg Bob salut")).isFalse();
        list.apply(SanctionList.SETTINGS_KEY, "{}");
        assertThat(list.mutedCommand("/msg Bob salut")).isTrue();
        assertThat(list.mutedCommand("/minecraft:TELL Bob x")).isTrue();
        assertThat(list.mutedCommand("me danse")).isTrue();
        assertThat(list.mutedCommand("/spawn msg")).isFalse();
    }
}
