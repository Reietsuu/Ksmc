// Bibliothèques publiées (API modules/plugins) : Maven Local, GitHub Packages (release) et JitPack.
plugins {
    `java-library`
    `maven-publish`
}

java {
    withSourcesJar()
    withJavadocJar()
}

tasks.withType<Javadoc>().configureEach {
    (options as StandardJavadocDocletOptions).apply {
        encoding = "UTF-8"
        addStringOption("Xdoclint:none", "-quiet")
    }
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
            pom {
                name = project.name
                description = project.description ?: "Ksmc — ${project.name}"
                url = "https://github.com/Reietsuu/Ksmc"
                licenses {
                    license {
                        name = "Apache-2.0"
                        url = "https://www.apache.org/licenses/LICENSE-2.0"
                    }
                }
                scm {
                    url = "https://github.com/Reietsuu/Ksmc"
                    connection = "scm:git:https://github.com/Reietsuu/Ksmc.git"
                }
            }
        }
    }
    repositories {
        // Étape locale : l'envoi vers GitHub Packages se fait fichier par fichier, pour pouvoir être repris.
        maven {
            name = "Staging"
            url = uri(layout.buildDirectory.dir("staging-maven"))
        }
    }
}

val cleanStaging = tasks.register<Delete>("cleanStaging") {
    delete(layout.buildDirectory.dir("staging-maven"))
}
tasks.withType<PublishToMavenRepository>().configureEach { dependsOn(cleanStaging) }

val publishToGitHubPackages = tasks.register<PublishMissingFiles>("publishToGitHubPackages") {
    group = "publishing"
    description = "Envoie vers GitHub Packages les fichiers qui n'y sont pas encore."
    dependsOn("publishMavenPublicationToStagingRepository")
    staging = layout.buildDirectory.dir("staging-maven")
    url = providers.environmentVariable("KSMC_MAVEN_URL").orElse("https://maven.pkg.github.com/Reietsuu/Ksmc")
    user = providers.environmentVariable("GITHUB_ACTOR")
    token = providers.environmentVariable("GITHUB_TOKEN")
}
tasks.named("publish") { dependsOn(publishToGitHubPackages) }
