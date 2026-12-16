package io.ksmc.module.party;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.ksmc.wire.party.Party;
import io.ksmc.wire.party.PartyRequest;
import io.ksmc.wire.party.PartyRequest.Action;
import io.ksmc.wire.party.PartyRequest.Reply;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class PartyBookTest {
    final AtomicLong now = new AtomicLong(1_000_000);
    final List<String> changes = new ArrayList<>();
    final PartyBook book = new PartyBook(List.of(), now::get,
            name -> name.equals("Absent") ? null : new PartyBook.Player("id-" + name, name), changes::add);

    private Reply send(String player, Action action, String target) {
        PartyRequest q = new PartyRequest();
        q.action = action;
        q.uuid = "id-" + player;
        q.name = player;
        q.target = target;
        return book.handle(q);
    }

    private void refused(String player, Action action, String target, String why) {
        assertThatThrownBy(() -> send(player, action, target)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining(why);
    }

    private void party(String leader, String... members) {
        for (String m : members) {
            send(leader, Action.INVITE, m);
            send(m, Action.ACCEPT, leader);
        }
    }

    @Test
    void inviteAcceptAndLeave() {
        assertThat(send("Ana", Action.INVITE, "Bob").notify.get("id-Bob")).contains("/party accept Ana");
        assertThat(book.all()).as("une invitation ne crée pas de groupe").isEmpty();
        refused("Ana", Action.INVITE, "Bob", "déjà ton invitation");
        assertThat(send("Bob", Action.ACCEPT, null).notify).containsOnlyKeys("id-Ana");
        party("Ana", "Cid");
        assertThat(book.all().get(0).members.values()).containsExactly("Ana", "Bob", "Cid");
        refused("Bob", Action.INVITE, "Dan", "chef");
        refused("Dan", Action.INVITE, "Cid", "déjà dans un groupe");

        Reply left = send("Ana", Action.LEAVE, null); // le plus ancien membre prend la suite
        assertThat(left.notify.get("id-Bob")).contains("Ana a quitté").contains("Bob est maintenant le chef");
        assertThat(book.all().get(0).leader).isEqualTo("id-Bob");
        assertThat(changes).endsWith("id-Bob", "id-Ana");
        assertThat(send("Bob", Action.KICK, "cid").notify).containsKeys("id-Cid");
        assertThat(book.all()).as("un joueur seul n'est plus un groupe").isEmpty();
    }

    @Test
    void refusesWhatMakesNoSense() {
        refused("Ana", Action.INVITE, "Absent", "pas en ligne");
        refused("Ana", Action.INVITE, "Ana", "toi-même");
        refused("Ana", Action.INVITE, null, "Quel joueur");
        refused("Ana", Action.LEAVE, null, "aucun groupe");
        refused("Bob", Action.ACCEPT, null, "Aucune invitation");
        send("Ana", Action.INVITE, "Bob");
        now.addAndGet(PartyBook.INVITE_MS + 1);
        refused("Bob", Action.ACCEPT, "Ana", "Aucune invitation");
        book.maxSize(2);
        party("Ana", "Bob");
        refused("Ana", Action.INVITE, "Cid", "complet");
        refused("Bob", Action.KICK, "Ana", "chef");
        refused("Ana", Action.KICK, "Ana", "autre membre");
    }

    @Test
    void invitationOfSomeoneWhoJoinedAnotherPartyIsVoid() {
        send("Ana", Action.INVITE, "Bob");
        party("Cid", "Ana");
        refused("Bob", Action.ACCEPT, "Ana", "plus disponible");
    }

    @Test
    void playersOfflineTooLongLeaveAndPartiesSurviveRestarts() {
        party("Ana", "Bob", "Cid");
        book.prune(Set.of("id-Bob", "id-Cid")::contains, 1000);
        now.addAndGet(500);
        book.prune(Set.of("id-Ana", "id-Bob", "id-Cid")::contains, 1000); // revenue à temps
        now.addAndGet(600);
        book.prune(Set.of("id-Bob", "id-Cid")::contains, 1000);
        assertThat(book.all().get(0).members).hasSize(3);
        PartyBook restarted = new PartyBook(book.all(), now::get, name -> null, changes::add);
        restarted.prune(Set.of("id-Bob", "id-Cid")::contains, 1000);
        now.addAndGet(1000);
        restarted.prune(Set.of("id-Bob", "id-Cid")::contains, 1000);
        Party p = restarted.all().get(0);
        assertThat(p.leader).isEqualTo("id-Bob");
        assertThat(p.members.values()).containsExactly("Bob", "Cid");
        now.addAndGet(5000);
        restarted.prune(uuid -> false, 0);
        assertThat(restarted.all()).isEmpty();
    }
}
