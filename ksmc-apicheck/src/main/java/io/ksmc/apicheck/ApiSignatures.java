package io.ksmc.apicheck;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Liste les types et membres publics (ou protégés d'une classe extensible) d'un dossier de classes, une signature par ligne, triées.
 * Usage : {@code dump <classes> <fichier>} ou {@code check <classes> <fichier>} ; le classpath du processus doit contenir les dépendances.
 */
public final class ApiSignatures {
    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("usage: dump|check <classes-dir> <api-file>");
        }
        Path classes = Path.of(args[1]);
        Path file = Path.of(args[2]);
        List<String> current = signatures(classes);
        if (args[0].equals("dump")) {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.write(file, current, StandardCharsets.UTF_8);
            return;
        }
        List<String> frozen = Files.exists(file) ? Files.readAllLines(file, StandardCharsets.UTF_8) : List.of();
        Set<String> removed = new LinkedHashSet<>(frozen);
        current.forEach(removed::remove);
        Set<String> added = new LinkedHashSet<>(current);
        frozen.forEach(added::remove);
        if (removed.isEmpty() && added.isEmpty()) {
            return;
        }
        StringBuilder msg = new StringBuilder("API publique différente de " + file + "\n");
        if (!removed.isEmpty()) {
            msg.append("\nRetiré ou modifié (incompatible : interdit avant une v2) :\n");
            removed.forEach(l -> msg.append("  - ").append(l).append('\n'));
        }
        if (!added.isEmpty()) {
            msg.append("\nAjouté (compatible) :\n");
            added.forEach(l -> msg.append("  + ").append(l).append('\n'));
        }
        msg.append("\nSi c'est voulu : ./gradlew apiDump, puis commiter le fichier.");
        System.err.println(msg);
        System.exit(1);
    }

    static List<String> signatures(Path classes) throws IOException, ClassNotFoundException {
        List<String> names = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(classes)) {
            walk.filter(p -> p.toString().endsWith(".class")).forEach(p -> {
                String rel = classes.relativize(p).toString().replace('\\', '/');
                if (!rel.endsWith("package-info.class") && !rel.endsWith("module-info.class")) {
                    names.add(rel.substring(0, rel.length() - ".class".length()).replace('/', '.'));
                }
            });
        }
        TreeSet<String> out = new TreeSet<>();
        try (URLClassLoader loader = new URLClassLoader(new URL[] {classes.toUri().toURL()}, ApiSignatures.class.getClassLoader())) {
            for (String name : names) {
                Class<?> c = Class.forName(name, false, loader);
                if (!visible(c)) {
                    continue;
                }
                String type = c.getName().replace('$', '.');
                out.add(type + " : " + header(c));
                boolean extensible = !Modifier.isFinal(c.getModifiers()) && !c.isEnum() && !c.isRecord();
                for (Field f : c.getDeclaredFields()) {
                    if (member(f.getModifiers(), extensible) && !f.isSynthetic()) {
                        out.add(type + " : field " + Modifier.toString(f.getModifiers()) + " " + f.getGenericType().getTypeName() + " " + f.getName());
                    }
                }
                for (Constructor<?> k : c.getDeclaredConstructors()) {
                    if (member(k.getModifiers(), extensible) && !k.isSynthetic()) {
                        out.add(type + " : " + k.toGenericString().replace(c.getName(), "<init>"));
                    }
                }
                for (Method m : c.getDeclaredMethods()) {
                    if (member(m.getModifiers(), extensible) && !m.isSynthetic() && !m.isBridge()) {
                        out.add(type + " : " + m.toGenericString().replace(c.getName() + ".", ""));
                    }
                }
            }
        }
        return new ArrayList<>(out);
    }

    private static boolean visible(Class<?> c) {
        for (Class<?> k = c; k != null; k = k.getDeclaringClass()) {
            if (!Modifier.isPublic(k.getModifiers()) || k.isAnonymousClass() || k.isLocalClass() || k.isSynthetic()) {
                return false;
            }
        }
        return true;
    }

    private static boolean member(int modifiers, boolean extensible) {
        return Modifier.isPublic(modifiers) || (extensible && Modifier.isProtected(modifiers));
    }

    private static String header(Class<?> c) {
        String kind = c.isAnnotation() ? "@interface" : c.isInterface() ? "interface" : c.isEnum() ? "enum" : c.isRecord() ? "record" : "class";
        int mods = c.getModifiers() & ~Modifier.INTERFACE & (c.isInterface() ? ~Modifier.ABSTRACT : ~0);
        StringBuilder h = new StringBuilder((Modifier.toString(mods) + " " + kind).trim());
        if (c.getGenericSuperclass() != null && c.getSuperclass() != Object.class && !c.isEnum() && !c.isRecord()) {
            h.append(" extends ").append(c.getGenericSuperclass().getTypeName());
        }
        if (c.getGenericInterfaces().length > 0) {
            h.append(c.isInterface() ? " extends " : " implements ");
            List<String> names = new ArrayList<>();
            for (var i : c.getGenericInterfaces()) {
                names.add(i.getTypeName());
            }
            h.append(String.join(", ", names));
        }
        return h.toString();
    }

    private ApiSignatures() {
    }
}
