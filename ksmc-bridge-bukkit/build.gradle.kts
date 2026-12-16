plugins {
    id("ksmc.bridge")
}

// API Bukkit 1.8.8 et bytecode Java 8 : un seul JAR de 1.8.8 aux dernières versions de Paper.
tasks.compileJava {
    options.release = 8
}

dependencies {
    implementation(project(":ksmc-bridge-common"))
    compileOnly(libs.spigot.api)
    // API seule, fournie par le plugin Vault du serveur s'il est installé.
    compileOnly(libs.vault.api) { isTransitive = false }
    testImplementation(libs.spigot.api)
    testImplementation(libs.vault.api) { isTransitive = false }
}
