plugins {
    id("ksmc.java21")
    application
}

dependencies {
    implementation(project(":ksmc-api"))
    implementation(project(":ksmc-wire"))
    implementation(project(":ksmc-messaging-nats"))
    implementation(libs.josdk)
    implementation(libs.javalin)
    implementation(libs.jnats)
    // jnats tire bcprov-lts8on, qui duplique les classes de bcprov-jdk18on (utilisé par fabric8) : une seule variante.
    implementation(libs.bcprov)
    implementation(libs.logback)
    implementation(libs.jgit)
    implementation(libs.commons.compress)
    // Règles horaires de l'autoscaling (cron Unix + fuseau).
    implementation(libs.cron.utils)
    // Hachage des mots de passe (argon2id).
    implementation(libs.password4j)
    // Métriques Prometheus (/metrics).
    implementation(libs.micrometer.prometheus)
    // Traçage OpenTelemetry (désactivé par défaut) : export OTLP par le client HTTP du JDK, sans OkHttp.
    implementation(libs.opentelemetry.api)
    implementation(libs.opentelemetry.autoconfigure)
    implementation(libs.opentelemetry.otlp) { exclude(group = "io.opentelemetry", module = "opentelemetry-exporter-sender-okhttp") }
    implementation(libs.opentelemetry.sender.jdk)
    testImplementation(libs.opentelemetry.sdk.testing)
    testImplementation(libs.fabric8.server.mock)
    testImplementation(libs.testcontainers)
}

application {
    mainClass = "io.ksmc.controller.KsmcController"
}

// JARs des bridges servis aux services (copiés dans /opt/ksmc/bridges de l'image).
val bridges by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}
dependencies {
    for (bridge in listOf("velocity", "bungee", "bukkit", "fabric", "neoforge")) {
        bridges(project(mapOf("path" to ":ksmc-bridge-$bridge", "configuration" to "shadowRuntimeElements")))
    }
}
// Modules intégrés (copiés dans /opt/ksmc/modules de l'image, installés par `builtinModules` du chart).
val builtinModules by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}
dependencies {
    builtinModules(project(":ksmc-module-permissions"))
    builtinModules(project(":ksmc-module-signs"))
    builtinModules(project(":ksmc-module-sanctions"))
    builtinModules(project(":ksmc-module-queue"))
    builtinModules(project(":ksmc-module-tablist"))
    builtinModules(project(":ksmc-module-party"))
}
distributions {
    main {
        contents {
            from(builtinModules) { into("modules") }
            from(bridges) {
                into("bridges")
                // ksmc-bridge-velocity-1.0.0-rc.3.jar → ksmc-bridge-velocity.jar (nom attendu par BridgeArtifacts), quelle que soit la version
                val suffix = "-${project.version}.jar"
                rename { name -> if (name.endsWith(suffix)) name.removeSuffix(suffix) + ".jar" else name }
            }
        }
    }
}

configurations.all {
    exclude(group = "org.bouncycastle", module = "bcprov-lts8on")
}

// Les serveurs ne reçoivent leur bridge que sous ce nom exact : échouer au build plutôt qu'en production.
val bridgeJars = listOf("velocity", "bungee", "bukkit", "fabric", "neoforge").map { "ksmc-bridge-$it.jar" }
tasks.named<Sync>("installDist") {
    doLast {
        val dir = destinationDir.resolve("bridges")
        val missing = bridgeJars.filterNot { dir.resolve(it).isFile }
        if (missing.isNotEmpty()) {
            throw GradleException("Bridges absents de la distribution : $missing (présents : ${dir.list()?.sorted()})")
        }
    }
}

// Dashboard web servi sur / (ressources classpath /dashboard).
val dashboard by configurations.creating {
    isCanBeConsumed = false
}
dependencies {
    dashboard(project(mapOf("path" to ":dashboard", "configuration" to "dist")))
}
tasks.processResources {
    from(dashboard) { into("dashboard") }
}
