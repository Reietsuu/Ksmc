plugins {
    id("ksmc.java21")
}

dependencies {
    testImplementation(project(":ksmc-api"))
    testImplementation(project(":ksmc-messaging-nats"))
    testImplementation(project(":ksmc-client"))
    testImplementation(libs.logback)
}

// Les tests e2e ne tournent que sur demande explicite (cluster requis) : ./gradlew :ksmc-e2e:test -Pe2e
tasks.test {
    enabled = project.hasProperty("e2e")
    // Répartition entre machines (scripts/e2e-kind.sh --part) : classes à garder ou à écarter, séparées par des virgules.
    fun classes(property: String) = (project.findProperty(property) as String?).orEmpty().split(",").filter { it.isNotBlank() }
    filter {
        classes("e2eOnly").forEach { includeTestsMatching("io.ksmc.e2e.$it") }
        classes("e2eExcept").forEach { excludeTestsMatching("io.ksmc.e2e.$it") }
    }
    systemProperty("ksmc.namespace", System.getenv("KSMC_NAMESPACE") ?: "ksmc")
    systemProperty("ksmc.examples", rootProject.file("examples").absolutePath)
    // Les scripts lancent Gradle en -q : afficher quand même le nom et la cause des scénarios en échec.
    testLogging.quiet {
        events("passed", "skipped", "failed", "standard_error")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// Bridges Fabric et NeoForge dans de vrais serveurs, sans cluster (Docker requis pour NATS) : ./gradlew :ksmc-e2e:moddedTest
val modded: SourceSet = sourceSets.create("modded")
val moddedMods = listOf("fabric", "neoforge").associateWith { loader ->
    configurations.create("${loader}Mods") { isCanBeConsumed = false }
}
dependencies {
    val moddedImplementation = modded.implementationConfigurationName
    moddedImplementation(project(":ksmc-api"))
    moddedImplementation(project(":ksmc-messaging-nats"))
    // versions et téléchargements choisis par le même code qu'en production
    moddedImplementation(project(":ksmc-controller"))
    moddedImplementation(platform(libs.junit.bom))
    moddedImplementation(libs.junit.jupiter)
    moddedImplementation(libs.assertj)
    moddedImplementation(libs.testcontainers)
    moddedImplementation(libs.logback)
    modded.runtimeOnlyConfigurationName("org.junit.platform:junit-platform-launcher")
    for ((loader, mods) in moddedMods) {
        val bridge = project(mapOf("path" to ":ksmc-bridge-$loader", "configuration" to "shadowRuntimeElements")) as ModuleDependency
        add(mods.name, bridge.apply { isTransitive = false })
        add(mods.name, project(mapOf("path" to ":ksmc-bridge-$loader", "configuration" to "servertestMods")))
    }
}
tasks.register<Test>("moddedTest") {
    testClassesDirs = modded.output.classesDirs
    classpath = modded.runtimeClasspath
    val mods: Map<String, FileCollection> = moddedMods
    mods.values.forEach { inputs.files(it) }
    val work = layout.buildDirectory.dir("modded-servers").get().asFile
    doFirst {
        systemProperty("ksmc.modded.dir", work.absolutePath)
        mods.forEach { (loader, files) -> systemProperty("ksmc.modded.mods.$loader", files.asPath) }
    }
    // les dernières versions publiées changent sans que le code change
    outputs.upToDateWhen { false }
    testLogging.quiet {
        events("passed", "skipped", "failed", "standard_out")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
tasks.check { dependsOn(modded.classesTaskName) }

// Essai de charge, lancé par scripts/load-kind.sh : un vrai bridge par service simulé.
val load: SourceSet = sourceSets.create("load")
dependencies {
    "loadImplementation"(project(":ksmc-api"))
    "loadImplementation"(project(":ksmc-bridge-common"))
    "loadImplementation"(project(":ksmc-messaging-nats"))
    "loadImplementation"(libs.logback)
}
tasks.register<JavaExec>("loadTest") {
    classpath = load.runtimeClasspath
    mainClass = "io.ksmc.load.LoadTest"
    maxHeapSize = "3g"
}
tasks.check { dependsOn(load.classesTaskName) }
