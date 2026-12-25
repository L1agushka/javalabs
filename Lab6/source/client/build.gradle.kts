plugins {
    application
    kotlin("jvm") version "2.2.21"
    id("org.openjfx.javafxplugin") version "0.1.0"
}

kotlin {
    jvmToolchain(21)
}

javafx {
    version = "21.0.2"
    modules("javafx.controls", "javafx.fxml")
}

dependencies {
    implementation(project(":core"))
    implementation("io.ktor:ktor-client-cio:3.3.3")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.17.0")
    implementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310:2.17.0")
    testImplementation(platform("org.junit:junit-bom:5.10.2"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.processResources {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

application {
    mainClass.set("ru.nstu.labs.client.remote.RemoteWarehouseApp")
}

tasks.register<JavaExec>("runLegacy") {
    group = "application"
    description = "Запускает локальное окно ЛР4."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("ru.nstu.labs.client.App")
}
