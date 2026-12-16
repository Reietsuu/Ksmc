package io.ksmc.controller.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/** Contre un vrai serveur S3, qui vérifie les signatures. */
class S3ArtifactStorageTest {
    private static final int PART = 5 * 1024 * 1024; // minimum accepté par S3
    static GenericContainer<?> server;

    @BeforeAll
    static void startServer() throws Exception {
        server = new GenericContainer<>("versity/versitygw:v1.12.0").withExposedPorts(7070)
                .withEnv(Map.of("ROOT_ACCESS_KEY", "cle", "ROOT_SECRET_KEY", "secret-de-test"))
                .withCommand("posix", "/tmp").waitingFor(Wait.forListeningPort());
        server.start();
        server.execInContainer("mkdir", "-p", "/tmp/sauvegardes");
    }

    @AfterAll
    static void stopServer() {
        server.stop();
    }

    private static S3ArtifactStorage storage(String prefix, String secret) {
        URI endpoint = URI.create("http://" + server.getHost() + ":" + server.getMappedPort(7070));
        return new S3ArtifactStorage(new S3Config(endpoint, "sauvegardes", "us-east-1", prefix, "cle", secret), Clock.systemUTC(), PART,
                Duration.ofMillis(10));
    }

    private static InputStream in(String s) {
        return new ByteArrayInputStream(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    void writesReadsListsAndDeletes() throws IOException {
        S3ArtifactStorage s = storage("/cluster a+é/", "secret-de-test");
        s.write("backups/prod/survie-1/1.zip", in("un"));
        s.write("backups/prod/survie-1/2.zip", in("deux"));
        s.write("backups/prod/survie-10/1.zip", in("autre"));
        assertThat(s.open("backups/prod/survie-1/2.zip").orElseThrow().readAllBytes()).asString().isEqualTo("deux");
        assertThat(s.sizes("backups/prod/survie-1/")).containsExactly(
                Map.entry("backups/prod/survie-1/1.zip", 2L), Map.entry("backups/prod/survie-1/2.zip", 4L));
        assertThat(s.size("backups/prod/survie-1/2.zip")).isEqualTo(4);
        assertThat(s.lastModified("backups/prod/survie-1/2.zip")).isGreaterThan(Instant.parse("2026-01-01T00:00:00Z").toEpochMilli());
        assertThat(storage("autre", "secret-de-test").list("")).as("préfixes séparés").isEmpty();

        s.delete("backups/prod/survie-1");
        assertThat(s.list("backups/")).containsExactly("backups/prod/survie-10/1.zip");
        assertThat(s.open("backups/prod/survie-1/1.zip")).isEmpty();
        assertThat(s.exists("backups/prod/survie-1/1.zip")).isFalse();
        assertThat(s.size("backups/prod/survie-1/1.zip")).isEqualTo(-1);
    }

    @Test
    void largeFilesAreSentInParts() throws IOException {
        S3ArtifactStorage s = storage("gros", "secret-de-test");
        for (int size : new int[] {PART, 2 * PART + 123}) {
            byte[] data = new byte[size];
            new Random(size).nextBytes(data);
            s.write("f.zip", new ByteArrayInputStream(data));
            assertThat(s.size("f.zip")).isEqualTo(size);
            try (InputStream in = s.open("f.zip").orElseThrow()) {
                assertThat(in.readAllBytes()).isEqualTo(data);
            }
        }
    }

    @Test
    void interruptedLargeUploadLeavesTheOldVersion() throws IOException {
        S3ArtifactStorage s = storage("coupe", "secret-de-test");
        s.write("f.zip", in("ancien"));
        InputStream broken = new InputStream() {
            private int left = PART + 10;

            @Override
            public int read() throws IOException {
                if (left-- <= 0) {
                    throw new IOException("coupé");
                }
                return 1;
            }
        };
        assertThatThrownBy(() -> s.write("f.zip", broken)).hasMessage("coupé");
        assertThat(s.open("f.zip").orElseThrow().readAllBytes()).asString().isEqualTo("ancien");
    }

    @Test
    void wrongKeysAreRefusedWithAClearMessage() {
        assertThatThrownBy(() -> storage("x", "mauvais").list("")).isInstanceOf(IOException.class)
                .hasMessageContaining("HTTP 403").hasMessageContaining("SignatureDoesNotMatch");
    }

    @Test
    void longListsAreReadPageByPageAndServerErrorsRetried() throws IOException {
        List<String> queries = new ArrayList<>();
        HttpServer fake = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        fake.createContext("/", e -> {
            String q = e.getRequestURI().getRawQuery();
            queries.add(q);
            boolean second = q.contains("continuation-token=a%2Fb%3D");
            byte[] body = ("<ListBucketResult><IsTruncated>" + !second + "</IsTruncated><NextContinuationToken>a/b=</NextContinuationToken>"
                    + "<Contents><Key>" + (second ? "k2" : "k1") + "</Key><Size>3</Size></Contents></ListBucketResult>").getBytes();
            e.sendResponseHeaders(queries.size() == 1 ? 503 : 200, body.length);
            e.getResponseBody().write(body);
            e.close();
        });
        fake.start();
        try {
            S3Config c = new S3Config(URI.create("http://127.0.0.1:" + fake.getAddress().getPort()), "b", "us-east-1", "", "a", "s");
            assertThat(new S3ArtifactStorage(c, Clock.systemUTC(), PART, Duration.ofMillis(1)).list("")).containsExactly("k1", "k2");
            assertThat(queries).hasSize(3);
        } finally {
            fake.stop(0);
        }
    }

    /** Exemple publié par AWS (GET Bucket Lifecycle). */
    @Test
    void signatureMatchesTheAwsExample() {
        S3Config c = new S3Config(URI.create("https://examplebucket.s3.amazonaws.com"), "examplebucket", "us-east-1", "",
                "AKIAIOSFODNN7EXAMPLE", "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY");
        Map<String, String> headers = S3Signer.sign(c, "GET", URI.create("https://examplebucket.s3.amazonaws.com/?lifecycle="),
                new TreeMap<>(Map.of("lifecycle", "")), S3Signer.sha256(new byte[0]), Instant.parse("2013-05-24T00:00:00Z"));
        assertThat(headers.get("authorization")).endsWith("Signature=fea454ca298b7da1c68078a5d1bdbfbbe0d65c699e0f91ac7a200a0136783543");
        assertThat(c.toString()).doesNotContain("EXAMPLE");
    }
}
