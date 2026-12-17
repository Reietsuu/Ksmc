package io.ksmc.controller.backup;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.ksmc.controller.template.Digests;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Archives incrémentales : les fichiers modifiés depuis une archive complète, puis la liste de ceux à reprendre dans celle-ci. Tout est
 * lu et écrit en flux ; seul le fichier en cours de comparaison passe par le disque.
 */
final class IncrementalArchives {
    /** Dernière entrée d'une archive incrémentale : chemins à reprendre dans la complète. {@code .ksmc/} n'est jamais sauvegardé. */
    static final String INDEX = ".ksmc/from-full.json";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int BUFFER = 64 * 1024;

    private IncrementalArchives() {
    }

    interface Producer {
        void writeTo(OutputStream out) throws IOException;
    }

    interface Source {
        Optional<InputStream> open() throws IOException;
    }

    /** Empreinte SHA-256 de chaque fichier d'une archive complète, en JSON. */
    static byte[] sums(InputStream full) throws IOException {
        Map<String, String> out = new TreeMap<>();
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(full, BUFFER))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) {
                if (!e.isDirectory()) {
                    MessageDigest md = Digests.sha256();
                    zip.transferTo(new DigestOutputStream(OutputStream.nullOutputStream(), md));
                    out.put(e.getName(), Digests.hex(md.digest()));
                }
            }
        }
        if (out.isEmpty()) {
            throw new IOException("empty or invalid archive");
        }
        return JSON.writeValueAsBytes(out);
    }

    static Map<String, String> readSums(InputStream in) throws IOException {
        try (in) {
            return JSON.readValue(in, new TypeReference<Map<String, String>>() { });
        }
    }

    /** Réduit l'archive complète {@code content} à ce qui diffère des empreintes {@code base}. */
    static InputStream reduce(InputStream content, Map<String, String> base) throws IOException {
        return pipe(out -> {
            Path spool = Files.createTempFile("ksmc-backup", ".part");
            InputStream raw = new BufferedInputStream(content, BUFFER);
            try {
                Set<String> unchanged = new TreeSet<>();
                boolean empty = true;
                ZipInputStream in = new ZipInputStream(raw);
                ZipOutputStream zip = new ZipOutputStream(out);
                for (ZipEntry e; (e = in.getNextEntry()) != null;) {
                    empty = false;
                    if (e.getName().equals(INDEX)) {
                        continue;
                    }
                    MessageDigest md = Digests.sha256();
                    try (OutputStream file = new DigestOutputStream(Files.newOutputStream(spool), md)) {
                        in.transferTo(file);
                    }
                    if (Digests.hex(md.digest()).equals(base.get(e.getName()))) {
                        unchanged.add(e.getName());
                        continue;
                    }
                    put(zip, e);
                    Files.copy(spool, zip);
                    zip.closeEntry();
                }
                // Lire jusqu'au bout : une connexion coupée doit faire échouer la sauvegarde, pas la raccourcir.
                raw.transferTo(OutputStream.nullOutputStream());
                if (empty) {
                    throw new IOException("empty or invalid archive");
                }
                zip.putNextEntry(new ZipEntry(INDEX));
                zip.write(JSON.writeValueAsBytes(unchanged));
                zip.closeEntry();
                zip.finish();
            } finally {
                Files.deleteIfExists(spool);
            }
        });
    }

    /** Recrée l'archive complète : fichiers de l'incrémentale, puis ceux repris dans {@code full}. */
    static InputStream merge(InputStream incremental, Source full) throws IOException {
        return pipe(out -> {
            ZipOutputStream zip = new ZipOutputStream(out);
            Set<String> wanted = null;
            try (ZipInputStream in = new ZipInputStream(new BufferedInputStream(incremental, BUFFER))) {
                for (ZipEntry e; (e = in.getNextEntry()) != null;) {
                    if (e.getName().equals(INDEX)) {
                        wanted = JSON.readValue(in.readAllBytes(), new TypeReference<HashSet<String>>() { });
                        break;
                    }
                    copy(in, e, zip);
                }
            }
            if (wanted == null) {
                throw new IOException("incremental archive is truncated");
            }
            if (!wanted.isEmpty()) {
                InputStream base = full.open().orElseThrow(() -> new IOException("the full backup it depends on is missing"));
                try (ZipInputStream in = new ZipInputStream(new BufferedInputStream(base, BUFFER))) {
                    for (ZipEntry e; !wanted.isEmpty() && (e = in.getNextEntry()) != null;) {
                        if (wanted.remove(e.getName())) {
                            copy(in, e, zip);
                        }
                    }
                }
                if (!wanted.isEmpty()) {
                    throw new IOException(wanted.size() + " file(s) missing from the full backup");
                }
            }
            zip.finish();
        });
    }

    private static void put(ZipOutputStream zip, ZipEntry from) throws IOException {
        ZipEntry e = new ZipEntry(from.getName());
        if (from.getTime() >= 0) {
            e.setTime(from.getTime());
        }
        zip.putNextEntry(e);
    }

    private static void copy(ZipInputStream in, ZipEntry e, ZipOutputStream zip) throws IOException {
        put(zip, e);
        in.transferTo(zip);
        zip.closeEntry();
    }

    /** Flux alimenté par un autre fil. Une erreur du producteur est rendue au lecteur : jamais une fin de fichier normale. */
    private static InputStream pipe(Producer producer) throws IOException {
        Pipe in = new Pipe();
        PipedOutputStream out = new PipedOutputStream(in);
        in.producer = Thread.ofPlatform().daemon().name("ksmc-backup-archive").start(() -> {
            try (OutputStream buffered = new BufferedOutputStream(out, BUFFER)) {
                producer.writeTo(buffered);
                buffered.flush();
                in.complete = true;
            } catch (IOException | RuntimeException e) {
                in.error = e;
            }
        });
        return in;
    }

    private static final class Pipe extends PipedInputStream {
        volatile Throwable error;
        volatile boolean complete;
        Thread producer;

        Pipe() {
            super(BUFFER);
        }

        private int end(int read) throws IOException {
            if (read < 0 && !complete) {
                try {
                    producer.join();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                if (!complete) {
                    throw new IOException(error == null ? "interrupted" : error.getMessage(), error);
                }
            }
            return read;
        }

        @Override
        public synchronized int read() throws IOException {
            return end(super.read());
        }

        @Override
        public synchronized int read(byte[] b, int off, int len) throws IOException {
            return end(super.read(b, off, len));
        }
    }
}
