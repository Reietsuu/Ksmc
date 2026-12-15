// Module intégré « signs » : embarqué dans l'image du controller (/opt/ksmc/modules/signs.jar).
plugins {
    id("ksmc.java21")
}

description = "Module Ksmc des panneaux de connexion"

dependencies {
    // Fournie par le controller à l'exécution.
    compileOnly(project(":ksmc-api"))
    testImplementation(project(":ksmc-api"))
}

tasks.jar {
    archiveFileName = "signs.jar"
}
