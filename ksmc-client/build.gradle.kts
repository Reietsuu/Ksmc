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

// Spigot 1.8.8 fournit Gson 2.2.4, chargé avant celui du plugin : le client ne doit utiliser que cette API.
// Compilation du code principal contre Gson 2.2.4, et tests unitaires rejoués avec Gson 2.2.4.
val gsonOldest: Configuration by configurations.creating {
    isCanBeConsumed = false
}
dependencies {
    gsonOldest("com.google.code.gson:gson:2.2.4")
}
val compileAgainstOldestGson by tasks.registering(JavaCompile::class) {
    description = "Compile le client contre Gson 2.2.4 (Spigot 1.8.8)"
    source = sourceSets.main.get().java
    classpath = gsonOldest
    destinationDirectory = layout.buildDirectory.dir("classes/gson-oldest")
    options.release = 8
    options.encoding = "UTF-8"
}
val testWithOldestGson by tasks.registering(Test::class) {
    description = "Tests unitaires avec Gson 2.2.4 (Spigot 1.8.8)"
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath.filter { !it.name.startsWith("gson-") } + gsonOldest
}
tasks.check {
    dependsOn(compileAgainstOldestGson, testWithOldestGson)
}
