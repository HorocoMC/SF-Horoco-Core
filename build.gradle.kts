plugins {
    base
    `java-library`
    idea
    id("net.fabricmc.fabric-loom") version "1.19.7"
}

tasks.named<UpdateDaemonJvm>("updateDaemonJvm") {
    languageVersion = JavaLanguageVersion.of(25)
}

allprojects {
    group = "com.soulfiremc"
    version = "1.0.0-SNAPSHOT"
    description = "SoulFire core infrastructure plugin: bot context isolation, command bus, tick dispatch and safe math utilities."

    repositories {
        mavenLocal()
        maven("https://repo.viaversion.com") {
            name = "ViaVersion Repository"
            content {
                includeGroup("com.viaversion")
                includeGroup("com.viaversion.mcstructs")
                includeGroup("net.raphimc")
            }
        }
        maven("https://jitpack.io") {
            name = "Jitpack Repository"
            content {
                includeGroupByRegex("com\\.github\\..*")
            }
        }
        maven("https://libraries.minecraft.net") {
            name = "Minecraft Repository"
            content {
                includeGroup("net.minecraft")
                includeGroup("com.mojang")
            }
        }
        maven("https://nexus.lucko.me/repository/hosted/") {
            name = "Lucko Nexus"
            content {
                includeGroup("me.lucko")
                includeModule("net.kyori", "adventure-text-feature-pagination")
            }
        }
        maven("https://maven.parchmentmc.org") {
            name = "ParchmentMC"
            content {
                includeGroup("org.parchmentmc.data")
            }
        }
        maven("https://maven.fabricmc.net") {
            name = "FabricMC"
            content {
                includeGroup("net.fabricmc")
            }
        }
        ivy("https://github.com/3arthqu4ke") {
            patternLayout {
                artifact("/[organisation]/releases/download/[revision]/[artifact]-[revision](-[classifier])(.[ext])")
            }
            metadataSources {
                artifact()
            }
            content {
                includeGroup("headlessmc")
            }
        }
        maven("https://central.sonatype.com/repository/maven-snapshots/") {
            name = "Sonatype Snapshot Repository"
            mavenContent { snapshotsOnly() }
        }
        maven("https://maven.lenni0451.net/everything") {
            name = "Lenni0451 Repository"
            content {
                includeGroup("net.raphimc")
            }
        }
        maven("https://repo.opencollab.dev/maven-snapshots") {
            name = "OpenCollab Snapshot Repository"
            content {
                includeGroup("org.cloudburstmc.netty")
            }
        }
        maven("https://repo.codemc.io/repository/maven-public/") {
            name = "CodeMC Repository"
            content {
                includeGroup("com.soulfiremc")
            }
        }
        maven("https://repo.codemc.io/repository/maven-snapshots/") {
            name = "CodeMC Snapshot Repository"
            mavenContent { snapshotsOnly() }
            content {
                includeGroup("com.soulfiremc")
            }
        }
        mavenCentral()
    }
}

loom {
    // 本插件不需要 access widener；如需访问 Minecraft 内部成员，
    // 在 src/main/resources 下新建 sf-core.accesswidener 并在此处指定路径。
    // Disable run configurations as this is a plugin, not a standalone mod
    runs {
        removeIf { true }
    }
}

// libs are declared in gradle/libs.versions.toml
dependencies {
    minecraft(libs.minecraft)
    implementation(libs.fabric.loader)

    implementation(libs.soulfire.mod)
    // SoulFire provides these at runtime, but its mod POM does not declare them
    compileOnly(libs.adventure.api)
    compileOnly(libs.lambdaevents)
    compileOnly(libs.slf4j.api)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:deprecation", "-Xlint:unchecked"))
}

tasks.processResources {
    // Expand Fabric metadata version and description placeholders before packaging.
    inputs.property("version", project.version.toString())
    inputs.property("description", project.description ?: "")
    filesMatching("fabric.mod.json") {
        expand(
            mapOf(
                "version" to project.version.toString(),
                "description" to (project.description ?: "")
            )
        )
    }
}

tasks.test {
    useJUnitPlatform()
}
