package io.ksmc.messaging.nats;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import org.junit.jupiter.api.Test;

class SignaturesTest {
    static KeyPair pair() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }

    @Test
    void anEventIsAcceptedOnceAndOnlyJustAfterItsSignature() throws Exception {
        KeyPair keys = pair();
        Signatures s = new Signatures(keys.getPrivate(), keys.getPublic());
        long at = 1_000_000_000L;
        String header = s.signEvent("service.ready", "{}", at);
        assertThat(s.new EventVerifier().reject("service.ready", header, "{}", "id", at + 50)).isNull();
        // relu plus tard par un autre abonné : seule compte l'arrivée dans le stream
        Signatures.EventVerifier v = s.new EventVerifier();
        assertThat(v.reject("service.ready", header, "{}", "id", at + 50)).isNull();
        assertThat(v.reject("service.ready", header, "{}", "id", at + 60_000)).isEqualTo("replayed");
        assertThat(v.reject("service.ready", header, "{}", "id", at + 600_000)).contains("replay");
        assertThat(v.reject("service.deleted", header, "{}", "id", at)).isEqualTo("unsigned or forged");
        assertThat(v.reject("service.ready", header, "{\"a\":1}", "id", at)).isEqualTo("unsigned or forged");
        assertThat(v.reject("service.ready", null, "{}", "id", at)).isEqualTo("unsigned or forged");
        assertThat(new Signatures(null, pair().getPublic()).new EventVerifier()
                .reject("service.ready", header, "{}", "id", at)).isEqualTo("unsigned or forged");
    }
}
