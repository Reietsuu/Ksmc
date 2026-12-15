package io.ksmc.module.permissions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.ksmc.wire.permissions.PermissionGroup;
import io.ksmc.wire.permissions.PermissionPlayer;
import io.ksmc.wire.permissions.PermissionResolver;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Format : {@code Exporter} et {@code NodeJsonSerializer} de LuckPerms 5. */
class LuckPermsImportTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final UUID ALICE = new UUID(0, 1);
    private static final String EXPORT = """
            {"metadata": {"generatedBy": "Console"},
             "groups": {
               "admin": {"nodes": [{"type": "weight", "key": "weight.100", "value": true},
                 {"type": "inheritance", "key": "group.vip", "value": true}, {"type": "permission", "key": "*", "value": true}]},
               "vip": {"nodes": [{"type": "weight", "key": "weight.10", "value": true},
                 {"type": "inheritance", "key": "group.default", "value": true},
                 {"type": "prefix", "key": "prefix.5.&7[old]", "value": true},
                 {"type": "prefix", "key": "prefix.10.&a[V\\\\.I\\\\.P] ", "value": true},
                 {"type": "permission", "key": "Essentials.Fly", "value": true},
                 {"type": "permission", "key": "essentials.nick", "value": true, "context": {"server": ["lobby", "bedwars"]}},
                 {"type": "permission", "key": "essentials.ban", "value": false},
                 {"type": "permission", "key": "essentials.god", "value": true, "context": {"world": "nether"}},
                 {"type": "permission", "key": "old.perm", "value": true, "expiry": 1700000000},
                 {"type": "permission", "key": "temp.perm", "value": true, "expiry": 1900000000},
                 {"type": "regex_permission", "key": "r=essentials\\\\.(a|b)", "value": true},
                 {"type": "meta", "key": "meta.homes.5", "value": true}]},
               "default": {"nodes": [{"type": "weight", "key": "weight.20", "value": true}]},
               "bad name": {"nodes": []}},
             "tracks": {"staff": {"groups": ["vip", "admin"]}},
             "users": {
               "00000000-0000-0000-0000-000000000001": {"username": "Alice", "primaryGroup": "vip", "nodes": [
                 {"type": "inheritance", "key": "group.default", "value": true},
                 {"type": "inheritance", "key": "group.vip", "value": true, "expiry": 1900000000},
                 {"type": "inheritance", "key": "group.admin", "value": true, "context": {"server": "lobby"}},
                 {"type": "inheritance", "key": "group.ghost", "value": true},
                 {"type": "permission", "key": "fly.use", "value": true}]},
               "00000000-0000-0000-0000-000000000002": {"username": "Bob", "nodes": [
                 {"type": "inheritance", "key": "group.default", "value": true}]}}}
            """;

    @TempDir
    Path dir;
    private PermissionStore store;

    @BeforeEach
    void setUp() throws Exception {
        store = new PermissionStore(dir, () -> NOW, (k, v) -> { });
    }

    @Test
    void groupsAndPlayersAreImported() {
        LuckPermsImport.Report r = LuckPermsImport.run(store, EXPORT, NOW, false);

        assertThat(store.groups()).extracting(g -> g.name + " " + g.priority + " " + g.isDefault)
                .containsExactly("admin 100 false", "default 20 true", "vip 10 false");
        PermissionGroup vip = store.group("vip");
        assertThat(vip.prefix).isEqualTo("&a[V.I.P] ");
        assertThat(vip.inherits).containsExactly("default");
        assertThat(vip.permissions).extracting(p -> p.permission + " " + p.value + " " + p.task + " " + p.expiresAt).containsExactly(
                "essentials.fly true null 0", "essentials.nick true lobby 0", "essentials.nick true bedwars 0",
                "essentials.ban false null 0", "temp.perm true null 1900000000000");
        // Bob n'a que le groupe par défaut : rien à enregistrer.
        assertThat(store.players()).extracting(p -> p.name).containsExactly("Alice");
        PermissionPlayer alice = store.player(ALICE);
        assertThat(alice.groups).extracting(m -> m.group + " " + m.expiresAt).containsExactly("vip 1900000000000");
        assertThat(r.groups()).isEqualTo(3);
        assertThat(r.players()).isEqualTo(1);

        PermissionResolver resolver = new PermissionResolver("lobby", () -> NOW);
        store.entries().forEach(resolver::apply);
        assertThat(resolver.check(ALICE.toString(), "essentials.nick").value).isTrue();
        assertThat(resolver.check(ALICE.toString(), "essentials.god")).isNull();
    }

    @Test
    void whatHasNoEquivalentIsReportedNotWidened() {
        LuckPermsImport.Report r = LuckPermsImport.run(store, EXPORT, NOW, true);

        assertThat(r.ignored()).extracting(i -> String.join(" | ", i.examples())).containsExactlyInAnyOrder("bad name",
                "groupe vip : essentials.god", "groupe vip : r=essentials\\.(a|b)", "groupe vip : meta.homes.5",
                "joueur Alice : admin", "joueur Alice : ghost", "staff");
        assertThat(r.warnings()).anyMatch(w -> w.contains("default") && w.contains("vip") && w.contains("priorité"))
                .anyMatch(w -> w.contains("« lobby »"));
        assertThat(store.entries()).as("aperçu : rien n'est écrit").isEmpty();
    }

    @Test
    void importMergesAndCanBeRepeated() {
        store.updateGroup("vip", g -> PermissionStore.set(g.permissions, new io.ksmc.wire.permissions.PermissionEntry("mine", true, null, 0)));
        LuckPermsImport.run(store, EXPORT, NOW, false);
        var once = new java.util.TreeMap<>(store.entries());
        assertThat(store.group("vip").permissions).extracting(p -> p.permission).contains("mine", "essentials.fly");
        LuckPermsImport.run(store, EXPORT, NOW, false);
        assertThat(store.entries()).isEqualTo(once);
    }

    @Test
    void aBrokenFileChangesNothing() {
        for (String bad : new String[] {"", "[]", "{}", "pas du json", "{\"groups\":{\"a\":{\"nodes\":[{}]}}}", "{\"users\":3}"}) {
            assertThatThrownBy(() -> LuckPermsImport.run(store, bad, NOW, false)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(store.entries()).isEmpty();
    }

    @Test
    void aLoopIsReported() {
        LuckPermsImport.Report r = LuckPermsImport.run(store, """
                {"groups": {"a": {"nodes": [{"key": "group.b", "value": true}]}, "b": {"nodes": [{"key": "group.a", "value": true}]}}}""", NOW, false);
        assertThat(r.ignored()).extracting(LuckPermsImport.Ignored::reason).containsExactly("héritage en boucle");
    }

    @Test
    void aLargeNetworkIsImportedQuickly() {
        StringBuilder users = new StringBuilder();
        for (int i = 1; i <= 5000; i++) {
            users.append(i == 1 ? "" : ",").append("\"").append(new UUID(1, i)).append("\":{\"username\":\"p").append(i)
                    .append("\",\"nodes\":[{\"key\":\"group.vip\",\"value\":true}]}");
        }
        LuckPermsImport.run(store, "{\"groups\":{\"vip\":{\"nodes\":[]}},\"users\":{" + users + "}}", NOW, false);
        assertThat(store.players()).hasSize(5000);
    }
}
