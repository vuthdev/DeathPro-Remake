import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar.Companion.shadowJar

plugins {
    kotlin("jvm") version "2.4.0"
    id("com.gradleup.shadow") version "9.4.2"
    id("xyz.jpenilla.run-paper") version "3.0.2"
    kotlin("plugin.serialization") version "2.3.20"
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.codemc.io/repository/maven-releases/")
    maven("https://repo.nickuc.com/maven2/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:1.21.1-R0.1-SNAPSHOT")

    compileOnly("net.kyori:adventure-api:5.2.0")
    compileOnly("net.kyori:adventure-text-minimessage:5.2.0")

    implementation("com.github.retrooper:packetevents-spigot:2.14.0")
    implementation("org.jetbrains.exposed:exposed-core:1.3.0")
    implementation("org.jetbrains.exposed:exposed-jdbc:1.3.0")
    implementation("org.jetbrains.exposed:exposed-migration-jdbc:1.3.0")

    implementation("org.xerial:sqlite-jdbc:3.53.2.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")

    implementation("org.spongepowered:configurate-yaml:4.2.0")
    implementation("org.spongepowered:configurate-extra-kotlin:4.2.0")

    implementation("org.jetbrains.kotlin:kotlin-stdlib-jdk8")
    implementation("com.mojang:brigadier:1.0.500")
    implementation(kotlin("reflect"))

    compileOnly("fr.xephi:authme:5.7.0")
    compileOnly("com.nickuc.login:api:10.4")
    compileOnly("net.skinsrestorer:skinsrestorer-api:15.0.10")

    testImplementation(kotlin("test"))
}

version = project.property("version") as String

kotlin {
    jvmToolchain(21)
}

tasks {
    shadowJar {
        archiveClassifier.set("")
        relocate(
            "com.github.retrooper.packetevents",
            "org.firestorm.deathproRemake.libs.packetevents.api"
        )

        relocate(
            "io.github.retrooper.packetevents",
            "org.firestorm.deathproRemake.libs.packetevents.impl"
        )

        relocate("org.jetbrains.exposed.v1","org.firestorm.deathproRemake.libs.exposed")
        relocate("org.spongepowered.configurate", "org.firestorm.deathproRemake.libs.configurate")
        relocate("io.leangen.geantyref", "org.firestorm.deathproRemake.libs.geantyref")
        mergeServiceFiles()
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    }

    val generateDefaultConfig by registering(JavaExec::class) {
        group = "build"
        description = "Writes default config.yml and messages.yml into resources from the data classes."
        // Narrow classpath: runtimeClasspath would pull :classes -> processResources,
        // creating a circular dependency with the dependsOn below.
        dependsOn("compileKotlin")
        classpath = files(layout.buildDirectory.dir("classes/kotlin/main"), configurations.compileClasspath)
        mainClass = "org.firestorm.deathproRemake.storage.config.GenerateDefaultConfigKt"
        args("src/main/resources")
    }

    processResources {
        dependsOn(generateDefaultConfig)
        val props = mapOf("version" to version)
        inputs.property("version", version)
        filesMatching("plugin.yml") {
            expand(props)
        }
    }

    build {
        dependsOn(shadowJar)
    }

    test {
        useJUnitPlatform()
    }

    runServer {
        // Configure the Minecraft version for our task.
        // This is the only required configuration besides applying the plugin.
        // Your plugin's jar (or shadowJar if present) will be used automatically.
        minecraftVersion("1.21.1")
        jvmArgs("-Xms2G", "-Xmx2G")
    }
}
