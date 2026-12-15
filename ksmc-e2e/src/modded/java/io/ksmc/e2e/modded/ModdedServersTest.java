package io.ksmc.e2e.modded;

import static org.assertj.core.api.Assertions.assertThat;

import io.ksmc.api.model.SoftwareDefinition;
import io.ksmc.api.model.SoftwareDefinitionSpec;
import io.ksmc.api.spi.ArtifactPlan;
import io.ksmc.api.spi.ResolvedSoftware;
import io.ksmc.api.spi.SoftwareResolver;
import io.ksmc.controller.service.ModrinthMods;
import io.ksmc.controller.software.FabricMetaResolver;
import io.ksmc.controller.software.JdkResolverContext;
import io.ksmc.controller.software.NeoForgeInstallerResolver;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * Bridges Fabric et NeoForge dans de vrais serveurs Minecraft : chaque version depuis la plus ancienne annoncée, dernière
 * comprise.
 * Le mod {@code servertest} des bridges fait les contrôles avec de faux joueurs.
 */
class ModdedServersTest {
    private static final String MARK = "KSMC-TEST ";
    /** Contrôles du scénario : un scénario écourté ne doit pas passer pour un succès. */
    private static final int CHECKS = 28;
    private static final Path WORK = Path.of(System.getProperty("ksmc.modded.dir"));

    private final JdkResolverContext http = new JdkResolverContext();

    /** {@code stable} : faux pour une bêta, dont l'échec est signalé sans bloquer. */
    private record Server(String loader, ResolvedSoftware software, boolean stable) {
        String name() {
            return loader + " " + software.version() + " (" + software.build() + ")";
        }
    }

    @TestFactory
    Stream<DynamicTest> bridgesWorkOnRealServers() throws IOException {
        Map<String, Server> servers = new LinkedHashMap<>();
        add(servers, "fabric", new FabricMetaResolver(), "26.1", "26.2", "26.3", "latest");
        NeoForgeInstallerResolver neoforge = new NeoForgeInstallerResolver();
        // pas de version stable de NeoForge avant 26.1.2 ; la première de la liste peut être une bêta
        add(servers, "neoforge", neoforge, "26.1.2", "26.2", "26.3", "latest", neoforge.versions(definition("neoforge"), http).getFirst());
        return servers.values().stream().map(s -> DynamicTest.dynamicTest(s.name(), () -> {
            try {
                check(s);
            } catch (Exception | AssertionError e) {
                if (s.stable()) {
                    throw e;
                }
                System.out.println("::warning title=Bridge Ksmc::échec sur " + s.name() + ", version bêta (non bloquant)");
                System.out.println(e.getMessage());
                Assumptions.abort("version bêta");
            }
        }));
    }

    private void add(Map<String, Server> servers, String loader, SoftwareResolver resolver, String... versions) throws IOException {
        for (String version : versions) {
            ResolvedSoftware s = resolver.resolve(definition(loader), version, http);
            boolean stable = !s.build().contains("beta") && !s.build().contains("alpha");
            // NeoForge nomme 26.3.0 la version 26.3 de Minecraft
            servers.putIfAbsent(loader + " " + s.version().replaceFirst("^(\\d+\\.\\d+)\\.0$", "$1"), new Server(loader, s, stable));
        }
    }

    private static SoftwareDefinition definition(String name) {
        SoftwareDefinition def = new SoftwareDefinition();
        SoftwareDefinitionSpec spec = new SoftwareDefinitionSpec();
        spec.resolver = new SoftwareDefinitionSpec.Resolver();
        def.setSpec(spec);
        def.getMetadata().setName(name);
        return def;
    }

    private void check(Server s) throws Exception {
        Path dir = WORK.resolve(s.loader() + "-" + s.software().version());
        delete(dir);
        Path server = install(s, dir);
        Path mods = Files.createDirectories(server.resolve("mods"));
        for (String jar : System.getProperty("ksmc.modded.mods." + s.loader()).split(File.pathSeparator)) {
            Files.copy(Path.of(jar), mods.resolve(Path.of(jar).getFileName()));
        }
        Files.writeString(server.resolve("eula.txt"), "eula=true\n");
        Files.writeString(server.resolve("server.properties"), "server-ip=127.0.0.1\nserver-port=" + freePort()
                + "\nonline-mode=false\nview-distance=3\nlevel-type=minecraft\\:flat\n");

        List<String> command = new ArrayList<>(List.of("-Xmx2g", "-Dstdout.encoding=UTF-8", "-Dfile.encoding=UTF-8"));
        command.addAll(s.software().launch());
        if (!command.contains("nogui")) {
            command.add("nogui");
        }
        Path log = dir.resolve("server.log");
        List<String> results = new ArrayList<>();
        int code;
        try (FakeCloud cloud = new FakeCloud()) {
            Process p = java(server, log, command, cloud.environment());
            try {
                boolean removed = false;
                long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(6);
                while (!p.waitFor(200, TimeUnit.MILLISECONDS) && System.nanoTime() < deadline) {
                    if (!removed && read(log).contains(MARK + "RETRAIT")) {
                        removed = true;
                        cloud.removeBobFromGroup();
                    }
                }
                code = p.isAlive() ? -1 : p.exitValue();
            } finally {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly().waitFor();
            }
        }
        List<String> lines = read(log).lines().toList();
        for (String line : lines) {
            int i = line.indexOf(MARK);
            if (i >= 0) {
                results.add(line.substring(i + MARK.length()));
            }
        }
        long ok = results.stream().filter(r -> r.startsWith("ok ")).count();
        List<String> failed = results.stream().filter(r -> r.startsWith("KO ")).toList();
        System.out.println(s.name() + " : " + ok + " contrôles réussis, " + failed.size() + " en échec");
        String tail = String.join("\n", lines.subList(Math.max(0, lines.size() - 60), lines.size()));
        String context = s.name() + ", code " + code + ", journal complet : " + log;
        assertThat(failed).as(context).isEmpty();
        assertThat(results).as(context + "\n" + tail).contains("FIN");
        assertThat(ok).as(context).isEqualTo(CHECKS);
        assertThat(lines).as(context).noneMatch(l -> l.contains("permissions du réseau non appliquées"));
    }

    /** Dossier du serveur installé, sans les mods. */
    private Path install(Server s, Path dir) throws Exception {
        Files.createDirectories(dir);
        if (s.software().plan() instanceof ArtifactPlan.Download d) {
            download(d.url(), dir.resolve(d.target()));
            ArtifactPlan.Download api = new ModrinthMods(http, Clock.systemUTC()).latest("fabric-api", "fabric", s.software().version())
                    .orElseThrow(() -> new IOException("pas de Fabric API pour " + s.software().version()));
            download(api.url(), dir.resolve(api.target()));
            return dir;
        }
        ArtifactPlan.BuildJob job = (ArtifactPlan.BuildJob) s.software().plan();
        for (Map.Entry<String, String> input : job.downloads().entrySet()) {
            download(input.getKey(), dir.resolve(input.getValue()));
        }
        Path log = dir.resolve("install.log");
        for (int attempt = 1; ; attempt++) {
            Process p = java(dir, log, job.javaArgs(), Map.of());
            boolean done = p.waitFor(6, TimeUnit.MINUTES);
            p.destroyForcibly().waitFor();
            if (done && p.exitValue() == 0) {
                return dir.resolve(job.outputDir());
            }
            if (attempt == 3) {
                throw new IOException("installation de " + s.name() + " impossible, voir " + log);
            }
            Thread.sleep(attempt * 20_000L);
        }
    }

    private static Process java(Path dir, Path log, List<String> args, Map<String, String> environment) throws IOException {
        List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString()));
        command.addAll(args);
        ProcessBuilder b = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
        b.redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")));
        b.environment().putAll(environment);
        return b.start();
    }

    private static void download(String url, Path target) throws Exception {
        Files.createDirectories(target.getParent());
        for (int attempt = 1; ; attempt++) {
            URLConnection c = URI.create(url).toURL().openConnection();
            c.setConnectTimeout(10_000);
            c.setReadTimeout(60_000);
            try (InputStream in = c.getInputStream()) {
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (IOException e) {
                if (attempt == 3) {
                    throw e;
                }
                Thread.sleep(attempt * 10_000L);
            }
        }
    }

    private static String read(Path log) throws IOException {
        return Files.exists(log) ? new String(Files.readAllBytes(log), StandardCharsets.UTF_8) : "";
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return s.getLocalPort();
        }
    }

    private static void delete(Path dir) throws IOException {
        if (Files.exists(dir)) {
            try (Stream<Path> files = Files.walk(dir)) {
                for (Path p : files.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(p);
                }
            }
        }
    }
}
