plugins {
    java
    application
    id("com.gradleup.shadow") version "8.3.6"
}

group = "com.mewcode"
version = "0.1.0"

repositories {
    mavenCentral()
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

application {
    mainClass = "com.mewcode.MewCode"
}

dependencies {
    implementation(platform("com.fasterxml.jackson:jackson-bom:2.20.1"))
    implementation("org.jline:jline:3.29.0")
    implementation("com.github.ajalt.mordant:mordant:3.0.2")
    implementation("com.github.ajalt.mordant:mordant-markdown:3.0.2")
    implementation("com.anthropic:anthropic-java:2.49.1")
    implementation("com.openai:openai-java:4.43.0")
    implementation(platform("io.modelcontextprotocol.sdk:mcp-bom:2.0.0"))
    implementation("io.modelcontextprotocol.sdk:mcp-core")
    implementation("io.modelcontextprotocol.sdk:mcp-json-jackson2")
    implementation("org.yaml:snakeyaml:2.5")
    implementation("com.fasterxml.jackson.core:jackson-databind")

    testImplementation(platform("org.junit:junit-bom:5.10.2"))
    testImplementation("org.junit.jupiter:junit-jupiter")
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    systemProperty("mewcode.live", System.getProperty("mewcode.live", "false"))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

tasks.shadowJar {
    archiveBaseName.set("mewcode")
    archiveVersion.set("")
    archiveClassifier.set("")
    archiveFileName.set(
            providers.gradleProperty("mewcodeArchiveName").orElse("mewcode.jar"))
    mergeServiceFiles()
}

tasks.jar {
    enabled = false
}
