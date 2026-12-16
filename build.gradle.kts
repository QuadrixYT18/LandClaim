import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    kotlin("jvm") version "2.4.21"
    id("org.jlleitschuh.gradle.ktlint") version "14.2.0"
}

group = "de.quadrixyt"
version = "1.0.6"

val paperApiVersion = "26.3.build.256-stable"
val kotlinVersion = "2.4.21"
val mariadbVersion = "3.5.11"
val sqliteVersion = "3.55.0.0"
val libsPackage = "de.quadrixyt.landclaim.libs"

kotlin {
    jvmToolchain(25)
}

// the Qavlen plugin adds the BOM, the command processor (KSP), Shadow and the Paper API
qavlen {
    platform("paper")
    platformApi.set("io.papermc.paper:paper-api:$paperApiVersion")
    jarFileName.set("LandClaim-${project.version}.jar")
    autoRun.set(false)
    relocations.set(
        mapOf(
            "de.quadrixyt.qavlen" to "$libsPackage.qavlen",
            "org.yaml.snakeyaml" to "$libsPackage.snakeyaml",
            "com.google.gson" to "$libsPackage.gson",
            "tools.jackson" to "$libsPackage.jackson",
            "com.fasterxml.jackson" to "$libsPackage.jackson.annotations",
            "com.zaxxer.hikari" to "$libsPackage.hikari",
        ),
    )
    modules {
        commands()
        config()
        menu()
        storage("none")
        storageSqlite()
        updater()
    }
}

configurations.runtimeClasspath {
    // loaded by the server through plugin.yml instead of being shaded
    exclude(group = "org.xerial", module = "sqlite-jdbc")
    exclude(group = "org.jetbrains.kotlin")
    exclude(group = "org.jetbrains", module = "annotations")
    exclude(group = "com.google.errorprone")
    exclude(group = "org.jspecify")
    exclude(group = "org.slf4j")
    exclude(group = "net.kyori")
}

dependencies {
    compileOnly("net.luckperms:api:5.5")
    compileOnly("me.clip:placeholderapi:2.12.3")
    compileOnly("de.bluecolored:bluemap-api:2.8.4")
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

tasks.withType<ShadowJar>().configureEach {
    archiveClassifier.set("")
    from("LICENSE")
}

// the scanner adds unrelated annotation values as empty keys to the language files
tasks.named("qavlenScanTranslations") { enabled = false }
