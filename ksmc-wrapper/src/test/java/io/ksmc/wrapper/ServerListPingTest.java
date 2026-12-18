package io.ksmc.wrapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class ServerListPingTest {

    /** Serveur de statut minimal ; avec {@code proxyProtocol}, il exige un en-tête PROXY v1 comme Velocity. */
    static CompletableFuture<String> fakeServer(ServerSocket server, boolean proxyProtocol) {
        return CompletableFuture.supplyAsync(() -> {
            try (Socket s = server.accept()) {
                DataInputStream in = new DataInputStream(s.getInputStream());
                String header = "";
                if (proxyProtocol) {
                    StringBuilder line = new StringBuilder();
                    int c;
                    while ((c = in.read()) != '\n') {
                        line.append((char) c);
                    }
                    header = line.toString().trim();
                }
                in.readNBytes(ServerListPing.readVarInt(in)); // handshake
                in.readNBytes(ServerListPing.readVarInt(in)); // demande de statut
                byte[] json = "{\"players\":{\"online\":0}}".getBytes(StandardCharsets.UTF_8);
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                DataOutputStream b = new DataOutputStream(body);
                ServerListPing.writeVarInt(b, 0x00);
                ServerListPing.writeVarInt(b, json.length);
                b.write(json);
                DataOutputStream out = new DataOutputStream(s.getOutputStream());
                ServerListPing.writeVarInt(out, body.size());
                out.write(body.toByteArray());
                out.flush();
                return header;
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    @Test
    void sendsAProxyHeaderWhenTheServerExpectsOne() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> header = fakeServer(server, true);
            String status = ServerListPing.ping("127.0.0.1", server.getLocalPort(), 3000, true);
            assertThat(status).contains("online");
            assertThat(header.get()).startsWith("PROXY TCP4 127.0.0.1 127.0.0.1 ").endsWith(" " + server.getLocalPort());
        }
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> header = fakeServer(server, false);
            assertThat(ServerListPing.ping("127.0.0.1", server.getLocalPort(), 3000)).contains("online");
            assertThat(header.get()).isEmpty();
        }
    }
}
