// Module intégré « sanctions » : embarqué dans l'image du controller (/opt/ksmc/modules/sanctions.jar).
plugins {
    id("ksmc.java21")
}

description = "Module Ksmc des bannissements et mutes"

dependencies {
    // Fournie par le controller à l'exécution.
    compileOnly(project(":ksmc-api"))
    testImplementation(project(":ksmc-api"))
}

tasks.jar {
    archiveFileName = "sanctions.jar"
}
