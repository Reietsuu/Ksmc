package io.ksmc.controller.task;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Adresses autorisées à joindre le répartiteur quand un anti-DDoS est devant lui ({@code expose.gateway.shield}) : plages
 * fixes de la task, plus la liste publiée par le fournisseur. La liste du fournisseur est intégrée (jamais vide au démarrage)
 * puis relue périodiquement ; une lecture ratée ou vide garde la précédente.
 */
public final class GatewayShield {
    private static final Logger LOG = LoggerFactory.getLogger(GatewayShield.class);
    /** Listes connues : adresse de publication et copie intégrée (relevée le 18 décembre 2026). */
    static final Map<String, Provider> PROVIDERS = Map.of(
            "tcpshield", new Provider(URI.create("https://tcpshield.com/v4"), List.of("198.178.119.0/24", "104.234.6.0/25")));

    record Provider(URI list, List<String> builtin) {
    }

    private final List<Cidr> fixed;
    private final Provider provider;
    private volatile List<Cidr> published;

    public GatewayShield(String provider, Collection<String> cidrs) {
        this.fixed = cidrs.stream().filter(c -> !c.isBlank()).map(Cidr::parse).toList();
        this.provider = provider == null || provider.isBlank() ? null : PROVIDERS.get(provider);
        if (provider != null && !provider.isBlank() && this.provider == null) {
            throw new IllegalArgumentException("fournisseur anti-DDoS inconnu : " + provider);
        }
        this.published = this.provider == null ? List.of() : this.provider.builtin.stream().map(Cidr::parse).toList();
    }

    /** Variables d'environnement du répartiteur ; {@code null} sans anti-DDoS. */
    public static GatewayShield fromEnv(Map<String, String> env) {
        String provider = env.getOrDefault("KSMC_GATEWAY_SHIELD_PROVIDER", "");
        String cidrs = env.getOrDefault("KSMC_GATEWAY_SHIELD_CIDRS", "");
        if (provider.isBlank() && cidrs.isBlank()) {
            return null;
        }
        return new GatewayShield(provider, List.of(cidrs.split(",")));
    }

    public boolean allows(InetAddress address) {
        for (Cidr c : fixed) {
            if (c.contains(address)) {
                return true;
            }
        }
        for (Cidr c : published) {
            if (c.contains(address)) {
                return true;
            }
        }
        return false;
    }

    /** Relit la liste du fournisseur toutes les {@code every}, sur un thread virtuel. */
    public void refreshEvery(Duration every) {
        if (provider == null) {
            return;
        }
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL).build();
        Thread.ofVirtual().name("shield-refresh").start(() -> {
            while (true) {
                try {
                    HttpResponse<String> r = http.send(HttpRequest.newBuilder(provider.list).timeout(Duration.ofSeconds(20)).build(),
                            HttpResponse.BodyHandlers.ofString());
                    if (r.statusCode() != 200) {
                        throw new IOException("HTTP " + r.statusCode());
                    }
                    update(r.body());
                } catch (IOException | RuntimeException e) {
                    LOG.warn("Liste anti-DDoS {} non relue ({}) : la précédente reste en place", provider.list, e.getMessage());
                } catch (InterruptedException e) {
                    return;
                }
                try {
                    Thread.sleep(every);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
    }

    /** Remplace la liste du fournisseur par celle lue ; ignorée si elle ne contient aucune plage valide. */
    void update(String body) {
        List<Cidr> read = new ArrayList<>();
        for (String line : body.split("\\R")) {
            String l = line.strip();
            if (l.isEmpty() || l.startsWith("#")) {
                continue;
            }
            try {
                read.add(Cidr.parse(l));
            } catch (IllegalArgumentException e) {
                LOG.warn("Plage ignorée dans la liste anti-DDoS : {}", l);
            }
        }
        if (read.isEmpty()) {
            throw new IllegalArgumentException("liste vide");
        }
        if (!read.equals(published)) {
            LOG.info("Liste anti-DDoS : {} plage(s)", read.size());
        }
        published = List.copyOf(read);
    }

    /** Plage d'adresses IPv4 ou IPv6. */
    record Cidr(byte[] network, int prefix) {
        static Cidr parse(String text) {
            String t = text.strip();
            int slash = t.indexOf('/');
            String host = slash < 0 ? t : t.substring(0, slash);
            // une adresse littérale seulement, jamais un nom à résoudre
            if (!host.matches("[0-9a-fA-F:.]+")) {
                throw new IllegalArgumentException("plage invalide : " + text);
            }
            byte[] addr;
            try {
                addr = InetAddress.getByName(host).getAddress();
            } catch (UnknownHostException e) {
                throw new IllegalArgumentException("plage invalide : " + text, e);
            }
            int prefix;
            try {
                prefix = slash < 0 ? addr.length * 8 : Integer.parseInt(t.substring(slash + 1));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("plage invalide : " + text, e);
            }
            if (prefix < 0 || prefix > addr.length * 8) {
                throw new IllegalArgumentException("plage invalide : " + text);
            }
            return new Cidr(addr, prefix);
        }

        boolean contains(InetAddress address) {
            byte[] a = address.getAddress();
            if (a.length != network.length && address instanceof java.net.Inet6Address v6) {
                // adresse IPv4 vue en IPv6 (::ffff:a.b.c.d) sur un socket double pile
                byte[] b = v6.getAddress();
                boolean mapped = true;
                for (int i = 0; i < 10; i++) {
                    mapped &= b[i] == 0;
                }
                if (mapped && b[10] == (byte) 0xff && b[11] == (byte) 0xff && network.length == 4) {
                    a = java.util.Arrays.copyOfRange(b, 12, 16);
                }
            }
            if (a.length != network.length) {
                return false;
            }
            int full = prefix / 8;
            for (int i = 0; i < full; i++) {
                if (a[i] != network[i]) {
                    return false;
                }
            }
            int rest = prefix % 8;
            if (rest == 0) {
                return true;
            }
            int mask = 0xff << (8 - rest) & 0xff;
            return (a[full] & mask) == (network[full] & mask);
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Cidr c && c.prefix == prefix && java.util.Arrays.equals(c.network, network);
        }

        @Override
        public int hashCode() {
            return 31 * java.util.Arrays.hashCode(network) + prefix;
        }
    }
}
