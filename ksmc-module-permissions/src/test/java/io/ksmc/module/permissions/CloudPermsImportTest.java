package io.ksmc.module.permissions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.ksmc.wire.Wire;
import io.ksmc.wire.permissions.PermissionGroup;
import io.ksmc.wire.permissions.PermissionPlayer;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Champs : {@code PermissionGroup} et {@code PermissionUser} de CloudNet 3.4.5 et 4.0.0-RC10. */
class CloudPermsImportTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final UUID ALICE = new UUID(0, 1);
    private static final String GROUPS = """
            {"groups": [
              {"name": "Admin", "potency": 100, "prefix": "&4Admin &8| &7", "color": "&c", "suffix": "&f", "display": "&4", "sortId": 10,
               "defaultGroup": false, "groups": ["VIP"], "properties": {}, "createdTime": 1,
               "permissions": [{"name": "*", "potency": 0, "timeOutMillis": 0}], "groupPermissions": {}},
              {"name": "VIP", "potency": 10, "prefix": "&6", "groups": ["Fantome"], "permissions": [
                 {"name": "Essentials.Fly", "potency": 1, "timeOutMillis": -1}, {"name": "essentials.ban", "potency": -1},
                 {"name": "old.perm", "timeOutMillis": 1700000000000}, {"name": "temp.perm", "timeOutMillis": 1900000000000},
                 {"name": "bad perm"}],
               "groupPermissions": {"Lobby": [{"name": "lobby.build", "potency": 1}], "nom invalide": [{"name": "a.b"}], "Vide": []}},
              {"name": "default", "potency": 0, "defaultGroup": true, "permissions": [{"name": "spawn.use"}]}]}
            """;
    private static final String USER = "{\"uniqueId\": \"" + ALICE + "\", \"name\": \"Alice\", \"hashedPassword\": \"secret\", \"groups\": ["
            + "{\"group\": \"VIP\", \"timeOutMillis\": 1900000000000}, {\"group\": \"Admin\", \"timeOutMillis\": 1700000000000},"
            + "{\"group\": \"default\", \"timeOutMillis\": 0}], \"permissions\": [{\"name\": \"fly.use\", \"potency\": 0}]}";

    @TempDir
    Path dir;
    private PermissionStore store;

    @BeforeEach
    void setUp() throws Exception {
        store = new PermissionStore(dir, () -> NOW, (k, v) -> { });
    }

    private PermissionImport.Report run(String text) {
        return CloudPermsImport.run(store, text, NOW, false);
    }

    @Test
    void groupsAreImported() {
        PermissionImport.Report r = run(GROUPS);
        assertThat(r.groups()).isEqualTo(3);
        PermissionGroup admin = store.group("admin");
        assertThat(admin.priority).isEqualTo(100);
        assertThat(admin.prefix).isEqualTo("&4Admin &8| &7");
        assertThat(admin.inherits).containsExactly("vip");
        assertThat(store.group("default").isDefault).isTrue();
        assertThat(admin.isDefault).isFalse();
        assertThat(store.group("vip").permissions).extracting(p -> p.permission + " " + p.value + " " + p.task + " " + p.expiresAt)
                .containsExactly("essentials.fly true null 0", "essentials.ban false null 0", "temp.perm true null 1900000000000",
                        "lobby.build true lobby 0");
        assertThat(r.ignored()).extracting(PermissionImport.Ignored::reason).anyMatch(x -> x.contains("couleur"))
                .anyMatch(x -> x.contains("groupe inconnu")).anyMatch(x -> x.contains("forme")).anyMatch(x -> x.contains("task"));
        assertThat(r.warnings()).anyMatch(w -> w.contains("Lobby")).anyMatch(w -> w.contains("interdictions"))
                .anyMatch(w -> w.contains("groupe par défaut"));
    }

    @Test
    void playersAreFoundWhateverTheShapeOfTheExport() {
        run(GROUPS);
        String column = Wire.toJson(USER); // document en texte dans une colonne
        for (String export : new String[] {USER + "\n" + USER, "[" + USER + "]", "[{\"Name\": \"x\", \"Document\": " + column + "}]",
                "[{\"type\": \"table\", \"data\": [{\"Document\": " + column + "}]}]"}) {
            store.updatePlayer(ALICE, null, p -> {
                p.groups.clear();
                p.permissions.clear();
            });
            assertThat(run(export).players()).as(export).isEqualTo(1);
            PermissionPlayer alice = store.player(ALICE);
            assertThat(alice.name).isEqualTo("Alice");
            assertThat(alice.groups).extracting(m -> m.group + " " + m.expiresAt).containsExactly("vip 1900000000000");
            assertThat(alice.permissions).extracting(p -> p.permission).containsExactly("fly.use");
        }
        assertThat(store.entries().values()).noneMatch(v -> v.contains("secret"));
    }

    @Test
    void previewWritesNothingAndOtherFilesAreRefused() {
        assertThat(CloudPermsImport.run(store, GROUPS, NOW, true).preview()).isTrue();
        assertThat(store.entries()).isEmpty();
        for (String bad : new String[] {"", "texte", "{}", "{\"groups\": 3}", "[1, 2]"}) {
            assertThatThrownBy(() -> run(bad)).as(bad).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("CloudNet");
        }
    }
}
