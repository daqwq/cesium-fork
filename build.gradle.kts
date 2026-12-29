import net.fabricmc.loom.task.RemapJarTask

plugins {
    id("fabric-loom") version "1.20.0-alpha.31"
}

base.archivesName.set(project.property("archives_base_name").toString())

version = project.property("mod_version").toString()
group = project.property("maven_group").toString()

repositories {
    mavenCentral()
}

dependencies {
    // Declare Minecraft version.
    // Minecraft 26.x is unobfuscated and Mojang no longer publishes proguard mappings,
    // so no `mappings(...)` dependency is declared and `fabric.loom.disableObfuscation` is set.
    add("minecraft", "com.mojang:minecraft:26.1.2")

    // Fabric stuff (in a non-obfuscated environment there are no `mod*` configurations,
    // the loader is used as a plain dependency)
    implementation("net.fabricmc:fabric-loader:${project.property("loader_version")}")

    // MixinExtras (bundled into fabric-loader at runtime; needed at compile time)
    compileOnly("io.github.llamalad7:mixinextras-fabric:0.5.0")

    // Annotations
    compileOnly("org.jetbrains:annotations:26.0.1")

    // Declare dependencies
    implementation(project.property("lib_zstd").toString())
    implementation(project.property("lib_lmdb").toString())

    // Include dependencies and transitives in jar file
    add("include", project.property("lib_zstd").toString())
    add("include", project.property("lib_lmdb").toString())

    add("include", "com.github.jnr:jffi:1.4.7")
    add("include", "com.github.jnr:jffi:1.4.7:native")
    add("include", "com.github.jnr:jnr-a64asm:1.0.0")
    add("include", "com.github.jnr:jnr-constants:0.11.4")
    add("include", "com.github.jnr:jnr-ffi:2.3.7")
    add("include", "com.github.jnr:jnr-x86asm:1.0.2")
    // lmdbjava 0.9.4 no longer bundles the LMDB native library in its own artifact.
    add("include", "org.lmdbjava:native:0.9.38-1")
    // jnr-ffi 2.3.7 declares ASM 9.11.1, but its 40 ASM member references are
    // identical to 2.2.17 and all defined by Fabric Loader 0.20.1's ASM 9.10.1.
    // Keep the launch classpath's ASM so Mixin keeps its validated version.
}

loom {
    runConfigs.all {
        ideConfigGenerated(true)
    }

    accessWidenerPath = file("src/main/resources/cesium/1.20.6.aw")
}

tasks.processResources {
    val properties = mapOf(
        "v_minecraft" to "26.1.2",
        "v_mod" to project.property("mod_version"),
        "v_fabric" to project.property("loader_version"),
        "aw_file" to "1.20.6.aw"
    )

    inputs.properties(properties)

    filesMatching("fabric.mod.json") {
        expand(properties)
    }

    // The 26.1.2 build only ever loads 1.20.6.aw (see fabric.mod.json); the 1.20.1 access widener belongs to
    // the upstream multiversion source tree but is dead weight in this single-version jar.
    exclude("cesium/1.20.1.aw")
}

java {
    withSourcesJar()

    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.release.set(25)
}

tasks.withType<RemapJarTask> {
    from("LICENSE") {
        rename { "${it}_${project.property("archives_base_name")}" }
    }
}

tasks.jar {
    // With `fabric.loom.disableObfuscation` the plain jar task produces the shipped artifact, so the
    // LICENSE-file block above (attached to RemapJarTask) never ran and the license was missing from the jar.
    from("LICENSE") {
        rename { "${it}_${project.property("archives_base_name")}" }
    }
}

// Forward stdin to the run tasks so the server console accepts commands (e.g. "stop")
tasks.withType<JavaExec>().configureEach {
    standardInput = System.`in`
}
