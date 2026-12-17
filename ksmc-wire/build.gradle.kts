plugins {
    id("ksmc.java8")
    id("ksmc.publish")
    id("ksmc.api-signatures")
}

description = "Types de messagerie et protocoles Ksmc (Java 8)"

dependencies {
    api(libs.gson)
}
