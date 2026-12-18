package io.ksmc.controller.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GatewayShieldTest {

    static boolean allows(GatewayShield shield, String ip) throws Exception {
        return shield.allows(InetAddress.getByName(ip));
    }

    @Test
    void tcpshieldIsKnownWithoutReachingItsList() throws Exception {
        GatewayShield shield = new GatewayShield("tcpshield", List.of());

        assertThat(allows(shield, "198.178.119.64")).isTrue();   // sonde TCPShield vue en production
        assertThat(allows(shield, "104.234.6.127")).isTrue();
        assertThat(allows(shield, "104.234.6.128")).isFalse();    // hors du /25
        assertThat(allows(shield, "88.87.85.199")).isFalse();     // joueur ou scanner en direct
        assertThat(allows(shield, "::ffff:198.178.119.1")).isTrue();
    }

    @Test
    void ownRangesInIpv4AndIpv6() throws Exception {
        GatewayShield shield = new GatewayShield("", List.of("203.0.113.0/24", "2001:db8::/32", "192.0.2.7"));

        assertThat(allows(shield, "203.0.113.200")).isTrue();
        assertThat(allows(shield, "203.0.114.1")).isFalse();
        assertThat(allows(shield, "2001:db8:1::1")).isTrue();
        assertThat(allows(shield, "2001:db9::1")).isFalse();
        assertThat(allows(shield, "192.0.2.7")).isTrue();
        assertThat(allows(shield, "192.0.2.8")).isFalse();
    }

    @Test
    void aNewPublishedListReplacesTheOldOneButAnEmptyOneIsIgnored() throws Exception {
        GatewayShield shield = new GatewayShield("tcpshield", List.of());

        shield.update("# nouvelle liste\n198.51.100.0/24\npas-une-plage\n");
        assertThat(allows(shield, "198.51.100.9")).isTrue();
        assertThat(allows(shield, "198.178.119.64")).isFalse();

        assertThatThrownBy(() -> shield.update("\n# rien\n")).isInstanceOf(IllegalArgumentException.class);
        assertThat(allows(shield, "198.51.100.9")).isTrue();
    }

    @Test
    void rejectsNamesBadRangesAndUnknownProviders() {
        assertThatThrownBy(() -> new GatewayShield("", List.of("tcpshield.com/24"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GatewayShield("", List.of("10.0.0.0/33"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GatewayShield("", List.of("10.0.0.0/x"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GatewayShield("cloudflare", List.of())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void noShieldWithoutProviderOrRanges() {
        assertThat(GatewayShield.fromEnv(Map.of())).isNull();
        assertThat(GatewayShield.fromEnv(Map.of("KSMC_GATEWAY_SHIELD_PROVIDER", "", "KSMC_GATEWAY_SHIELD_CIDRS", ""))).isNull();
        assertThat(GatewayShield.fromEnv(Map.of("KSMC_GATEWAY_SHIELD_PROVIDER", "tcpshield"))).isNotNull();
    }
}
