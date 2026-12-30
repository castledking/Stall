plugins { java }

val javaVersion = providers.gradleProperty("java_version").get().toInt()
base { archivesName.set("Stall-Banking-Paper") }
java { toolchain.languageVersion.set(JavaLanguageVersion.of(javaVersion)) }

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.277-stable")
    compileOnly(project(":stall-paper"))
    compileOnly(project(":stall-core"))
    implementation(project(":stall-banking"))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(javaVersion)
}
tasks.processResources {
    val version = project.version.toString()
    inputs.property("version", version)
    filesMatching("plugin.yml") { expand("version" to version) }
}
tasks.jar {
    val banking = project(":stall-banking").tasks.named<Jar>("jar")
    dependsOn(banking)
    from(banking.map { zipTree(it.archiveFile) }) { exclude("META-INF/MANIFEST.MF") }
    manifest { attributes("paperweight-mappings-namespace" to "mojang") }
}
