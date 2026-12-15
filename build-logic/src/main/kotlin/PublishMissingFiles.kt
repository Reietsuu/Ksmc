import java.io.File
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.util.Base64
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * Envoie un dépôt Maven local vers GitHub Packages, fichier par fichier. GitHub refuse (409) de remplacer un fichier : un envoi coupé
 * puis repris échouait donc toujours. Ici, un fichier déjà en ligne est ignoré s'il est identique, et fait échouer la tâche sinon.
 */
@DisableCachingByDefault(because = "Envoi réseau")
abstract class PublishMissingFiles : DefaultTask() {
    /** Dépôt Maven local ne contenant que la version à publier. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val staging: DirectoryProperty

    @get:Input
    abstract val url: Property<String>

    @get:Internal
    abstract val user: Property<String>

    @get:Internal
    abstract val token: Property<String>

    /** Premier délai entre deux essais, en millisecondes (doublé à chaque fois). */
    @get:Internal
    abstract val retryDelay: Property<Long>

    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20))
        .followRedirects(HttpClient.Redirect.NEVER).build()

    @TaskAction
    fun publish() {
        if (!token.isPresent) {
            throw GradleException("GITHUB_TOKEN absent : publication impossible")
        }
        val root = staging.get().asFile
        val files = root.walkTopDown().filter { it.isFile }.sortedBy { it.path }.toList()
        val (metadata, artifacts) = files.partition { it.name.startsWith("maven-metadata.xml") }
        for (f in artifacts) {
            val path = f.relativeTo(root).invariantSeparatorsPath
            val content = f.readBytes()
            val status = retrying(path) { put(path, content) }
            if (status == 409) {
                val online = retrying(path) { get(path) }
                if (!content.contentEquals(online)) {
                    throw GradleException("$path est déjà publié avec un autre contenu : utiliser un nouveau numéro de version")
                }
                logger.lifecycle("déjà en ligne : $path")
            }
        }
        // Liste des versions : la seule qui change à chaque publication, donc envoyée en dernier et complétée, jamais remplacée.
        for (f in metadata.filter { it.name == "maven-metadata.xml" }) {
            val path = f.relativeTo(root).invariantSeparatorsPath
            val merged = merge(f, retrying(path) { get(path) })
            if (retrying(path) { put(path, merged) } == 409) {
                logger.lifecycle("liste des versions gérée par le dépôt : $path")
            }
            for ((extension, algorithm) in mapOf("md5" to "MD5", "sha1" to "SHA-1", "sha256" to "SHA-256", "sha512" to "SHA-512")) {
                val sum = MessageDigest.getInstance(algorithm).digest(merged).joinToString("") { "%02x".format(it) }
                retrying("$path.$extension") { put("$path.$extension", sum.toByteArray()) }
            }
        }
    }

    private fun merge(local: File, online: ByteArray?): ByteArray {
        val text = local.readText()
        if (online == null) {
            return text.toByteArray()
        }
        val version = Regex("<version>(.*?)</version>")
        val known = version.findAll(String(online)).map { it.groupValues[1] }.toList()
        val all = (known + version.findAll(text).map { it.groupValues[1] }).distinct()
        return text.replace(Regex("<versions>.*</versions>", RegexOption.DOT_MATCHES_ALL),
            Regex.escapeReplacement(all.joinToString("", "<versions>", "</versions>") { "<version>$it</version>" })).toByteArray()
    }

    private fun request(path: String): HttpRequest.Builder {
        val login = Base64.getEncoder().encodeToString("${user.getOrElse("ksmc")}:${token.get()}".toByteArray())
        return HttpRequest.newBuilder(URI.create(url.get().trimEnd('/') + "/" + path)).timeout(Duration.ofMinutes(2))
            .header("Authorization", "Basic $login")
    }

    /** 2xx ou 409 (fichier déjà présent). */
    private fun put(path: String, content: ByteArray): Int {
        val r = http.send(request(path).PUT(HttpRequest.BodyPublishers.ofByteArray(content)).build(),
            HttpResponse.BodyHandlers.ofString())
        return if (r.statusCode() / 100 == 2 || r.statusCode() == 409) r.statusCode() else throw failure(r.statusCode())
    }

    /** Contenu en ligne, ou `null` s'il n'existe pas. */
    private fun get(path: String): ByteArray? {
        var r = http.send(request(path).build(), HttpResponse.BodyHandlers.ofByteArray())
        if (r.statusCode() / 100 == 3) {
            // Stockage sur un autre domaine, adresse déjà signée : surtout ne pas y envoyer le jeton.
            val target = r.uri().resolve(r.headers().firstValue("Location").orElseThrow { IOException("redirection sans adresse") })
            r = http.send(HttpRequest.newBuilder(target).timeout(Duration.ofMinutes(2)).build(), HttpResponse.BodyHandlers.ofByteArray())
        }
        return when {
            r.statusCode() == 404 -> null
            r.statusCode() / 100 == 2 -> r.body()
            else -> throw failure(r.statusCode())
        }
    }

    /** Erreur passagère (à réessayer) ou refus définitif. */
    private fun failure(status: Int): Exception =
        if (status >= 500 || status == 429 || status == 408) IOException("HTTP $status") else GradleException("HTTP $status")

    private fun <T> retrying(path: String, action: () -> T): T {
        var delay = retryDelay.getOrElse(2000L)
        for (attempt in 1..5) {
            try {
                return action()
            } catch (e: IOException) {
                if (attempt == 5) {
                    throw GradleException("$path : ${e.message} après $attempt essais", e)
                }
                logger.lifecycle("$path : ${e.message ?: e}, nouvel essai")
                Thread.sleep(delay)
                delay *= 2
            } catch (e: GradleException) {
                throw GradleException("$path : ${e.message}", e)
            }
        }
        error("inatteignable")
    }
}
