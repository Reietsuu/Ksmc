package io.ksmc.module.permissions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.ksmc.wire.permissions.PermissionEntry;
import io.ksmc.wire.permissions.PermissionPlayer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PermissionStoreTest {
    private static final UUID ALICE = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @TempDir
    Path dir;
    private long now = 1_000;
    private final List<String> changes = new ArrayList<>();

    private PermissionStore open() throws Exception {
        return new PermissionStore(dir, () -> now, (key, json) -> changes.add((json == null ? "-" : "+") + key));
    }

    @Test
    void dataSurvivesARestartAndUnfinishedWritesAreRemoved() throws Exception {
        PermissionStore s = open();
        s.updateGroup("Admin", g -> g.priority = 100);
        s.updatePlayer(ALICE, "Alice", p -> p.groups.add(new PermissionPlayer.Membership("admin", 0)));
        Files.writeString(dir.resolve("group.x.tmp"), "{");
        PermissionStore again = open();
        assertThat(again.entries()).isEqualTo(s.entries()).containsOnlyKeys("group.admin", "player." + ALICE);
        assertThat(again.uuidOf("ALICE")).isEqualTo(ALICE);
        assertThat(dir.resolve("group.x.tmp")).doesNotExist();
    }

    @Test
    void deletingAGroupRemovesEveryMention() throws Exception {
        PermissionStore s = open();
        s.updateGroup("vip", g -> { });
        s.updateGroup("admin", g -> { });
        s.addParent("admin", "vip");
        s.updatePlayer(ALICE, "Alice", p -> p.groups.add(new PermissionPlayer.Membership("vip", 0)));
        changes.clear();
        s.deleteGroup("vip");
        assertThat(changes).containsExactly("-player." + ALICE, "+group.admin", "-group.vip");
        assertThat(s.group("admin").inherits).isEmpty();
        assertThatThrownBy(() -> s.group("vip")).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void inheritanceLoopsAreRefused() throws Exception {
        PermissionStore s = open();
        for (String g : List.of("a", "b", "c")) {
            s.updateGroup(g, x -> { });
        }
        s.addParent("a", "b");
        s.addParent("b", "c");
        assertThatThrownBy(() -> s.addParent("c", "a")).hasMessageContaining("boucle");
        assertThatThrownBy(() -> s.addParent("a", "a")).hasMessageContaining("boucle");
    }

    @Test
    void entriesAreReplacedPerTaskAndExpiredOnesPurged() throws Exception {
        PermissionStore s = open();
        s.updateGroup("a", g -> {
            PermissionStore.set(g.permissions, new PermissionEntry("fly", true, null, 2_000));
            PermissionStore.set(g.permissions, new PermissionEntry("fly", true, "lobby", 0));
            PermissionStore.set(g.permissions, new PermissionEntry("fly", false, "lobby", 0));
        });
        assertThat(s.group("a").permissions).hasSize(2);
        now = 2_000;
        s.updateGroup("a", g -> { });
        assertThat(s.group("a").permissions).singleElement().satisfies(e -> {
            assertThat(e.task).isEqualTo("lobby");
            assertThat(e.value).isFalse();
        });
    }

    @Test
    void inputIsValidated() throws Exception {
        PermissionStore s = open();
        for (String bad : new String[] {"", "../x", "a b", "a.b", null}) {
            assertThatThrownBy(() -> PermissionStore.groupName(bad)).isInstanceOf(IllegalArgumentException.class);
        }
        for (String bad : new String[] {"", "a..b", "a.*.b", "a*", ".a", null}) {
            assertThatThrownBy(() -> PermissionStore.permission(bad)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(PermissionStore.permission("Minecraft.Command.*")).isEqualTo("minecraft.command.*");
        assertThat(s.expiry("30d")).isEqualTo(now + 30L * 86_400_000);
        assertThat(s.expiry("")).isZero();
        assertThatThrownBy(() -> s.expiry("30")).isInstanceOf(IllegalArgumentException.class);
    }
}
