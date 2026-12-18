package io.ksmc.controller.software;

import static io.ksmc.controller.software.ResolversTest.def;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.ksmc.api.model.SoftwareDefinition;
import io.ksmc.api.spi.ArtifactPlan;
import io.ksmc.api.spi.ResolvedSoftware;
import io.ksmc.api.spi.SoftwareResolver;
import java.util.List;
import org.junit.jupiter.api.Test;

class MoreResolversTest {

    @Test
    void jenkinsUsesBuildNumbers() throws Exception {
        FakeResolverContext ctx = new FakeResolverContext()
                .on("https://ci.example.com/job/Proxy/lastSuccessfulBuild/buildNumber", "1950\n");
        JenkinsResolver r = new JenkinsResolver();
        SoftwareDefinition d = def("proxy",
                "{type: jenkins, params: {url: 'https://ci.example.com/job/Proxy', artifact: target/Proxy.jar}}");

        ResolvedSoftware latest = r.resolve(d, "latest", ctx);
        assertThat(latest.version()).isEqualTo("1950");
        assertThat(((ArtifactPlan.Download) latest.plan()).url())
                .isEqualTo("https://ci.example.com/job/Proxy/1950/artifact/target/Proxy.jar");
        assertThatThrownBy(() -> r.resolve(d, "1.21", ctx)).isInstanceOf(SoftwareResolver.VersionNotFoundException.class);
        assertThatThrownBy(() -> r.resolve(def("bungeecord", "{type: jenkins}"), "latest", ctx))
                .hasMessageContaining("github-releases");
    }

    @Test
    void jenkinsWithOneJobPerMinecraftLine() throws Exception {
        String ci = "https://ci.example.com/job/Puffer-";
        String tree = "/api/json?tree=number,artifacts%5BrelativePath%5D";
        FakeResolverContext ctx = new FakeResolverContext()
                .on(ci + "1.21/lastSuccessfulBuild" + tree, "{\"number\":39,\"artifacts\":[{\"relativePath\":\"a/notes.txt\"},"
                        + "{\"relativePath\":\"srv/libs/puffer-1.21.10-R0.1-SNAPSHOT-mojmap.jar\"}]}")
                .on(ci + "1.21/12" + tree, "{\"number\":12,\"artifacts\":[{\"relativePath\":\"srv/libs/puffer-1.21.4-R0.1-SNAPSHOT-mojmap.jar\"}]}")
                .on(ci + "1.20/lastSuccessfulBuild" + tree, "{\"number\":52,\"artifacts\":[{\"relativePath\":\"libs/puffer-1.20.4-R0.1-SNAPSHOT-reobf.jar\"}]}");
        JenkinsResolver r = new JenkinsResolver();
        SoftwareDefinition d = def("puffer", "{type: jenkins, params: {url: '" + ci + "{line}', lines: '1.21, 1.20', "
                + "artifactPattern: 'puffer-([0-9.]+)-R0.1-SNAPSHOT-(?:mojmap|reobf)[.]jar'}}");
        assertThat(r.versions(d, ctx)).containsExactly("1.21.10", "1.20.4");
        ResolvedSoftware latest = r.resolve(d, "latest", ctx);
        assertThat(latest.version()).isEqualTo("1.21.10");
        assertThat(latest.build()).isEqualTo("39");
        assertThat(((ArtifactPlan.Download) latest.plan()).url())
                .isEqualTo(ci + "1.21/39/artifact/srv/libs/puffer-1.21.10-R0.1-SNAPSHOT-mojmap.jar");
        assertThat(r.resolve(d, "1.20", ctx).version()).isEqualTo("1.20.4");
        assertThat(r.resolve(d, "1.21.4@12", ctx).build()).isEqualTo("12");
        for (String missing : new String[] {"1.21.4", "1.2", "1.16.5", "1.21@../x"}) {
            assertThatThrownBy(() -> r.resolve(d, missing, ctx)).as(missing).isInstanceOf(SoftwareResolver.VersionNotFoundException.class);
        }
    }

    @Test
    void purpurUsesTheCurrentVersionOrAnExplicitBuild() throws Exception {
        String api = PurpurResolver.DEFAULT_API;
        FakeResolverContext ctx = new FakeResolverContext()
                .on(api, "{\"metadata\":{\"current\":\"26.3\"},\"versions\":[\"1.21.11\",\"26.3\",\"26.4\"]}")
                .on(api + "/26.3/latest", "{\"build\":\"2700\"}")
                .on(api + "/1.21.11/2500", "{\"build\":\"2500\"}");
        PurpurResolver r = new PurpurResolver();
        SoftwareDefinition d = def("purpur", "{type: purpur}");
        assertThat(r.versions(d, ctx)).containsExactly("26.4", "26.3", "1.21.11");
        ResolvedSoftware latest = r.resolve(d, "latest", ctx);
        assertThat(latest.version() + "@" + latest.build()).isEqualTo("26.3@2700");
        assertThat(((ArtifactPlan.Download) latest.plan()).url()).isEqualTo(api + "/26.3/2700/download");
        assertThat(r.resolve(d, "1.21.11@2500", ctx).build()).isEqualTo("2500");
        for (String missing : new String[] {"9.9", "../x", "1.21.11@x"}) {
            assertThatThrownBy(() -> r.resolve(d, missing, ctx)).as(missing).isInstanceOf(SoftwareResolver.VersionNotFoundException.class);
        }
    }

    @Test
    void spongePrefersRecommendedBuildsAndTheUniversalJar() throws Exception {
        String a = SpongeResolver.DEFAULT_API + "/spongevanilla";
        String repo = "https://repo.example/spongevanilla-";
        FakeResolverContext ctx = new FakeResolverContext()
                .on(a, "{\"tags\":{\"minecraft\":[\"26.4\",\"26.4-rc-1\",\"1.21.10\",\"1.12.2\"]}}")
                .on(a + "/versions?recommended=true&limit=1", "{\"artifacts\":{\"1.21.10-17.0.0\":{}}}")
                .on(a + "/versions/1.21.10-17.0.0", "{\"tags\":{\"minecraft\":\"1.21.10\"},\"assets\":["
                        + "{\"classifier\":\"\",\"extension\":\"jar\",\"downloadUrl\":\"" + repo + "thin.jar\"},"
                        + "{\"classifier\":\"universal\",\"extension\":\"jar\",\"downloadUrl\":\"" + repo + "universal.jar\"}]}")
                .on(a + "/versions?tags=minecraft:26.4&limit=1&recommended=true", "{\"artifacts\":{}}")
                .on(a + "/versions?tags=minecraft:26.4&limit=1", "{\"artifacts\":{\"26.4-22.0.0-RC3034\":{}}}")
                .on(a + "/versions/26.4-22.0.0-RC3034", "{\"tags\":{\"minecraft\":\"26.4\"},\"assets\":["
                        + "{\"classifier\":\"universal\",\"extension\":\"jar\",\"downloadUrl\":\"" + repo + "rc.jar\"}]}")
                .on(a + "/versions/1.12.2-7.4.7", "{\"tags\":{\"minecraft\":\"1.12.2\"},\"assets\":["
                        + "{\"classifier\":\"dev\",\"extension\":\"jar\",\"downloadUrl\":\"" + repo + "dev.jar\"},"
                        + "{\"classifier\":\"\",\"extension\":\"jar\",\"downloadUrl\":\"" + repo + "old.jar\"}]}");
        SpongeResolver r = new SpongeResolver();
        SoftwareDefinition d = def("sponge", "{type: sponge}");
        assertThat(r.versions(d, ctx)).containsExactly("26.4", "1.21.10", "1.12.2");
        ResolvedSoftware latest = r.resolve(d, "latest", ctx);
        assertThat(latest.version() + "@" + latest.build()).isEqualTo("1.21.10@1.21.10-17.0.0");
        assertThat(((ArtifactPlan.Download) latest.plan()).url()).isEqualTo(repo + "universal.jar");
        assertThat(r.resolve(d, "26.4", ctx).build()).as("pas de build recommandé").isEqualTo("26.4-22.0.0-RC3034");
        assertThat(((ArtifactPlan.Download) r.resolve(d, "1.12.2@1.12.2-7.4.7", ctx).plan()).url()).isEqualTo(repo + "old.jar");
        for (String missing : new String[] {"1.21.10@1.12.2-7.4.7", "../x", "1.21.10@../x"}) {
            assertThatThrownBy(() -> r.resolve(d, missing, ctx)).as(missing).isInstanceOf(SoftwareResolver.VersionNotFoundException.class);
        }
    }

    @Test
    void gitHubReleasesKeepTagsWithThePrefix() throws Exception {
        FakeResolverContext ctx = new FakeResolverContext().on("https://github.com/SpigotMC/BungeeCord/releases.atom", """
                <entry><link rel="alternate" href="https://github.com/SpigotMC/BungeeCord/releases/tag/build%2Fb2118"/></entry>
                <entry><link rel="alternate" href="https://github.com/SpigotMC/BungeeCord/releases/tag/build%2Fb2117"/></entry>
                <entry><link rel="alternate" href="https://github.com/SpigotMC/BungeeCord/releases/tag/Minecraft-1.7.10"/></entry>
                """);
        GitHubReleasesResolver r = new GitHubReleasesResolver();
        SoftwareDefinition d = def("bungeecord", "{type: github-releases, params: {repo: SpigotMC/BungeeCord, "
                + "tagPrefix: build/b, asset: BungeeCord.jar}}");

        assertThat(r.versions(d, ctx)).containsExactly("2118", "2117");
        ResolvedSoftware latest = r.resolve(d, "latest", ctx);
        assertThat(latest.version()).isEqualTo("2118");
        assertThat(((ArtifactPlan.Download) latest.plan()).url())
                .isEqualTo("https://github.com/SpigotMC/BungeeCord/releases/download/build%2Fb2118/BungeeCord.jar");
        assertThat(((ArtifactPlan.Download) r.resolve(d, "2100", ctx).plan()).url()).contains("build%2Fb2100");
        assertThatThrownBy(() -> r.resolve(d, "../x", ctx)).isInstanceOf(SoftwareResolver.VersionNotFoundException.class);
    }

    @Test
    void fabricPicksStableGameAndLoader() throws Exception {
        String api = "https://meta.fabricmc.net/v2";
        FakeResolverContext ctx = new FakeResolverContext()
                .on(api + "/versions/game", "[{\"version\":\"26.4-snapshot-4\",\"stable\":false},{\"version\":\"26.3\",\"stable\":true}]")
                .on(api + "/versions/loader/26.3", "[{\"loader\":{\"version\":\"0.20.0\",\"stable\":false}},"
                        + "{\"loader\":{\"version\":\"0.19.2\",\"stable\":true}}]")
                .on(api + "/versions/loader/9.9", "[]")
                .on(api + "/versions/installer", "[{\"version\":\"1.1.2\",\"stable\":true}]");
        FabricMetaResolver r = new FabricMetaResolver();
        SoftwareDefinition d = def("fabric", "{type: fabric-meta}");

        ResolvedSoftware res = r.resolve(d, "latest", ctx);
        assertThat(res.version()).isEqualTo("26.3");
        assertThat(res.build()).isEqualTo("0.19.2");
        assertThat(((ArtifactPlan.Download) res.plan()).url()).isEqualTo(api + "/versions/loader/26.3/0.19.2/1.1.2/server/jar");
        assertThatThrownBy(() -> r.resolve(d, "9.9", ctx)).isInstanceOf(SoftwareResolver.VersionNotFoundException.class);
    }

    @Test
    void forgeModernAndLegacyLaunch() throws Exception {
        FakeResolverContext ctx = new FakeResolverContext().on(ForgeInstallerResolver.PROMOTIONS, """
                {"promos":{"1.12.2-recommended":"14.23.5.2859","1.20.1-latest":"47.4.1","1.20.1-recommended":"47.3.0",
                "26.3-latest":"66.0.12"}}""");
        ForgeInstallerResolver r = new ForgeInstallerResolver();
        SoftwareDefinition d = def("forge", "{type: forge-installer}");

        assertThat(r.versions(d, ctx)).containsExactly("26.3", "1.20.1", "1.12.2");
        ResolvedSoftware modern = r.resolve(d, "1.20.1", ctx);
        assertThat(modern.build()).isEqualTo("47.3.0");
        assertThat(modern.launch()).containsExactly("@libraries/net/minecraftforge/forge/1.20.1-47.3.0/unix_args.txt", "nogui");
        ArtifactPlan.BuildJob job = (ArtifactPlan.BuildJob) modern.plan();
        assertThat(job.downloads()).containsValue("installer.jar");
        assertThat(job.cacheKey()).isEqualTo("forge/1.20.1-47.3.0/server.zip");

        ResolvedSoftware legacy = r.resolve(d, "1.12.2", ctx);
        assertThat(legacy.launch()).containsExactly("-jar", "forge-1.12.2-14.23.5.2859.jar", "nogui");
        assertThat(r.resolve(d, "latest", ctx).build()).isEqualTo("66.0.12");
    }

    @Test
    void neoForgeVersionMapping() throws Exception {
        assertThat(NeoForgeInstallerResolver.prefix("1.21.1")).isEqualTo("21.1.");
        assertThat(NeoForgeInstallerResolver.prefix("1.21")).isEqualTo("21.0.");
        assertThat(NeoForgeInstallerResolver.prefix("26.1.2")).isEqualTo("26.1.2.");
        assertThat(NeoForgeInstallerResolver.minecraftOf("21.1.262")).isEqualTo("1.21.1");
        assertThat(NeoForgeInstallerResolver.minecraftOf("21.0.167")).isEqualTo("1.21");
        assertThat(NeoForgeInstallerResolver.minecraftOf("26.1.2.121")).isEqualTo("26.1.2");

        FakeResolverContext ctx = new FakeResolverContext().on(NeoForgeInstallerResolver.MAVEN + "/maven-metadata.xml",
                "<metadata><versioning><versions><version>21.1.261</version><version>21.1.262</version>"
                        + "<version>26.1.2.121</version><version>26.1.2.122-beta</version></versions></versioning></metadata>");
        NeoForgeInstallerResolver r = new NeoForgeInstallerResolver();
        SoftwareDefinition d = def("neoforge", "{type: neoforge-installer}");

        assertThat(r.resolve(d, "1.21.1", ctx).build()).isEqualTo("21.1.262");
        ResolvedSoftware latest = r.resolve(d, "latest", ctx);
        assertThat(latest.version()).isEqualTo("26.1.2");
        assertThat(latest.build()).isEqualTo("26.1.2.121");
    }

    @Test
    void buildToolsParsesVersionListing() throws Exception {
        FakeResolverContext ctx = new FakeResolverContext().on(BuildToolsResolver.VERSIONS,
                "<a href=\"1.8.8.json\">x</a><a href=\"1.21.4.json\">x</a><a href=\"26.3.json\">x</a><a href=\"4648.json\">");
        BuildToolsResolver r = new BuildToolsResolver();
        SoftwareDefinition d = def("spigot", "{type: buildtools}");

        assertThat(r.versions(d, ctx)).containsExactly("26.3", "1.21.4", "1.8.8");
        ResolvedSoftware res = r.resolve(d, "1.8.8", ctx);
        assertThat(res.launch()).containsExactly("-jar", "spigot-1.8.8.jar", "nogui");
        assertThat(((ArtifactPlan.BuildJob) res.plan()).javaArgs()).contains("--rev", "1.8.8");
        assertThat(((ArtifactPlan.BuildJob) res.plan()).jdk()).as("BuildTools compile : image JDK").isTrue();
        assertThatThrownBy(() -> r.resolve(d, "1.99", ctx)).isInstanceOf(SoftwareResolver.VersionNotFoundException.class);
    }

    @Test
    void gitBuildsTheRefDerivedFromTheVersion() throws Exception {
        GitResolver r = new GitResolver();
        SoftwareDefinition d = ResolversTest.def("mon-fork", "{type: git, params: {url: 'https://example.org/fork.git', "
                + "ref: 'ver/{version}', versions: '1.21.4, 1.20.6', command: 'sh ./gradlew createMojmapPaperclipJar'}}");
        d.getSpec().javaVersions = List.of(rule("1.20.5+", 21));
        assertThat(r.versions(d, null)).containsExactly("1.21.4", "1.20.6");
        ResolvedSoftware res = r.resolve(d, "latest", null);
        assertThat(res.version()).isEqualTo("1.21.4");
        assertThat(res.build()).isEqualTo("ver/1.21.4");
        ArtifactPlan.BuildJob plan = (ArtifactPlan.BuildJob) res.plan();
        assertThat(plan.jdk()).isTrue();
        assertThat(plan.javaVersion()).isEqualTo(21);
        assertThat(plan.javaArgs()).containsExactly("-cp", BuildJobRunner.WRAPPER_JAR, GitResolver.MAIN,
                "https://example.org/fork.git", "ver/1.21.4", "sh ./gradlew createMojmapPaperclipJar", "");
        assertThat(plan.outputDir()).isEqualTo("out");
        // Une autre commande change la clé : pas de vieil artefact servi après un changement de définition.
        SoftwareDefinition other = ResolversTest.def("mon-fork", "{type: git, params: {url: 'https://example.org/fork.git', "
                + "ref: 'ver/{version}', versions: '1.21.4'}}");
        assertThat(r.resolve(other, "1.21.4", null).plan().cacheKey()).isNotEqualTo(plan.cacheKey());
        assertThatThrownBy(() -> r.resolve(d, "../x", null)).isInstanceOf(SoftwareResolver.VersionNotFoundException.class);
        assertThatThrownBy(() -> r.resolve(ResolversTest.def("x", "{type: git}"), "1.21.4", null)).isInstanceOf(java.io.IOException.class);
    }

    private static io.ksmc.api.model.SoftwareDefinitionSpec.JavaVersionRule rule(String mc, int java) {
        var rule = new io.ksmc.api.model.SoftwareDefinitionSpec.JavaVersionRule();
        rule.minecraft = mc;
        rule.java = java;
        return rule;
    }
}
