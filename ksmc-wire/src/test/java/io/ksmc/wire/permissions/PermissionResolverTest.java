package io.ksmc.wire.permissions;

import static org.assertj.core.api.Assertions.assertThat;

import io.ksmc.wire.Wire;
import org.junit.jupiter.api.Test;

class PermissionResolverTest {
    private static final String ALICE = "11111111-1111-1111-1111-111111111111";
    private static final String BOB = "22222222-2222-2222-2222-222222222222";

    private long now = 1_000;
    private final PermissionResolver lobby = new PermissionResolver("lobby", () -> now);

    private PermissionGroup group(String name, int priority, PermissionEntry... entries) {
        PermissionGroup g = new PermissionGroup();
        g.name = name;
        g.priority = priority;
        g.permissions.addAll(java.util.Arrays.asList(entries));
        return g;
    }

    private static PermissionEntry allow(String p) {
        return new PermissionEntry(p, true, null, 0);
    }

    private static PermissionEntry deny(String p) {
        return new PermissionEntry(p, false, null, 0);
    }

    private void put(PermissionGroup g) {
        lobby.apply("group." + g.name, Wire.toJson(g));
    }

    private PermissionPlayer alice(PermissionPlayer.Membership... groups) {
        PermissionPlayer p = new PermissionPlayer();
        p.groups.addAll(java.util.Arrays.asList(groups));
        return p;
    }

    private void put(PermissionPlayer p) {
        lobby.apply("player." + ALICE, Wire.toJson(p));
    }

    private Boolean check(String permission) {
        PermissionResolver.Decision d = lobby.check(ALICE, permission);
        return d == null ? null : d.value;
    }

    @Test
    void nothingKnownLeavesThePlatformDecide() {
        assertThat(lobby.isEmpty()).isTrue();
        assertThat(check("a.b")).isNull();
        assertThat(lobby.prefix(ALICE)).isEmpty();
    }

    @Test
    void mostPreciseEntryWinsInAGroup() {
        put(group("mod", 10, allow("essentials.*"), deny("essentials.ban"), deny("essentials.god.*")));
        put(alice(new PermissionPlayer.Membership("mod", 0)));
        assertThat(check("Essentials.Kick")).isTrue();
        assertThat(check("essentials.ban")).isFalse();
        assertThat(check("essentials.god.others")).isFalse();
        assertThat(check("worldedit.wand")).isNull();
        assertThat(lobby.check(BOB, "essentials.kick")).isNull();
    }

    @Test
    void playerThenHighestPriorityGroupDecides() {
        put(group("admin", 100, allow("*")));
        put(group("default", 0, deny("fly"), allow("spawn")));
        PermissionPlayer p = alice(new PermissionPlayer.Membership("admin", 0), new PermissionPlayer.Membership("default", 0));
        put(p);
        assertThat(check("fly")).isTrue();
        assertThat(lobby.check(ALICE, "fly").group).isEqualTo("admin");
        p.permissions.add(deny("fly"));
        put(p);
        assertThat(check("fly")).isFalse();
        assertThat(lobby.check(ALICE, "fly").group).isNull();
    }

    @Test
    void defaultGroupAndInheritanceIncludingLoops() {
        PermissionGroup base = group("base", 0, allow("spawn"));
        base.isDefault = true;
        base.prefix = "&7";
        PermissionGroup vip = group("vip", 10, allow("fly"));
        vip.inherits.add("perks");
        PermissionGroup perks = group("perks", 5, allow("hat"));
        perks.inherits.add("vip");
        perks.prefix = "&6";
        put(base);
        put(vip);
        put(perks);
        put(alice(new PermissionPlayer.Membership("vip", 0)));
        assertThat(check("hat")).isTrue();
        assertThat(check("spawn")).isTrue();
        assertThat(lobby.prefix(ALICE)).isEqualTo("&6");
        assertThat(lobby.check(BOB, "spawn").value).isTrue();
        assertThat(lobby.check(BOB, "fly")).isNull();
        assertThat(lobby.prefix(BOB)).isEqualTo("&7");
    }

    @Test
    void membershipsAndEntriesExpireWithoutAnyMessage() {
        put(group("vip", 10, allow("fly")));
        PermissionPlayer p = alice(new PermissionPlayer.Membership("vip", 2_000));
        p.permissions.add(new PermissionEntry("hat", true, null, 3_000));
        put(p);
        assertThat(check("fly")).isTrue();
        now = 2_000;
        assertThat(check("fly")).isNull();
        assertThat(check("hat")).isTrue();
        now = 3_000;
        assertThat(check("hat")).isNull();
    }

    @Test
    void taskScopeBeatsGlobalAndDenyBeatsAllowWhateverTheOrder() {
        put(group("a", 1, new PermissionEntry("build", true, "lobby", 0), deny("build"),
                new PermissionEntry("pvp", true, "bedwars", 0), allow("chat"), deny("chat")));
        put(group("b", 1, deny("warp"), new PermissionEntry("warp", true, "lobby", 0), deny("nick"), allow("nick")));
        put(alice(new PermissionPlayer.Membership("a", 0), new PermissionPlayer.Membership("b", 0)));
        assertThat(check("build")).isTrue();
        assertThat(check("warp")).isTrue();
        assertThat(check("pvp")).isNull();
        assertThat(check("chat")).isFalse();
        assertThat(check("nick")).isFalse();
    }

    @Test
    void changesAndRemovalsApplyAtOnce() {
        put(group("vip", 10, allow("fly")));
        put(alice(new PermissionPlayer.Membership("vip", 0)));
        assertThat(check("fly")).isTrue();
        lobby.apply("player." + ALICE, null);
        assertThat(check("fly")).isNull();
        lobby.apply("group.vip", null);
        assertThat(lobby.isEmpty()).isTrue();
    }
}
