package io.ksmc.wrapper;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Construction d'un fork depuis git (résolveur {@code git}), lancée par le Job de construction :
 * {@code java -cp ksmc-wrapper.jar io.ksmc.wrapper.GitBuild <url> <ref> <commande|""> <artifact|"">}.
 * Clone la ref, lance la commande de construction et copie le JAR produit dans {@code out/server.jar}.
 * Identifiants d'un dépôt privé : variables {@code GIT_USERNAME} / {@code GIT_PASSWORD} (Secret), données à git par
 * {@code GIT_ASKPASS}.
 */
public final class GitBuild {
    static final String DEFAULT_ARTIFACT = "build/libs/*.jar";

    private GitBuild() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            Log.warn("usage : GitBuild <url> <ref> [commande] [artifact]");
            System.exit(2);
        }
        System.exit(run(new File(System.getProperty("user.dir")), args[0], args[1],
                args.length > 2 ? args[2] : "", args.length > 3 ? args[3] : ""));
    }

    static int run(File work, String url, String ref, String command, String artifact) throws Exception {
        File home = new File(work, "home");
        IoUtil.mkdirs(home);
        List<String> env = new ArrayList<String>();
        env.add("HOME=" + home.getAbsolutePath());
        env.add("GIT_TERMINAL_PROMPT=0");
        if (System.getenv("GIT_USERNAME") != null || System.getenv("GIT_PASSWORD") != null) {
            File askpass = new File(work, "askpass.sh");
            IoUtil.writeString(askpass, "#!/bin/sh\ncase \"$1\" in\n  Username*) printf '%s' \"$GIT_USERNAME\" ;;\n"
                    + "  *) printf '%s' \"$GIT_PASSWORD\" ;;\nesac\n");
            if (!askpass.setExecutable(true)) {
                throw new IOException("chmod impossible : " + askpass);
            }
            env.add("GIT_ASKPASS=" + askpass.getAbsolutePath());
        }
        // paperweight et les scripts de patchs committent : il faut une identité.
        exec(work, env, "git", "config", "--global", "user.name", "ksmc");
        exec(work, env, "git", "config", "--global", "user.email", "ksmc@localhost");
        File src = new File(work, "src");
        Log.info("clone de " + url + " (" + ref + ")");
        if (exec(work, env, "git", "clone", "--depth", "1", "--branch", ref, "--recurse-submodules", url, src.getPath()) != 0) {
            // ref qui n'est ni une branche ni un tag (commit) : clone complet puis checkout.
            deleteTree(src.toPath());
            if (exec(work, env, "git", "clone", url, src.getPath()) != 0
                    || exec(src, env, "git", "checkout", ref) != 0
                    || exec(src, env, "git", "submodule", "update", "--init", "--recursive") != 0) {
                Log.warn("clone impossible de " + url + " à " + ref);
                return 1;
            }
        }
        String cmd = command.trim().isEmpty() ? defaultCommand(src) : command;
        if (cmd == null) {
            Log.warn("aucune commande de construction (ni gradlew ni mvnw) : renseigner params.command");
            return 1;
        }
        Log.info("construction : " + cmd);
        int code = exec(src, env, "sh", "-c", cmd);
        if (code != 0) {
            Log.warn("la construction a échoué (code " + code + ")");
            return code;
        }
        String glob = artifact.trim().isEmpty() ? DEFAULT_ARTIFACT : artifact.trim();
        Path jar = pick(src.toPath(), glob);
        if (jar == null) {
            Log.warn("aucun JAR ne correspond à " + glob);
            return 1;
        }
        File out = new File(work, "out");
        IoUtil.mkdirs(out);
        Files.copy(jar, new File(out, "server.jar").toPath(), StandardCopyOption.REPLACE_EXISTING);
        Log.info("JAR retenu : " + src.toPath().relativize(jar) + " (" + Files.size(jar) + " octets)");
        return 0;
    }

    static String defaultCommand(File src) {
        if (new File(src, "gradlew").isFile()) {
            return "sh ./gradlew build -x test --no-daemon";
        }
        if (new File(src, "mvnw").isFile()) {
            return "sh ./mvnw -B -DskipTests package";
        }
        return null;
    }

    /** Plus gros JAR correspondant au glob (relatif à {@code root}), hors sources et javadoc. */
    static Path pick(final Path root, String glob) throws IOException {
        final PathMatcher matcher = root.getFileSystem().getPathMatcher("glob:" + glob);
        final List<Path> found = new ArrayList<Path>();
        Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                return dir.getFileName() != null && dir.getFileName().toString().equals(".git")
                        ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                String name = file.getFileName().toString();
                if (matcher.matches(root.relativize(file)) && name.endsWith(".jar")
                        && !name.endsWith("-sources.jar") && !name.endsWith("-javadoc.jar")) {
                    found.add(file);
                }
                return FileVisitResult.CONTINUE;
            }
        });
        Path best = null;
        long size = -1;
        for (Path p : found) {
            long s = Files.size(p);
            if (s > size) {
                best = p;
                size = s;
            }
        }
        return best;
    }

    private static int exec(File dir, List<String> env, String... cmd) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(Arrays.asList(cmd)).directory(dir).inheritIO();
        Map<String, String> e = pb.environment();
        for (String kv : env) {
            int i = kv.indexOf('=');
            e.put(kv.substring(0, i), kv.substring(i + 1));
        }
        return pb.start().waitFor();
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        Files.walkFileTree(dir, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path d, IOException exc) throws IOException {
                Files.delete(d);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
