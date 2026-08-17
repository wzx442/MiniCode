import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import org.gradle.api.file.DuplicatesStrategy

plugins {
    java
    application
    id("com.gradleup.shadow") version "9.6.1"
}

group = "com.minicode"
version = "0.1.0"

repositories {
    mavenCentral()
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

dependencies {
    implementation("org.jline:jline-terminal:3.30.7")
    runtimeOnly("org.jline:jline-terminal-jni:3.30.7")
    implementation("com.anthropic:anthropic-java:2.52.0")
    implementation("com.openai:openai-java:4.45.0")
    implementation("org.yaml:snakeyaml:2.5")
    implementation("com.github.ajalt.mordant:mordant-markdown:3.0.2")

    testImplementation("org.junit.jupiter:junit-jupiter:6.0.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:6.0.2")
}

application {
    mainClass = "com.minicode.MiniCode"
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 21
}

tasks.test {
    useJUnitPlatform()
}

tasks.named<ShadowJar>("shadowJar") {
    archiveFileName = "minicode.jar"
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    mergeServiceFiles()
}
