plugins {
    kotlin("jvm") version "2.4.21"
    id("com.google.devtools.ksp") version "2.3.14"
    id("com.gradleup.shadow") version "9.6.1"
    id("org.jlleitschuh.gradle.ktlint") version "14.2.0"
}

group = "de.quadrixyt"
version = "1.0.5"

val qavlenVersion = "v0.5.9"
val kotlinVersion = "2.4.21"
val mariadbVersion = "3.5.11"
val sqliteVersion = "3.55.0.0"

kotlin {
    jvmToolchain(25)
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.256-stable")
    compileOnly("net.luckperms:api:5.5")
    compileOnly("me.clip:placeholderapi:2.12.3")
    compileOnly("de.bluecolored:bluemap-api:2.8.4")

    // Qavlen
    implementation(platform("com.github.QuadrixYT18.Qavlen:qavlen-bom:$qavlenVersion"))

    implementation("com.github.QuadrixYT18.Qavlen:qavlen-paper")
    implementation("com.github.QuadrixYT18.Qavlen:qavlen-menu-paper")
    implementation("com.github.QuadrixYT18.Qavlen:qavlen-storage")
    implementation("com.github.QuadrixYT18.Qavlen:qavlen-storage-sqlite") {
        exclude(group = "org.xerial", module = "sqlite-jdbc")
    }
    implementation("com.github.QuadrixYT18.Qavlen:qavlen-serialization")
    implementation("com.github.QuadrixYT18.Qavlen:qavlen-updater-paper")

    ksp("com.github.QuadrixYT18.Qavlen:qavlen-commands-processor:$qavlenVersion")

    compileOnly("org.mariadb.jdbc:mariadb-java-client:$mariadbVersion")
}

tasks.processResources {
    val properties = mapOf(
        "version" to project.version,
        "kotlinVersion" to kotlinVersion,
        "mariadbVersion" to mariadbVersion,
        "sqliteVersion" to sqliteVersion,
    )
    inputs.properties(properties)
    filesMatching("plugin.yml") { expand(properties) }
}

tasks.shadowJar {
    archiveClassifier.set("")
    from("LICENSE")
    val prefix = "de.quadrixyt.landclaim.libs"
    relocate("de.quadrixyt.qavlen", "$prefix.qavlen")
    relocate("org.yaml.snakeyaml", "$prefix.snakeyaml")
    relocate("com.google.gson", "$prefix.gson")
    relocate("tools.jackson", "$prefix.jackson")
    relocate("com.fasterxml.jackson", "$prefix.jackson.annotations")
    relocate("com.zaxxer.hikari", "$prefix.hikari")
    mergeServiceFiles()
    dependencies {
        exclude(dependency("org.jetbrains.kotlin:.*"))
        exclude(dependency("org.jetbrains:annotations"))
        exclude(dependency("com.google.errorprone:.*"))
        exclude(dependency("org.jspecify:.*"))
        exclude(dependency("org.slf4j:.*"))
    }
}

tasks.assemble {
    dependsOn(tasks.shadowJar)
}
