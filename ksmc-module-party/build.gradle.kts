// Module intégré « party » : embarqué dans l'image du controller (/opt/ksmc/modules/party.jar).
plugins {
    id("ksmc.java21")
}

description = "Module Ksmc des groupes d'amis"

dependencies {
    // Fournie par le controller à l'exécution.
    compileOnly(project(":ksmc-api"))
    testImplementation(project(":ksmc-api"))
}

tasks.jar {
    archiveFileName = "party.jar"
}
