package io.ksmc.wire.signs;

import static org.assertj.core.api.Assertions.assertThat;

import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.ServiceInfo;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class SignBoardTest {
    private final SignBoard board = new SignBoard("lobby", "lobby-1");
    private final List<ServiceInfo> services = new ArrayList<>();

    private void sign(int x, String target) {
        SignInfo s = new SignInfo("lobby", "world", x, 64, 0, target);
        s.createdAt = x;
        board.apply(SignBoard.SIGN_KEY + s.id, Wire.toJson(s));
    }

    private ServiceInfo service(String name, int online, int max) {
        ServiceInfo s = new ServiceInfo();
        s.name = name;
        s.task = name.substring(0, name.lastIndexOf('-'));
        s.environment = "server";
        s.phase = "Running";
        s.host = "10.0.0.1";
        s.onlinePlayers = online;
        s.maxPlayers = max;
        services.add(s);
        return s;
    }

    /** Service affiché par chaque panneau, dans l'ordre de leur position. */
    private List<String> shown() {
        List<SignBoard.View> views = new ArrayList<>(board.update(services));
        views.sort((a, b) -> Integer.compare(a.sign.x, b.sign.x));
        List<String> out = new ArrayList<>();
        for (SignBoard.View v : views) {
            out.add(v.service == null ? v.situation : v.service.name);
        }
        return out;
    }

    @Test
    void servicesAreSpreadInNumericOrderAndKept() {
        sign(1, "bw");
        sign(2, "bw");
        sign(3, "bw");
        service("bw-10", 0, 8);
        ServiceInfo two = service("bw-2", 0, 8);
        assertThat(shown()).containsExactly("bw-2", "bw-10", "searching");
        service("bw-1", 0, 8);
        assertThat(shown()).containsExactly("bw-2", "bw-10", "bw-1");
        services.remove(two);
        assertThat(shown()).containsExactly("searching", "bw-10", "bw-1");
    }

    @Test
    void hiddenPreparedOwnAndProxyServicesAreNeverShown() {
        sign(1, "bw");
        sign(2, "lobby");
        service("bw-1", 0, 8).state = "INGAME";
        service("bw-2", 0, 8).prepared = true;
        service("bw-3", 0, 8).environment = "proxy";
        service("lobby-1", 0, 8);
        assertThat(shown()).containsExactly("searching", "searching");
        board.apply(SignBoard.SETTINGS_KEY, "{\"hiddenStates\":[]}");
        assertThat(shown()).containsExactly("bw-1", "searching");
    }

    @Test
    void joinableServicesComeFirst() {
        sign(1, "bw");
        service("bw-1", 8, 8);
        service("bw-2", 0, 8).maintenance = true;
        service("bw-3", 0, 8).phase = "Starting";
        service("bw-4", 1, 8);
        assertThat(shown()).containsExactly("bw-4");
    }

    @Test
    void textsFollowTheSituationAndSettings() {
        sign(1, "bw");
        ServiceInfo s = service("bw-1", 3, 8);
        s.state = "LOBBY";
        assertThat(board.update(services).get(0).lines).containsExactly("&1bw-1", "&2&lOuvert", "&03/8", "&8LOBBY");
        s.onlinePlayers = 8;
        assertThat(board.update(services).get(0).situation).isEqualTo("full");
        board.apply(SignBoard.SETTINGS_KEY, "{\"layouts\":{\"full\":[\"{task} {name}\"]}}");
        assertThat(board.update(services).get(0).lines).containsExactly("bw bw-1", "", "", "");
        assertThat(board.update(services).get(0).color).isNull();
        board.apply(SignBoard.SETTINGS_KEY, "{\"blocks\":{\"full\":\"orange\"}}");
        assertThat(board.update(services).get(0).color).isEqualTo("orange");
        services.clear();
        assertThat(board.update(services).get(0).lines.get(0)).isEqualTo("&1bw");
    }

    @Test
    void onlyTheSignsOfThisTaskAreKept() {
        SignInfo other = new SignInfo("hub", "world", 1, 2, 3, "bw");
        board.apply(SignBoard.SIGN_KEY + other.id, Wire.toJson(other));
        assertThat(board.isEmpty()).isTrue();
        sign(1, "bw");
        assertThat(board.isEmpty()).isFalse();
        board.apply(SignBoard.SIGN_KEY + SignInfo.id("lobby", "world", 1, 64, 0), null);
        assertThat(board.isEmpty()).isTrue();
        assertThat(Arrays.asList(SignInfo.id("a", "b c", -1, 2, 3))).allMatch(id -> id.matches("[0-9a-f]{12}"));
    }

    @Test
    void npcsLeadToTheFullestServiceWithRoom() {
        NpcInfo n = new NpcInfo();
        n.task = "lobby";
        n.world = "world";
        n.target = "bw";
        board.apply(SignBoard.NPC_KEY + "a", Wire.toJson(n));
        n.task = "hub";
        board.apply(SignBoard.NPC_KEY + "b", Wire.toJson(n));
        assertThat(board.npcs(services)).singleElement().satisfies(v -> {
            assertThat(v.destination.service).isNull();
            assertThat(v.destination.situation).isEqualTo("searching");
        });
        service("bw-1", 8, 8);
        assertThat(board.npcs(services).get(0).destination.situation).as("tout est plein").isEqualTo("full");
        service("bw-2", 1, 8);
        service("bw-3", 5, 8);
        service("bw-4", 0, 8);
        SignBoard.NpcView v = board.npcs(services).get(0);
        assertThat(v.destination.service.name).isEqualTo("bw-3");
        assertThat(v.text).isEqualTo("&a&lbw &7(14 joueurs)");
        board.apply(SignBoard.NPC_KEY + "a", null);
        assertThat(board.npcs(services)).isEmpty();
    }
}
