package io.ksmc.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client de l'API REST du controller Ksmc ({@code /api/v1}), utilisable de Java 8 à Java 21 et plus.
 *
 * <pre>{@code
 * KsmcClient ksmc = KsmcClient.builder("http://localhost:8080").token("ksmc_...").build();
 * for (JsonObject s : ksmc.services().listAll()) {
 *     System.out.println(KsmcJson.name(s) + " " + KsmcJson.phase(s));
 * }
 * ksmc.services().command("lobby-1", "say Bonjour");
 * ksmc.players().sendToTask("Notch", "bedwars");
 * }</pre>
 *
 * Un client est thread-safe et se partage : la session (connexion par nom et mot de passe) est ouverte à la première
 * requête et renouvelée automatiquement. Les erreurs de l'API sont levées en {@link KsmcApiException}, les autres échecs
 * (réseau...) en {@link KsmcException}.
 */
public final class KsmcClient implements AutoCloseable {
    static final String API = "/api/v1";

    private final String base;
    private final Transport transport;
    private final int timeoutMillis;
    private final String user;
    private final String password;
    private final Object sessionLock = new Object();
    private volatile String accessToken;
    private volatile String refreshToken;
    private final Set<AutoCloseable> open = Collections.newSetFromMap(new ConcurrentHashMap<AutoCloseable, Boolean>());

    private final Services services = new Services(this);
    private final Tasks tasks = new Tasks(this);
    private final Templates templates = new Templates(this);
    private final Resources groups = new Resources(this, "groups");
    private final Modules modules = new Modules(this);
    private final Software software = new Software(this);
    private final Players players = new Players(this);
    private final Auth auth = new Auth(this);
    private final Accounts accounts = new Accounts(this);
    private final Roles roles = new Roles(this);
    private final Backups backups = new Backups(this);
    private final Events events = new Events(this);
    private final Admin admin = new Admin(this);

    private KsmcClient(Builder b) {
        String url = b.url;
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        base = url;
        transport = b.transport != null ? b.transport : defaultTransport((int) b.connectTimeout.toMillis());
        timeoutMillis = (int) b.timeout.toMillis();
        user = b.user;
        password = b.password;
        accessToken = b.token;
    }

    /** {@code url} : adresse du controller, par exemple {@code http://localhost:8080}. */
    public static Builder builder(String url) {
        return new Builder(url);
    }

    // ---- Parties de l'API -----------------------------------------------------------------------

    /** Services : ressources, démarrage, arrêt, commandes, logs, console, sauvegardes, snapshots. */
    public Services services() {
        return services;
    }

    /** Tasks : ressources, maintenance, démarrage de services en plus. */
    public Tasks tasks() {
        return tasks;
    }

    /** Templates : ressources, fichiers, archives. */
    public Templates templates() {
        return templates;
    }

    /** Groupes de services. */
    public Resources groups() {
        return groups;
    }

    /** Modules du controller. */
    public Modules modules() {
        return modules;
    }

    /** Définitions de logiciels et JAR envoyés. */
    public Software software() {
        return software;
    }

    /** Joueurs connectés et actions sur eux. */
    public Players players() {
        return players;
    }

    /** Connexion, mot de passe, jetons d'API. */
    public Auth auth() {
        return auth;
    }

    /** Comptes du dashboard et de l'API. */
    public Accounts accounts() {
        return accounts;
    }

    /** Rôles et permissions. */
    public Roles roles() {
        return roles;
    }

    /** Sauvegardes du réseau entier. */
    public Backups backups() {
        return backups;
    }

    /** Événements du cloud en temps réel. */
    public Events events() {
        return events;
    }

    /** Journal d'audit, niveaux de log, permissions, description de l'API. */
    public Admin admin() {
        return admin;
    }

    /** Adresse du controller, sans {@code /} final. */
    public String baseUrl() {
        return base;
    }

    // ---- Appel libre ----------------------------------------------------------------------------

    /**
     * Appel quelconque, par exemple une route d'un module : {@code request("GET", "/api/v1/modules/shop/items", null, null)}.
     * {@code path} commence par {@code /}. Renvoie le JSON de la réponse ({@code JsonNull} si elle est vide), ou une
     * {@code JsonPrimitive} texte si elle n'est pas en JSON.
     */
    public JsonElement request(String method, String path, Map<String, String> query, JsonElement body) {
        try (Transport.Response r = exchange(method, path, query, jsonBody(body), true, timeoutMillis)) {
            return parse(r);
        } catch (IOException e) {
            throw io(method, path, e);
        }
    }

    /** Ferme les flux encore ouverts (événements, consoles). */
    @Override
    public void close() {
        for (AutoCloseable c : open.toArray(new AutoCloseable[0])) {
            try {
                c.close();
            } catch (Exception ignored) {
                // fermeture au mieux
            }
        }
        open.clear();
    }

    // ---- Interne : appels -----------------------------------------------------------------------

    JsonElement call(String method, String path, Map<String, String> query, JsonElement body) {
        return request(method, path, query, body);
    }

    JsonObject object(String method, String path, Map<String, String> query, JsonElement body) {
        JsonElement e = call(method, path, query, body);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
    }

    String text(String method, String path, Map<String, String> query) {
        try (Transport.Response r = exchange(method, path, query, null, true, timeoutMillis)) {
            return new String(readAll(r.body), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw io(method, path, e);
        }
    }

    /** Réponse brute (téléchargement) : le flux doit être fermé par l'appelant. */
    InputStream download(String path, Map<String, String> query) {
        try {
            return exchange("GET", path, query, null, true, 0).body;
        } catch (IOException e) {
            throw io("GET", path, e);
        }
    }

    JsonObject upload(String method, String path, Map<String, String> query, Body body) {
        try (Transport.Response r = exchange(method, path, query, body, true, 0)) {
            JsonElement e = parse(r);
            return e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
        } catch (IOException e) {
            throw io(method, path, e);
        }
    }

    /** Requête sans corps JSON avec en-têtes en plus (If-Match, Cookie...). */
    JsonObject withHeaders(String method, String path, JsonElement body, Map<String, String> headers) {
        try (Transport.Response r = exchange(method, path, null, jsonBody(body), headers, true, timeoutMillis)) {
            JsonElement e = parse(r);
            return e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
        } catch (IOException e) {
            throw io(method, path, e);
        }
    }

    Transport.Response exchange(String method, String path, Map<String, String> query, Body body, boolean auth,
            int timeout) throws IOException {
        return exchange(method, path, query, body, Collections.<String, String>emptyMap(), auth, timeout);
    }

    Transport.Response exchange(String method, String path, Map<String, String> query, Body body,
            Map<String, String> extra, boolean auth, int timeout) throws IOException {
        String url = url(path, query);
        String token = auth ? token() : null;
        Transport.Response r = transport.send(method, url, headers(token, body, extra), body, timeout);
        if (r.status == 401 && auth && canRenew()) {
            r.close();
            token = renew(token);
            r = transport.send(method, url, headers(token, body, extra), body, timeout);
        }
        if (r.status >= 400) {
            try {
                throw error(r);
            } finally {
                r.close();
            }
        }
        return r;
    }

    Transport transport() {
        return transport;
    }

    void track(AutoCloseable c) {
        open.add(c);
    }

    void untrack(AutoCloseable c) {
        open.remove(c);
    }

    String url(String path, Map<String, String> query) {
        StringBuilder sb = new StringBuilder(base).append(path);
        if (query != null) {
            char sep = path.indexOf('?') < 0 ? '?' : '&';
            for (Map.Entry<String, String> q : query.entrySet()) {
                if (q.getValue() != null) {
                    sb.append(sep).append(encode(q.getKey())).append('=').append(encode(q.getValue()));
                    sep = '&';
                }
            }
        }
        return sb.toString();
    }

    Map<String, String> headers(String token, Body body, Map<String, String> extra) {
        Map<String, String> h = new LinkedHashMap<String, String>();
        h.put("Accept", "application/json, */*");
        if (token != null) {
            h.put("Authorization", "Bearer " + token);
        }
        if (body != null) {
            h.put("Content-Type", body.contentType());
        }
        h.putAll(extra);
        return h;
    }

    // ---- Interne : session ----------------------------------------------------------------------

    /** Jeton courant ; connexion d'abord si le client a des identifiants et pas encore de session. */
    String token() throws IOException {
        String t = accessToken;
        if (t == null && user != null) {
            synchronized (sessionLock) {
                if (accessToken == null) {
                    login();
                }
                t = accessToken;
            }
        }
        return t;
    }

    private boolean canRenew() {
        return refreshToken != null || user != null;
    }

    /** Nouvelle session après un 401 ; un autre thread a pu la renouveler entre-temps. */
    private String renew(String rejected) throws IOException {
        synchronized (sessionLock) {
            if (accessToken != null && !accessToken.equals(rejected)) {
                return accessToken;
            }
            if (refreshToken != null) {
                JsonObject body = new JsonObject();
                body.addProperty("refreshToken", refreshToken);
                try (Transport.Response r = transport.send("POST", url(API + "/auth/refresh", null),
                        headers(null, jsonBody(body), Collections.<String, String>emptyMap()), jsonBody(body),
                        timeoutMillis)) {
                    if (r.status == 200) {
                        session(parse(r).getAsJsonObject());
                        return accessToken;
                    }
                }
                refreshToken = null;
            }
            if (user == null) {
                return rejected;
            }
            login();
            return accessToken;
        }
    }

    private void login() throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("username", user);
        body.addProperty("password", password);
        try (Transport.Response r = exchange("POST", API + "/auth/login", null, jsonBody(body), false, timeoutMillis)) {
            session(parse(r).getAsJsonObject());
        }
    }

    /** Remplace la session par celle d'une réponse ({@code accessToken}, {@code refreshToken}). */
    void session(JsonObject s) {
        synchronized (sessionLock) {
            if (s.has("accessToken")) {
                accessToken = s.get("accessToken").getAsString();
            }
            if (s.has("refreshToken") && !s.get("refreshToken").isJsonNull()) {
                refreshToken = s.get("refreshToken").getAsString();
            }
        }
    }

    // ---- Interne : utilitaires ------------------------------------------------------------------

    static Body jsonBody(JsonElement body) {
        return body == null ? null : Body.of(body.toString().getBytes(StandardCharsets.UTF_8))
                .withContentType("application/json");
    }

    static JsonElement parse(Transport.Response r) throws IOException {
        byte[] bytes = readAll(r.body);
        if (bytes.length == 0) {
            return JsonNull.INSTANCE;
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        String type = r.header("Content-Type");
        if (type != null && !type.contains("json")) {
            return new com.google.gson.JsonPrimitive(text);
        }
        try {
            return JsonParser.parseString(text);
        } catch (RuntimeException e) {
            return new com.google.gson.JsonPrimitive(text);
        }
    }

    static KsmcApiException error(Transport.Response r) throws IOException {
        String text = new String(readAll(r.body), StandardCharsets.UTF_8);
        try {
            JsonElement e = JsonParser.parseString(text);
            if (e.isJsonObject() && e.getAsJsonObject().has("code")) {
                JsonObject o = e.getAsJsonObject();
                JsonElement details = o.get("details");
                return new KsmcApiException(r.status, o.get("code").getAsString(),
                        o.has("message") && !o.get("message").isJsonNull() ? o.get("message").getAsString() : "",
                        details != null && details.isJsonObject() ? details.getAsJsonObject() : null);
            }
        } catch (RuntimeException notJson) {
            // corps non JSON (proxy, page d'erreur) : message brut ci-dessous
        }
        return new KsmcApiException(r.status, "Http" + r.status, text.trim(), null);
    }

    static byte[] readAll(InputStream in) throws IOException {
        if (in == null) {
            return new byte[0];
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    static KsmcException io(String method, String path, IOException e) {
        return new KsmcException(method + " " + path + " : " + e.getMessage(), e);
    }

    /** Encodage d'un paramètre ou d'un segment de chemin. */
    static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Chemin d'un fichier de template : chaque segment encodé, les {@code /} gardés. */
    static String encodePath(String path) {
        StringBuilder sb = new StringBuilder();
        for (String part : path.split("/")) {
            if (!part.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append('/');
                }
                sb.append(encode(part));
            }
        }
        return sb.toString();
    }

    /** Paramètres de requête : paires clé, valeur ; les valeurs {@code null} sont omises. */
    static Map<String, String> query(Object... kv) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (kv[i + 1] != null) {
                m.put(String.valueOf(kv[i]), String.valueOf(kv[i + 1]));
            }
        }
        return m;
    }

    private static Transport defaultTransport(int connectTimeoutMillis) {
        try {
            Class.forName("java.net.http.HttpClient");
            Class<?> c = Class.forName("io.ksmc.client.JdkHttpTransport");
            java.lang.reflect.Constructor<?> ctor = c.getDeclaredConstructor(int.class);
            ctor.setAccessible(true);
            return (Transport) ctor.newInstance(connectTimeoutMillis);
        } catch (ReflectiveOperationException | LinkageError e) {
            return new UrlConnectionTransport(connectTimeoutMillis);
        }
    }

    /** Réglages du client. */
    public static final class Builder {
        private final String url;
        private String token;
        private String user;
        private String password;
        private Duration timeout = Duration.ofSeconds(30);
        private Duration connectTimeout = Duration.ofSeconds(10);
        private Transport transport;

        private Builder(String url) {
            if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
                throw new IllegalArgumentException("adresse http(s):// attendue : " + url);
            }
            this.url = url;
        }

        /** Jeton d'API ({@code ksmc_...}, créé dans le dashboard ou par {@code auth().createToken}) ou jeton d'accès. */
        public Builder token(String token) {
            this.token = token;
            return this;
        }

        /** Connexion par nom et mot de passe : session ouverte à la première requête et renouvelée seule. */
        public Builder credentials(String user, String password) {
            this.user = user;
            this.password = password;
            return this;
        }

        /** Délai maximal d'une requête (30 s par défaut) ; ne s'applique pas aux téléchargements ni aux flux. */
        public Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        /** Délai de connexion (10 s par défaut). */
        public Builder connectTimeout(Duration connectTimeout) {
            this.connectTimeout = connectTimeout;
            return this;
        }

        Builder transport(Transport transport) {
            this.transport = transport;
            return this;
        }

        public KsmcClient build() {
            return new KsmcClient(this);
        }
    }
}
