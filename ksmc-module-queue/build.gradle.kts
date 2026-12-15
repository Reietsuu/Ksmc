// Module intégré « queue » : embarqué dans l'image du controller (/opt/ksmc/modules/queue.jar).
plugins {
    id("ksmc.java21")
}

description = "Module Ksmc de la file d'attente"

dependencies {
    // Fournie par le controller à l'exécution.
    compileOnly(project(":ksmc-api"))
    testImplementation(project(":ksmc-api"))
}

tasks.jar {
    archiveFileName = "queue.jar"
}
