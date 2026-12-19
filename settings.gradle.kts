// CI : miroir de Maven Central (KSMC_MAVEN_MIRROR) essayé d'abord, Maven Central limitant les requêtes des runners (429).
pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        System.getenv("KSMC_MAVEN_MIRROR")?.let { maven(it) { name = "centralMirror" } }
        mavenCentral()
        maven("https://maven.fabricmc.net/") { content { includeGroupAndSubgroups("net.fabricmc") } }
        maven("https://maven.neoforged.net/releases/") { content { includeGroupAndSubgroups("net.neoforged") } }
    }
    plugins {
        id("net.fabricmc.fabric-loom") version "1.19.1"
        id("net.neoforged.moddev") version "2.0.148"
    }
}

dependencyResolutionManagement {
    repositories {
        System.getenv("KSMC_MAVEN_MIRROR")?.let { maven(it) { name = "centralMirror" } }
        mavenCentral()
        maven("https://repo.papermc.io/repository/maven-public/") {
            content {
                includeGroup("com.velocitypowered")
                includeGroup("net.md-5")
                includeGroup("io.papermc.paper")
            }
        }
        maven("https://hub.spigotmc.org/nexus/content/repositories/snapshots/") {
            content {
                includeGroup("org.spigotmc")
                includeGroup("org.bukkit")
            }
        }
        // Seulement là : chercher Vault sur Maven Central d'abord échoue quand il limite les requêtes (429).
        exclusiveContent {
            forRepository { maven("https://jitpack.io") }
            filter { includeGroup("com.github.MilkBowl") }
        }
        maven("https://libraries.minecraft.net/") {
            content { includeGroup("com.mojang") }
        }
        maven("https://oss.sonatype.org/content/repositories/snapshots/") {
            content { includeGroup("net.md-5") }
        }
    }
}

rootProject.name = "ksmc"

include(
    "ksmc-api",
    "ksmc-apicheck",
    "ksmc-wire",
    "ksmc-wrapper",
    "ksmc-messaging-nats",
    "ksmc-plugin-api",
    "ksmc-client",
    "ksmc-bridge-common",
    "ksmc-bridge-velocity",
    "ksmc-bridge-bungee",
    "ksmc-bridge-bukkit",
    "ksmc-bridge-fabric",
    "ksmc-bridge-neoforge",
    "ksmc-controller",
    "ksmc-module-permissions",
    "ksmc-module-signs",
    "ksmc-module-sanctions",
    "ksmc-module-queue",
    "ksmc-module-tablist",
    "ksmc-module-party",
    "ksmc-cli",
    "ksmc-e2e",
    "dashboard",
)
