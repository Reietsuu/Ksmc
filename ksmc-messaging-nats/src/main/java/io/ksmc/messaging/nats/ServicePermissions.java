package io.ksmc.messaging.nats;

import io.ksmc.wire.bridge.BridgeSubjects;
import io.ksmc.wire.messaging.Identity;
import io.ksmc.wire.permissions.PermissionResolver;
import io.ksmc.wire.party.Party;
import io.ksmc.wire.queue.QueueSettings;
import io.ksmc.wire.tablist.TablistSettings;
import io.ksmc.wire.sanctions.SanctionList;
import io.ksmc.wire.signs.SignBoard;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Sujets NATS accordés à un service : tout ce qui n'est pas listé est refusé. Un service n'écrit que son propre
 * rapport ; seuls les proxies écrivent le registre des joueurs et les annonces.
 */
public final class ServicePermissions {
    /** Bucket ouvert en écriture aux plugins. */
    public static final String SHARED_BUCKET = "shared";

    public final List<String> publish;
    public final List<String> subscribe;

    private ServicePermissions(List<String> publish, List<String> subscribe) {
        this.publish = Collections.unmodifiableList(publish);
        this.subscribe = Collections.unmodifiableList(subscribe);
    }

    /** Préfixe des réponses d'un service : propre à chacun, pour qu'aucun ne lise les réponses d'un autre. */
    public static String inboxPrefix(String service) {
        return "_INBOX.svc." + Subjects.token(service, "service") + ".";
    }

    /** @throws IllegalArgumentException si un nom ne peut pas figurer dans un sujet */
    public static ServicePermissions of(Identity id) {
        String ns = Subjects.token(id.namespace, "namespace");
        String service = Subjects.token(id.sender.name, "service");
        boolean proxy = "proxy".equals(id.environment);

        List<String> pub = new ArrayList<String>();
        pub.add(BridgeSubjects.report(ns, service));
        pub.add("ksmc." + ns + ".ch.>");
        pub.add(BridgeSubjects.moduleRequest(ns, "*", service));
        pub.add(BridgeSubjects.playerRpc(ns, "*"));
        pub.add("$KV." + Subjects.bucket(ns, SHARED_BUCKET) + ".>");
        if (proxy) {
            pub.add(BridgeSubjects.playerEvent(ns, service, "*"));
            pub.add(BridgeSubjects.broadcast(ns));
            pub.add("$KV." + Subjects.bucket(ns, BridgeSubjects.PLAYERS_BUCKET) + ".>");
        }
        pub.add("$JS.API.INFO");
        readStream(pub, Subjects.eventStream(ns));
        for (String bucket : new String[] {SHARED_BUCKET, BridgeSubjects.SERVICES_BUCKET, BridgeSubjects.PLAYERS_BUCKET,
                PermissionResolver.BUCKET, SignBoard.BUCKET, SanctionList.BUCKET,
                QueueSettings.BUCKET, TablistSettings.BUCKET, Party.BUCKET}) {
            readStream(pub, "KV_" + Subjects.bucket(ns, bucket));
        }

        List<String> sub = new ArrayList<String>();
        sub.add(inboxPrefix(service) + ">");
        sub.add(Subjects.command(ns, service));
        sub.add(BridgeSubjects.report(ns, service));
        sub.add(BridgeSubjects.playerRpc(ns, service));
        for (String inbox : Subjects.channelInbox(id, "any")) {
            sub.add(inbox.replace(".ch.any.", ".ch.*."));
        }
        if (proxy) {
            sub.add(BridgeSubjects.broadcast(ns));
        }
        return new ServicePermissions(pub, sub);
    }

    private static void readStream(List<String> pub, String stream) {
        pub.add("$JS.API.STREAM.INFO." + stream);
        pub.add("$JS.API.STREAM.MSG.GET." + stream);
        pub.add("$JS.API.DIRECT.GET." + stream);
        pub.add("$JS.API.DIRECT.GET." + stream + ".>");
        pub.add("$JS.API.CONSUMER.CREATE." + stream);
        pub.add("$JS.API.CONSUMER.CREATE." + stream + ".>");
        pub.add("$JS.API.CONSUMER.INFO." + stream + ".*");
        pub.add("$JS.API.CONSUMER.DELETE." + stream + ".*");
        pub.add("$JS.FC." + stream + ".>");
    }
}
