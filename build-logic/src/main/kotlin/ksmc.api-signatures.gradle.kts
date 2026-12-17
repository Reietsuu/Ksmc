// API figée depuis la v1.0.0 : signatures publiques commitées dans api/<projet>.api, vérifiées par `check`.
// ./gradlew apiDump les régénère (à commiter : la différence se relit dans la PR).
plugins {
    java
}

val apiSignatures by configurations.creating {
    isCanBeConsumed = false
}
dependencies {
    apiSignatures(project(":ksmc-apicheck"))
}

val sigFile = rootProject.layout.projectDirectory.file("api/${project.name}.api")
val mainOutput = sourceSets["main"].output.classesDirs

fun JavaExec.configureSignatures(mode: String) {
    group = "verification"
    dependsOn(tasks.named("classes"))
    classpath = apiSignatures + sourceSets["main"].runtimeClasspath
    mainClass = "io.ksmc.apicheck.ApiSignatures"
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(mode, mainOutput.files.first { it.path.contains("java") }.path, sigFile.asFile.path)
    })
}

val apiDump by tasks.registering(JavaExec::class) {
    description = "Écrit les signatures publiques dans api/${project.name}.api"
    configureSignatures("dump")
}
val apiCheck by tasks.registering(JavaExec::class) {
    description = "Échoue si l'API publique diffère de api/${project.name}.api"
    configureSignatures("check")
    inputs.file(sigFile).optional()
    inputs.files(mainOutput)
}
tasks.named("check") { dependsOn(apiCheck) }
