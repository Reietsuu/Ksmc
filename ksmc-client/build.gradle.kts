// Client Java de l'API REST (bytecode Java 8, seule dépendance Gson) : bots, plugins, outils.
plugins {
    id("ksmc.java8")
    id("ksmc.publish")
    id("ksmc.api-signatures")
}

description = "Client Java de l'API REST Ksmc (Java 8)"

dependencies {
    api(libs.gson)
}

// Transport java.net.http (PATCH, WebSocket) : compilé en Java 11 dans le même JAR, chargé seulement à partir de Java 11.
val java11: SourceSet = sourceSets.create("java11") {
    compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
}
tasks.named<JavaCompile>(java11.compileJavaTaskName) {
    options.release = 11
}
tasks.jar {
    from(java11.output)
}
tasks.named<Jar>("sourcesJar") {
    from(java11.allSource)
}
sourceSets.test {
    compileClasspath += java11.output
    runtimeClasspath += java11.output
}
