plugins {
    java
    id("com.gradleup.shadow") version "9.2.2"
}

evaluationDependsOn(":core")

val modId = providers.gradleProperty("mod_id").get()
val modName = providers.gradleProperty("mod_name").get()
val pluginName = providers.gradleProperty("plugin_name").get()
val modVersion = providers.gradleProperty("mod_version").get()
val features = KitFeature.load(rootDir, providers.gradleProperty("kit_features").get())

version = modVersion
base.archivesName.set("$modId-spigot")

repositories {
    mavenCentral()
    maven("https://hub.spigotmc.org/nexus/content/repositories/snapshots/")
    maven("https://oss.sonatype.org/content/repositories/snapshots/")
}

// Adventure (the text library the features' Paper code writes messages with). Paper has it built in; on Spigot
// it ships inside the jar, moved under OdieCraft's own package so it can't meet another plugin's copy.
val adventure = "4.17.0"

dependencies {
    compileOnly("org.spigotmc:spigot-api:1.21.1-R0.1-SNAPSHOT")
    // The core jar (with its libraries already moved under OdieCraft's package) goes in whole, as for Paper.
    compileOnly(project(":core"))
    implementation("net.kyori:adventure-api:$adventure")
    implementation("net.kyori:adventure-text-serializer-legacy:$adventure")
    implementation("net.kyori:adventure-text-serializer-gson:$adventure")
    implementation("net.kyori:adventure-text-serializer-plain:$adventure")
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

val generatedSourceDirectory = layout.buildDirectory.dir("generated/sources/kitSpigot/java")
val generatedResourceDirectory = layout.buildDirectory.dir("generated/resources/kitSpigot")
val kitPatches = KitPatches.active(features)

sourceSets {
    // Paper's two plugin types that its Plugin interface adds (see FeaturePlugin): compiled against, never shipped.
    create("paperStubs")
    main {
        java.srcDir(generatedSourceDirectory)
        resources.srcDir(generatedResourceDirectory)
        compileClasspath += sourceSets["paperStubs"].output
    }
}

fun spigotClass(paperClass: String): String =
    paperClass.replace(Regex("""^io\.github\.odieusg\.(\w+)\.paper\."""), "io.github.odieusg.odiecraft.spigot.$1.")

// Each feature's Paper code, with the kit's fixes (as for Paper), turned into Spigot code (see
// buildSrc/src/main/kotlin/KitSpigot.kt) and moved under io.github.odieusg.odiecraft.spigot.<feature>.
// Its entrypoint extends OdieCraft's Spigot FeaturePlugin instead of JavaPlugin. Plus the list of features.
val generateSpigotSources = tasks.register("generateSpigotSources") {
    for (feature in features) inputs.dir(File(feature.dir, "paper/src/main/java"))
    inputs.file(rootProject.file("buildSrc/src/main/kotlin/KitSpigot.kt"))
    inputs.property("features", features.map { listOf(it.id, it.name, it.version, it.paperKey("main"), it.paperKey("bootstrapper")) })
    inputs.property("patches", kitPatches.map { it.description })
    outputs.dir(generatedSourceDirectory)
    doLast {
        val root = generatedSourceDirectory.get().asFile
        root.deleteRecursively()
        for (feature in features) {
            val sourceRoot = File(feature.dir, "paper/src/main/java")
            val main = feature.paperKey("main") ?: throw GradleException("${feature.name}: no main class in its Paper descriptor")
            val mainPath = main.replace('.', '/') + ".java"
            sourceRoot.walkTopDown().filter { it.isFile && it.name.endsWith(".java") }.forEach { source ->
                val path = source.relativeTo(sourceRoot).invariantSeparatorsPath
                var text = source.readText()
                for (patch in kitPatches.filter { it.featureId == feature.id && it.root == "paper/src/main/java" && it.file == path }) {
                    text = KitPatches.apply(text, patch)
                }
                if (path == mainPath) {
                    val swapped = text
                        .replace("import org.bukkit.plugin.java.JavaPlugin;", "import io.github.odieusg.odiecraft.spigot.FeaturePlugin;")
                        .replace(Regex("""\bextends\s+JavaPlugin\b"""), "extends FeaturePlugin")
                    if (!swapped.contains("extends FeaturePlugin")) {
                        throw GradleException("${feature.name}: $main doesn't extend JavaPlugin, so OdieCraft can't host it")
                    }
                    text = swapped
                }
                File(root, KitSpigot.portedPath(path)).apply { parentFile.mkdirs() }.writeText(KitSpigot.port(path, text))
            }
        }
        val entries = features.joinToString(",\n") { feature ->
            val bootstrapper = feature.paperKey("bootstrapper")?.let { "\"${spigotClass(it)}\"" } ?: "null"
            "            new Feature(\"${feature.name}\", \"${spigotClass(feature.paperKey("main")!!)}\", $bootstrapper, \"odiecraft/features/${feature.id}.yml\")"
        }
        File(root, "io/github/odieusg/odiecraft/spigot/KitSpigotFeatures.java").apply { parentFile.mkdirs() }.writeText(
            """
            |package io.github.odieusg.odiecraft.spigot;
            |
            |import java.util.List;
            |
            |/** The features in this jar (generated by the build from kit_features). */
            |final class KitSpigotFeatures {
            |    record Feature(String name, String entrypoint, String bootstrapper, String descriptor) {
            |    }
            |
            |    static final List<Feature> ALL = List.of(
            |$entries
            |    );
            |
            |    private KitSpigotFeatures() {
            |    }
            |}
            |""".trimMargin()
        )
    }
}

// plugin.yml for OdieCraft with every feature's permissions, and each feature's own descriptor (read by
// FeaturePlugin for its name and command). Spigot reads plugin.yml; Paper reads paper-plugin.yml first.
val generateSpigotResources = tasks.register("generateSpigotResources") {
    for (feature in features) inputs.file(feature.paperDescriptor)
    inputs.property("kit", listOf(modId, modName, pluginName, modVersion))
    outputs.dir(generatedResourceDirectory)
    doLast {
        val root = generatedResourceDirectory.get().asFile
        root.deleteRecursively()
        for (feature in features) {
            File(root, "odiecraft/features/${feature.id}.yml").apply { parentFile.mkdirs() }.writeText(feature.paperDescriptorText())
        }
        File(root, "plugin.yml").writeText(buildString {
            appendLine("name: $pluginName")
            appendLine("version: $modVersion")
            appendLine("main: io.github.odieusg.odiecraft.spigot.OdieCraftSpigot")
            val description = "All of $modName in one plugin: ${features.joinToString(", ")}."
            appendLine("description: '${description.replace("'", "''")}'")
            appendLine("api-version: '1.21'")
            appendLine("permissions:")
            for (feature in features) feature.paperPermissionLines().forEach { appendLine(it) }
        })
    }
}

tasks.named<JavaCompile>("compileJava") {
    dependsOn(generateSpigotSources)
}

tasks.processResources {
    dependsOn(generateSpigotResources)
    // A feature with a Paper bootstrapper writes its data pack from these files (Swiftstring's hidden enchantment).
    for (feature in features.filter { it.paperKey("bootstrapper") != null }) {
        from(File(feature.dir, "src/main/resources/data")) {
            into("${feature.id}-datapack/data")
        }
    }
}

val spigotTestVersions = listOf("1.21.1", "1.21.8", "26.4.1")

tasks.shadowJar {
    archiveClassifier.set("")
    // On Paper (which runs Spigot plugins too) the plugin uses Minecraft's names as the server has them, so Paper
    // mustn't rewrite its reflection as if it used Spigot's names (see SpigotNms). Spigot ignores this.
    manifest.attributes("paperweight-mappings-namespace" to "mojang")
    // One Spigot jar covers every version: odiecraft-spigot-1.0+1.21.1-26.4.1.jar.
    archiveVersion.set("$modVersion+1.21.1-26.4.1")
    relocate("net.kyori", "io.github.odieusg.odiecraft.shadow.net.kyori")
    // The core jar already carries its libraries, moved under OdieCraft's package.
    dependencies {
        exclude(dependency("com.google.code.gson:gson"))
        exclude(dependency("com.google.errorprone:.*"))
        exclude(dependency("org.jetbrains:annotations"))
        exclude(dependency("org.jspecify:jspecify"))
    }
    exclude("META-INF/maven/**", "META-INF/versions/**/module-info.class", "module-info.class")
    mergeServiceFiles()
    val coreShadowJar = project(":core").tasks.named<Jar>("shadowJar")
    dependsOn(coreShadowJar)
    from(coreShadowJar.map { zipTree(it.archiveFile.get().asFile) })
}

tasks.named<Jar>("jar") {
    archiveClassifier.set("plain")
}

val pluginJar = tasks.shadowJar.flatMap { it.archiveFile }

// Copies the finished jar into build/release at the root (run ./gradlew release).
tasks.register<Copy>("releaseJar") {
    dependsOn(":cleanRelease")
    from(pluginJar)
    into(rootProject.layout.buildDirectory.dir("release"))
}
