plugins {
    id("net.fabricmc.fabric-loom")
    id("ksmc.bridge")
}

// Minecraft 26.x : non obfusqué, Java 25 ; pas de mappings.
val minecraftVersion = "26.3"
val minecraftLine = "26.1"
val luckoPermissions = "me.lucko:fabric-permissions-api:0.7.2"
tasks.withType<JavaCompile>().configureEach {
    options.release = 25
}

sourceSets.main {
    java.srcDir("../ksmc-bridge-vanilla/src/main/java")
    resources.srcDir("../ksmc-bridge-vanilla/src/main/resources")
}

dependencies {
    minecraft("com.mojang:minecraft:$minecraftVersion")
    implementation("net.fabricmc:fabric-loader:0.19.5")
    implementation("net.fabricmc.fabric-api:fabric-api:0.163.0+$minecraftVersion")
    compileOnly(luckoPermissions) { isTransitive = false }
    implementation(project(":ksmc-bridge-common"))
    shadow(project(":ksmc-bridge-common"))
}

tasks.named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar") {
    configurations = listOf(project.configurations.getByName("shadow"))
}

tasks.processResources {
    inputs.property("minecraft", minecraftLine)
    filesMatching("fabric.mod.json") { expand("minecraft" to minecraftLine) }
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
dependencies {
    add(servertestMods.name, luckoPermissions) { isTransitive = false }
}
artifacts { add(servertestMods.name, servertestJar) }
