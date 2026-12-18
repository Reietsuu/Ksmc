package io.ksmc.wrapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GitBuildTest {
    @TempDir
    Path tmp;

    private static void git(File dir, String... args) throws Exception {
        String[] cmd = new String[args.length + 1];
        cmd[0] = "git";
        System.arraycopy(args, 0, cmd, 1, args.length);
        assertThat(new ProcessBuilder(cmd).directory(dir).inheritIO().start().waitFor()).isZero();
    }

    private File repo() throws Exception {
        File repo = tmp.resolve("repo").toFile();
        repo.mkdirs();
        git(repo, "init", "-q", "-b", "ver/1.21.4");
        git(repo, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "--allow-empty", "-m", "init");
        return repo;
    }

    @Test
    void clonesTheRefBuildsAndKeepsTheLargestJar() throws Exception {
        File repo = repo();
        File work = tmp.resolve("work").toFile();
        work.mkdirs();
        String cmd = "mkdir -p build/libs && printf abcdef > build/libs/fork-1.0.jar && printf abcdefghij > build/libs/fork-1.0-sources.jar"
                + " && printf ab > build/libs/fork-1.0-small.jar";
        int code = GitBuild.run(work, "file://" + repo.getAbsolutePath(), "ver/1.21.4", cmd, "");
        assertThat(code).isZero();
        assertThat(new String(Files.readAllBytes(new File(work, "out/server.jar").toPath()), "UTF-8")).isEqualTo("abcdef");
    }

    @Test
    void failsWhenTheRefOrTheJarIsMissing() throws Exception {
        File repo = repo();
        File work = tmp.resolve("work").toFile();
        work.mkdirs();
        assertThat(GitBuild.run(work, "file://" + repo.getAbsolutePath(), "ver/9.9", "true", "")).isNotZero();
        File work2 = tmp.resolve("work2").toFile();
        work2.mkdirs();
        assertThat(GitBuild.run(work2, "file://" + repo.getAbsolutePath(), "ver/1.21.4", "true", "")).isNotZero();
        assertThat(GitBuild.defaultCommand(work2)).isNull();
    }
}
