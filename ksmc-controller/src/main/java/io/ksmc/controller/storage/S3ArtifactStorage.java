package io.ksmc.controller.storage;

import io.ksmc.api.spi.ArtifactStorage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/** {@link ArtifactStorage} sur un stockage compatible S3. Les gros fichiers partent en plusieurs parties, chacune réessayée. */
public final class S3ArtifactStorage implements ArtifactStorage {
    /** 10 000 parties au plus : fichiers jusqu'à 160 Go. Une partie est gardée en mémoire pendant son envoi. */
    private static final int PART_SIZE = 16 * 1024 * 1024;
    private static final int ATTEMPTS = 4;
    private static final String NO_CONTENT = S3Signer.sha256(new byte[0]);

    private final S3Config config;
    private final Clock clock;
    private final int partSize;
    private final Duration retryDelay;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10)).build();

    public S3ArtifactStorage(S3Config config, Clock clock) {
        this(config, clock, PART_SIZE, Duration.ofSeconds(1));
    }

    S3ArtifactStorage(S3Config config, Clock clock, int partSize, Duration retryDelay) {
        this.config = config;
        this.clock = clock;
        this.partSize = partSize;
        this.retryDelay = retryDelay;
    }

    /** Réponse en erreur du stockage. */
    static final class S3Exception extends IOException {
        private static final long serialVersionUID = 1L;
        private final int status;

        S3Exception(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    // ---- Requêtes ------------------------------------------------------------------------------

    private HttpResponse<InputStream> send(String method, String key, Map<String, String> query, byte[] body, int length)
            throws IOException {
        SortedMap<String, String> sorted = new TreeMap<>(query);
        String path = "/" + S3Signer.encode(config.bucket()) + (key == null ? "" : "/"
                + Arrays.stream((config.prefix() + key).split("/")).map(S3Signer::encode).collect(Collectors.joining("/")));
        String base = config.endpoint().getScheme() + "://" + config.endpoint().getRawAuthority();
        URI uri = URI.create(base + path + (sorted.isEmpty() ? "" : "?" + S3Signer.query(sorted)));
        for (int attempt = 1; ; attempt++) {
            HttpRequest.Builder request = HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(10)).method(method,
                    length == 0 ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body, 0, length));
            S3Signer.sign(config, method, uri, sorted, length == 0 ? NO_CONTENT : S3Signer.sha256(body, length), clock.instant())
                    .forEach(request::header);
            IOException failure;
            try {
                HttpResponse<InputStream> r = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
                if (r.statusCode() / 100 == 2) {
                    return r;
                }
                failure = error(method, r);
                if (r.statusCode() < 500 && r.statusCode() != 429) {
                    throw failure;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrompu", e);
            } catch (S3Exception e) {
                throw e;
            } catch (IOException e) {
                failure = e;
            }
            if (attempt == ATTEMPTS) {
                throw failure;
            }
            pause(retryDelay.multipliedBy(1L << (attempt - 1)));
        }
    }

    private static void pause(Duration d) throws IOException {
        try {
            Thread.sleep(d);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrompu", e);
        }
    }

    private S3Exception error(String method, HttpResponse<InputStream> r) throws IOException {
        String text;
        try (InputStream in = r.body()) {
            text = new String(in.readNBytes(4096), StandardCharsets.UTF_8);
        }
        String detail = "";
        try {
            Element e = xml(text.getBytes(StandardCharsets.UTF_8)).getDocumentElement();
            detail = " " + text(e, "Code") + " " + text(e, "Message");
        } catch (IOException e) {
            // réponse sans corps (HEAD) ou qui n'est pas du XML : le statut suffit
        }
        return new S3Exception(r.statusCode(), "S3 " + method + " " + config.bucket() + " : HTTP " + r.statusCode() + detail);
    }

    private byte[] bytes(String method, String key, Map<String, String> query, byte[] body) throws IOException {
        try (InputStream in = send(method, key, query, body, body.length).body()) {
            return in.readAllBytes();
        }
    }

    private static Document xml(byte[] content) throws IOException {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            var builder = f.newDocumentBuilder();
            builder.setErrorHandler(null);
            return builder.parse(new ByteArrayInputStream(content));
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException("réponse S3 illisible", e);
        }
    }

    /** Texte du premier descendant de ce nom, ou vide. */
    private static String text(Element parent, String name) {
        NodeList found = parent.getElementsByTagName(name);
        return found.getLength() == 0 ? "" : found.item(0).getTextContent();
    }

    // ---- ArtifactStorage -----------------------------------------------------------------------

    @Override
    public Optional<InputStream> open(String key) throws IOException {
        try {
            return Optional.of(send("GET", ArtifactStorage.normalize(key), Map.of(), new byte[0], 0).body());
        } catch (S3Exception e) {
            if (e.status == 404) {
                return Optional.empty();
            }
            throw e;
        }
    }

    @Override
    public void write(String key, InputStream content) throws IOException {
        String k = ArtifactStorage.normalize(key);
        byte[] part = new byte[partSize];
        int length = content.readNBytes(part, 0, partSize);
        if (length < partSize) {
            send("PUT", k, Map.of(), part, length).body().close();
            return;
        }
        String upload = text(xml(bytes("POST", k, Map.of("uploads", ""), new byte[0])).getDocumentElement(), "UploadId");
        boolean complete = false;
        try {
            StringBuilder parts = new StringBuilder("<CompleteMultipartUpload>");
            for (int number = 1; length > 0; number++) {
                HttpResponse<InputStream> r = send("PUT", k, Map.of("partNumber", String.valueOf(number), "uploadId", upload), part, length);
                r.body().close();
                String etag = r.headers().firstValue("ETag").orElseThrow(() -> new IOException("réponse S3 sans ETag"));
                parts.append("<Part><PartNumber>").append(number).append("</PartNumber><ETag>").append(etag.replace("\"", "&quot;"))
                        .append("</ETag></Part>");
                length = content.readNBytes(part, 0, partSize);
            }
            byte[] end = parts.append("</CompleteMultipartUpload>").toString().getBytes(StandardCharsets.UTF_8);
            Element result = xml(bytes("POST", k, Map.of("uploadId", upload), end)).getDocumentElement();
            if (result.getNodeName().equals("Error")) { // S3 peut échouer après avoir répondu 200
                throw new IOException("S3 : " + text(result, "Code") + " " + text(result, "Message"));
            }
            complete = true;
        } finally {
            if (!complete) {
                abort(k, upload);
            }
        }
    }

    /** Sans abandon, les parties envoyées resteraient facturées. */
    private void abort(String key, String upload) {
        try {
            send("DELETE", key, Map.of("uploadId", upload), new byte[0], 0).body().close();
        } catch (IOException e) {
            org.slf4j.LoggerFactory.getLogger(S3ArtifactStorage.class).warn("Envoi S3 incomplet non annulé : {}", e.toString());
        }
    }

    private Optional<HttpResponse<InputStream>> head(String key) throws IOException {
        try {
            HttpResponse<InputStream> r = send("HEAD", ArtifactStorage.normalize(key), Map.of(), new byte[0], 0);
            r.body().close();
            return Optional.of(r);
        } catch (S3Exception e) {
            if (e.status == 404) {
                return Optional.empty();
            }
            throw e;
        }
    }

    @Override
    public boolean exists(String key) throws IOException {
        return head(key).isPresent();
    }

    @Override
    public long size(String key) throws IOException {
        return head(key).map(r -> r.headers().firstValueAsLong("Content-Length").orElse(-1)).orElse(-1L);
    }

    @Override
    public long lastModified(String key) throws IOException {
        return head(key).flatMap(r -> r.headers().firstValue("Last-Modified"))
                .map(d -> ZonedDateTime.parse(d, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()).orElse(-1L);
    }

    @Override
    public void delete(String keyOrPrefix) throws IOException {
        String k = ArtifactStorage.normalize(keyOrPrefix).replaceAll("/+$", "");
        List<String> keys = new ArrayList<>(list(k + "/"));
        keys.add(k);
        for (String key : keys) {
            try {
                send("DELETE", key, Map.of(), new byte[0], 0).body().close();
            } catch (S3Exception e) {
                if (e.status != 404) {
                    throw e;
                }
            }
        }
    }

    @Override
    public List<String> list(String prefix) throws IOException {
        return List.copyOf(sizes(prefix).keySet());
    }

    @Override
    public SortedMap<String, Long> sizes(String prefix) throws IOException {
        SortedMap<String, Long> out = new TreeMap<>();
        Map<String, String> query = new TreeMap<>(Map.of("list-type", "2", "prefix", config.prefix() + (prefix == null ? "" : prefix)));
        while (true) {
            Element page = xml(bytes("GET", null, query, new byte[0])).getDocumentElement();
            NodeList objects = page.getElementsByTagName("Contents");
            for (int i = 0; i < objects.getLength(); i++) {
                Element o = (Element) objects.item(i);
                String key = text(o, "Key");
                if (key.startsWith(config.prefix()) && !key.endsWith("/")) {
                    out.put(key.substring(config.prefix().length()), Long.parseLong(text(o, "Size")));
                }
            }
            String next = text(page, "NextContinuationToken");
            if (!"true".equals(text(page, "IsTruncated")) || next.isEmpty()) {
                return out;
            }
            query.put("continuation-token", next);
        }
    }
}
