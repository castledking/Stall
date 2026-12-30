plugins {
    `java-library`
}

val javaVersion = providers.gradleProperty("java_version").get().toInt()

base {
    archivesName.set("stall-banking")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(javaVersion))
    withSourcesJar()
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(project(":stall-core"))
    // Gson is compileOnly on purpose: Minecraft 26.3 and Paper 26.3 both ship Gson 2.14.0, so Stall
    // never has to bundle a JSON library. Tests need a real implementation.
    compileOnly("com.google.code.gson:gson:2.14.0")
    testImplementation("com.google.code.gson:gson:2.14.0")

    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(javaVersion)
}

tasks.test {
    useJUnitPlatform()
}
