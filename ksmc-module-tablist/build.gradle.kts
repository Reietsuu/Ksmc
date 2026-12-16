// Module intégré « tablist » : embarqué dans l'image du controller (/opt/ksmc/modules/tablist.jar).
plugins {
    id("ksmc.java21")
}

description = "Module Ksmc de la liste des joueurs"

dependencies {
    // Fournie par le controller à l'exécution.
    compileOnly(project(":ksmc-api"))
    testImplementation(project(":ksmc-api"))
}

tasks.jar {
    archiveFileName = "tablist.jar"
}
