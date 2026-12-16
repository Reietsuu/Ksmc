package io.ksmc.module.queue;

import static org.assertj.core.api.Assertions.assertThat;

import io.ksmc.wire.bridge.ServiceInfo;
import io.ksmc.wire.queue.QueueReply;
import io.ksmc.wire.queue.QueueRequest;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class QueueBoardTest {
    final AtomicLong now = new AtomicLong(100_000);
    final QueueBoard board = new QueueBoard(now::get);

    private static ServiceInfo service(String name, int online, int max) {
        ServiceInfo s = new ServiceInfo();
        s.name = name;
        s.task = name.replaceAll("-\\d+$", "");
        s.environment = "server";
        s.phase = "Running";
        s.host = "h";
        s.onlinePlayers = online;
        s.maxPlayers = max;
        return s;
    }

    /** @param players {@code nom:depuis} ; un {@code !} en tête : prioritaire */
    private static QueueRequest waiting(String... players) {
        QueueRequest q = new QueueRequest();
        for (String p : players) {
            QueueRequest.Waiting w = new QueueRequest.Waiting();
            w.priority = p.startsWith("!");
            w.uuid = p.replace("!", "").split(":")[0];
            w.since = Long.parseLong(p.split(":")[1]);
            w.task = "bw";
            q.waiting.add(w);
        }
        return q;
    }

    private void set(ServiceInfo s) {
        board.service(s.name, s);
    }

    @Test
    void oneOrderForAllProxiesAndNoSlotGivenTwice() {
        set(service("bw-1", 10, 10));
        board.update("p1", waiting("a:1", "d:4"));
        QueueReply p2 = board.update("p2", waiting("b:2", "!vip:9"));
        assertThat(p2.tickets.get("vip").position).isEqualTo(1);
        assertThat(p2.tickets.get("b").position).isEqualTo(3);
        assertThat(p2.tickets.get("b").size).isEqualTo(4);
        assertThat(p2.tickets).doesNotContainKey("a");

        // une place : pour le prioritaire, pas pour « a », même si son proxy demande en premier
        set(service("bw-1", 9, 10));
        assertThat(board.update("p1", waiting("a:1", "d:4")).tickets.get("a").service).isNull();
        assertThat(board.update("p2", waiting("b:2", "!vip:9")).tickets.get("vip").service).isEqualTo("bw-1");
        // arrivé, mais le compte du service est en retard : la place n'est pas redonnée
        assertThat(board.update("p2", waiting("b:2")).tickets.get("b").service).isNull();
        assertThat(board.update("p1", waiting("a:1", "d:4")).tickets.get("a").service).isNull();

        now.addAndGet(QueueBoard.GRANT_MS + 1);
        set(service("bw-1", 8, 10));
        QueueReply p1 = board.update("p1", waiting("a:1", "d:4"));
        assertThat(p1.tickets.get("a").service).isEqualTo("bw-1");
        assertThat(p1.tickets.get("d").service).as("p2 est muet depuis plus de 10 s").isEqualTo("bw-1");
    }

    @Test
    void closedServicesReceiveNobodyAndAlmostFullOnesAreFilledFirst() {
        ServiceInfo ingame = service("bw-1", 1, 10);
        ingame.state = "INGAME";
        set(ingame);
        ServiceInfo maintenance = service("bw-2", 1, 10);
        maintenance.maintenance = true;
        set(maintenance);
        assertThat(board.update("p1", waiting("a:1")).tickets.get("a").service).isNull();
        set(service("bw-3", 0, 10));
        set(service("bw-4", 9, 10));
        QueueReply r = board.update("p1", waiting("a:1", "b:2"));
        assertThat(r.tickets.get("a").service).isEqualTo("bw-4");
        assertThat(r.tickets.get("b").service).isEqualTo("bw-3");
    }

    @Test
    void aNewArbiterFindsTheSameOrderAndSilentProxiesAreForgotten() {
        set(service("bw-1", 10, 10));
        board.update("p1", waiting("b:2"));
        QueueBoard other = new QueueBoard(now::get);
        other.service("bw-1", service("bw-1", 10, 10));
        other.update("p2", waiting("a:1"));
        assertThat(other.update("p1", waiting("b:2")).tickets.get("b").position).isEqualTo(2);

        assertThat(board.waitingTasks()).containsExactly("bw");
        now.addAndGet(QueueBoard.PROXY_TIMEOUT_MS + 1);
        assertThat(board.waitingTasks()).isEmpty();
    }

    @Test
    void groupsGetTheirSeatsTogether() {
        set(service("bw-1", 8, 10));
        set(service("bw-2", 9, 10));
        QueueRequest q = waiting("chef:1", "seul:2");
        q.waiting.get(0).size = 3;
        QueueReply r = board.update("p1", q);
        assertThat(r.tickets.get("chef").service).as("pas trois places ensemble").isNull();
        assertThat(r.tickets.get("seul").service).as("une place ailleurs que sur le service gardé au groupe").isEqualTo("bw-2");

        set(service("bw-1", 7, 10));
        assertThat(board.update("p1", q).tickets.get("chef").service).isEqualTo("bw-1");
        // les membres arrivent après leur chef : leurs places restent prises
        assertThat(board.update("p2", waiting("autre:3")).tickets.get("autre").service).isNull();
    }

    @Test
    void groupLargerThanAnyServiceIsNotStuck() {
        set(service("bw-1", 0, 2));
        QueueRequest q = waiting("chef:1");
        q.waiting.get(0).size = 5;
        assertThat(board.update("p1", q).tickets.get("chef").service).isEqualTo("bw-1");
    }
}
