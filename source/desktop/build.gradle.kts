plugins {
    application
    id("org.openjfx.javafxplugin") version "0.1.0"
}

javafx {
    version = "21.0.2"
    modules("javafx.controls", "javafx.fxml")
}

dependencies {
    implementation(project(":core"))
    implementation(project(":client"))
    implementation(project(":server"))
    implementation("org.springframework.boot:spring-boot-starter:3.2.4")
}

application {
    mainClass.set("ru.nstu.labs.desktop.EmbeddedWarehouseApp")
}

