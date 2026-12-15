plugins {
    id("net.neoforged.moddev")
    id("ksmc.bridge")
}

// Minecraft 26.x : Java 25, noms officiels Mojang (code partagé avec Fabric).
tasks.withType<JavaCompile>().configureEach {
    options.release = 25
}

neoForge {
    version = "26.3.0.83"
}

sourceSets.main {
    java.srcDir("../ksmc-bridge-vanilla/src/main/java")
    resources.srcDir("../ksmc-bridge-vanilla/src/main/resources")
}

dependencies {
    implementation(project(":ksmc-bridge-common"))
    shadow(project(":ksmc-bridge-common"))
}

tasks.named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar") {
    configurations = listOf(project.configurations.getByName("shadow"))
}

// Mod qui contrôle le bridge dans un vrai serveur, lancé par :ksmc-e2e:moddedTest.
val servertest: SourceSet = sourceSets.create("servertest") {
    java.srcDir("../ksmc-bridge-vanilla/src/servertest/java")
    compileClasspath += sourceSets.main.get().compileClasspath
}
val servertestJar = tasks.register<Jar>("servertestJar") {
    archiveClassifier = "servertest"
    from(servertest.output)
}
tasks.check { dependsOn(servertestJar) }
val servertestMods: Configuration = configurations.create("servertestMods") { isCanBeResolved = false }
artifacts { add(servertestMods.name, servertestJar) }
