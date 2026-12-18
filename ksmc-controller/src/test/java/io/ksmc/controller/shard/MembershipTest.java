package io.ksmc.controller.shard;

import static org.assertj.core.api.Assertions.assertThat;

import io.ksmc.controller.shard.Membership.Member;
import io.ksmc.controller.shard.Membership.Timing;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MembershipTest {
    static final Instant NOW = Instant.parse("2026-12-18T10:00:00Z");
    static final Timing T = Timing.DEFAULT;

    static Member member(String id, int ageSeconds) {
        return new Member(id, NOW.minusSeconds(ageSeconds), NOW.minusSeconds(1), false);
    }

    @Test
    void spreadsKeysEvenlyAndEveryReplicaAgrees() {
        List<Member> members = List.of(member("ctl-a", 60), member("ctl-b", 60), member("ctl-c", 60));
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < 3000; i++) {
            String owner = Membership.owner(members, "CloudService/lobby-" + i, NOW, T).orElseThrow();
            assertThat(Membership.owner(List.of(members.get(2), members.get(0), members.get(1)), "CloudService/lobby-" + i, NOW, T))
                    .contains(owner);
            counts.merge(owner, 1, Integer::sum);
        }
        assertThat(counts).hasSize(3);
        assertThat(counts.values()).allMatch(c -> c > 850 && c < 1150);
    }

    @Test
    void aMemberThatLeavesOnlyGivesAwayItsOwnShare() {
        List<Member> three = List.of(member("ctl-a", 60), member("ctl-b", 60), member("ctl-c", 60));
        List<Member> two = List.of(member("ctl-a", 60), member("ctl-b", 60));
        for (int i = 0; i < 500; i++) {
            String key = "ServiceTask/task-" + i;
            String before = Membership.owner(three, key, NOW, T).orElseThrow();
            if (!before.equals("ctl-c")) {
                assertThat(Membership.owner(two, key, NOW, T)).contains(before);
            }
        }
    }

    @Test
    void newMembersWaitAndExpiredMembersLoseTheirShare() {
        Member young = member("ctl-new", 3);
        Member old = member("ctl-old", 60);
        Member expired = new Member("ctl-dead", NOW.minusSeconds(600), NOW.minusSeconds(20), false);
        for (int i = 0; i < 200; i++) {
            assertThat(Membership.owner(List.of(young, old, expired), "CloudService/s-" + i, NOW, T)).contains("ctl-old");
        }
        // seul membre vivant, même jeune : il prend tout (démarrage)
        assertThat(Membership.owner(List.of(young, expired), "CloudService/x", NOW, T)).contains("ctl-new");
        assertThat(Membership.owner(List.of(expired), "CloudService/x", NOW, T)).isEmpty();
    }

    @Test
    void anExclusiveMemberTakesEverything() {
        Member coordinator = new Member("ctl-coord", NOW.minusSeconds(60), NOW.minusSeconds(1), true);
        for (int i = 0; i < 200; i++) {
            assertThat(Membership.owner(List.of(member("ctl-w1", 60), coordinator, member("ctl-w2", 60)), "CloudService/s-" + i, NOW, T))
                    .contains("ctl-coord");
        }
    }
}
