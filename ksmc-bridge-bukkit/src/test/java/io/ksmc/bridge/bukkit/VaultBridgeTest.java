package io.ksmc.bridge.bukkit;

import static org.assertj.core.api.Assertions.assertThat;

import io.ksmc.wire.permissions.PermissionResolver;
import java.lang.reflect.Proxy;
import java.util.UUID;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.Test;

class VaultBridgeTest {
    static final UUID ANA = UUID.fromString("11111111-1111-1111-1111-111111111111");
    static final UUID VISITOR = UUID.fromString("22222222-2222-2222-2222-222222222222");

    /** Joueur hors ligne : le cas où Vault ne peut rien demander au serveur. */
    private static OfflinePlayer player(UUID uuid) {
        return (OfflinePlayer) Proxy.newProxyInstance(OfflinePlayer.class.getClassLoader(), new Class<?>[] {OfflinePlayer.class},
                (p, m, a) -> m.getName().equals("getUniqueId") ? uuid : null);
    }

    @Test
    void pluginsSeeNetworkGroupsThroughVault() {
        PermissionResolver r = new PermissionResolver("lobby", System::currentTimeMillis);
        r.apply("group.joueur", "{\"isDefault\":true,\"prefix\":\"&7\",\"permissions\":[{\"permission\":\"jeu.*\",\"value\":true}]}");
        r.apply("group.admin", "{\"priority\":10,\"prefix\":\"&c[Admin] \",\"suffix\":\" *\",\"permissions\":[{\"permission\":\"admin.ban\",\"value\":true}]}");
        r.apply("player." + ANA, "{\"groups\":[{\"group\":\"admin\"}]}");
        VaultBridge.Groups groups = new VaultBridge.Groups(null, r);
        assertThat(groups.getGroups()).containsExactly("admin", "joueur");
        assertThat(groups.getPrimaryGroup("world", player(ANA))).isEqualTo("admin");
        assertThat(groups.getPlayerGroups("world", player(ANA))).containsExactly("admin", "joueur");
        assertThat(groups.getPlayerGroups("world", player(VISITOR))).containsExactly("joueur");
        assertThat(groups.playerInGroup("world", player(ANA), "Admin")).isTrue();
        assertThat(groups.playerHas("world", player(ANA), "admin.ban")).isTrue();
        assertThat(groups.playerHas("world", player(VISITOR), "admin.ban")).isFalse();
        assertThat(groups.groupHas("world", "joueur", "jeu.saut")).isTrue();
        assertThat(groups.groupHas("world", "joueur", "admin.ban")).isFalse();
        assertThat(groups.groupHas("world", "inconnu", "jeu.saut")).isFalse();
        assertThat(groups.playerAddGroup("world", player(ANA), "joueur")).as("lecture seule").isFalse();

        VaultBridge.Names names = new VaultBridge.Names(groups, r);
        assertThat(names.getPlayerPrefix("world", player(ANA))).isEqualTo("&c[Admin] ");
        assertThat(names.getPlayerSuffix("world", player(ANA))).isEqualTo(" *");
        assertThat(names.getPlayerPrefix("world", player(VISITOR))).isEqualTo("&7");
        assertThat(names.getGroupPrefix("world", "ADMIN")).isEqualTo("&c[Admin] ");
        assertThat(names.getGroupSuffix("world", "joueur")).isEmpty();
        assertThat(names.getPlayerInfoInteger("world", player(ANA), "homes", 3)).isEqualTo(3);
    }
}
