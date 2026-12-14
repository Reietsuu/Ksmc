// Module intégré « permissions » : embarqué dans l'image du controller (/opt/ksmc/modules/permissions.jar).
plugins {
    id("ksmc.java21")
}

description = "Module Ksmc des permissions des joueurs"

dependencies {
    // Fournie par le controller à l'exécution.
    compileOnly(project(":ksmc-api"))
    testImplementation(project(":ksmc-api"))
}

tasks.jar {
    archiveFileName = "permissions.jar"
}
