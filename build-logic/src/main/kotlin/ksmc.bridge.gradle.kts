// Bridges (plugins/mods) : JAR autonome avec dépendances relocalisées pour éviter les conflits avec le serveur.
plugins {
    id("ksmc.java-base")
    id("com.gradleup.shadow")
}

configurations.all {
    exclude(group = "org.bouncycastle")
}

tasks.named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar") {
    archiveClassifier = ""
    relocate("io.nats", "io.ksmc.lib.nats")
    relocate("com.google.gson", "io.ksmc.lib.gson")
    exclude("META-INF/versions/**", "module-info.class", "META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA")
    mergeServiceFiles()
}
tasks.named("jar") { enabled = false }
tasks.named("assemble") { dependsOn("shadowJar") }

// Version des descripteurs de plugin/mod : celle du build (-PksmcVersion à la release), pas une valeur écrite à la main.
val bridgeVersion = project.version.toString()
tasks.named<ProcessResources>("processResources") {
    inputs.property("ksmcVersion", bridgeVersion)
    filesMatching(listOf("plugin.yml", "fabric.mod.json", "META-INF/neoforge.mods.toml")) {
        filter { line -> line.replace("@ksmcVersion@", bridgeVersion) }
    }
}
// Velocity lit la version dans l'annotation @Plugin, qui demande une constante : classe générée avant la compilation.
val bridgeVersionSource = layout.buildDirectory.dir("generated/sources/ksmcVersion")
val generateBridgeVersion = tasks.register("generateBridgeVersion") {
    inputs.property("ksmcVersion", bridgeVersion)
    outputs.dir(bridgeVersionSource)
    doLast {
        val file = bridgeVersionSource.get().file("io/ksmc/bridge/BridgeVersion.java").asFile
        file.parentFile.mkdirs()
        file.writeText("package io.ksmc.bridge;\n\n/** Version du bridge, générée par le build. */\npublic final class BridgeVersion {\n"
                + "    public static final String VERSION = \"$bridgeVersion\";\n\n    private BridgeVersion() {}\n}\n")
    }
}
extensions.getByType<SourceSetContainer>().named("main") { java.srcDir(generateBridgeVersion) }
