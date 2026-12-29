plugins {
    java
    id("net.minecraftforge.gradle") version "7.0.42"
}

evaluationDependsOn(":core")

val minecraftVersion = sc.current.version
val loaderName = "forge"
// Minecraft 1.21.x runs on Java 21; 26.1 and later need Java 25.
val javaVersion = if (minecraftVersion.startsWith("1.")) 21 else 25
val mcMin = sc.properties["mc.min"].toString()
val mcMax = sc.properties["mc.max"].toString()
val modId = providers.gradleProperty("mod_id").get()
val modName = providers.gradleProperty("mod_name").get()
val modVersion = providers.gradleProperty("mod_version").get()
val forgeVersion = sc.properties["deps.forge"]
val features = KitFeature.load(rootDir, providers.gradleProperty("kit_features").get())
// The features' mixin configs, plus OdieCraft's own Forge fix (see src/forge/java/.../mixin/forge).
val mixinConfigs = KitMetadata.mixinConfigs(features) + "odiecraft.mixins.json"

// Jar names carry the Minecraft range the jar covers, e.g. odiecraft-forge-1.0+1.21.2-1.21.4.jar.
version = "$modVersion+" + (if (mcMin == mcMax) mcMin else "$mcMin-$mcMax")
base.archivesName.set("$modId-forge")

val generatedBuildInfoDirectory = layout.buildDirectory.dir("generated/sources/buildInfo/java")
// Fixes where two features meet (see buildSrc/src/main/kotlin/KitPatches.kt): the touched source folders
// are compiled from a patched copy.
val kitPatches = KitPatches.active(features)
val patchedSourceDirectory = layout.buildDirectory.dir("generated/sources/kitPatched")
val generatedMetadataDirectory = layout.buildDirectory.dir("generated/resources/kitMetadata")

sourceSets {
    main {
        // OdieCraft's own code, then every feature's shared, Forge and version-specific code
        // (each feature borrows another version's code where its own src.shared / src.forge says so).
        java.setSrcDirs(listOf(rootProject.file("src/shared/java"), rootProject.file("src/forge/java")) +
            features.flatMap { it.javaDirs("forge", minecraftVersion) }
                .map { KitPatches.redirect(it, features, kitPatches, patchedSourceDirectory.get().asFile) })
        java.srcDir(generatedBuildInfoDirectory)
        resources.setSrcDirs(listOf(rootProject.file("src/main/resources")) + features.flatMap { it.resourceDirs(minecraftVersion) })
        // Each feature's own metadata is replaced by the kit's (generated below).
        resources.exclude("fabric.mod.json", "META-INF/neoforge.mods.toml", "META-INF/mods.toml")
    }
}

val generateBuildInfo = tasks.register("generateBuildInfo") {
    inputs.property("minecraftVersion", minecraftVersion)
    outputs.dir(generatedBuildInfoDirectory)
    doLast {
        val root = generatedBuildInfoDirectory.get().asFile
        for ((path, text) in KitMetadata.buildInfoSources(features, minecraftVersion)) {
            File(root, path).apply { parentFile.mkdirs() }.writeText(text)
        }
    }
}

// Forge turns every mod jar into a resource and data pack and needs pack.mcmeta in it, with the
// pack format of the Minecraft versions the jar covers (formats from Forge's example projects).
val packFormatFields = mapOf(
    "1.21.1" to "\"pack_format\": 34",
    "1.21.4" to "\"pack_format\": 46, \"supported_formats\": [42, 46]",
    "1.21.5" to "\"pack_format\": 55",
    "1.21.8" to "\"pack_format\": 64, \"supported_formats\": [63, 64]",
    "1.21.10" to "\"min_format\": 88, \"max_format\": 88",
    "1.21.11" to "\"min_format\": [94, 1], \"max_format\": 94",
    "26.1.2" to "\"min_format\": [101, 1], \"max_format\": 101",
    "26.2" to "\"min_format\": [107, 1], \"max_format\": 107",
    "26.3" to "\"min_format\": 121, \"max_format\": 121",
    "26.4.1" to "\"min_format\": 129, \"max_format\": 129"
)
// One mods.toml for the whole jar (OdieCraft plus each feature as its own mod) and the pack.mcmeta
// Forge needs to read the jar as a resource and data pack.
val generateMetadata = tasks.register("generateKitMetadata") {
    val fields = packFormatFields[minecraftVersion]
        ?: throw GradleException("No Forge pack format listed for Minecraft $minecraftVersion")
    val toml = KitMetadata.modsToml(KitMetadata.Kit(modId, modName, modVersion), version.toString(), features, mcMin, mcMax, neoforge = false)
    inputs.property("toml", toml)
    inputs.property("fields", fields)
    outputs.dir(generatedMetadataDirectory)
    doLast {
        val root = generatedMetadataDirectory.get().asFile
        File(root, "META-INF/mods.toml").apply { parentFile.mkdirs() }.writeText(toml)
        File(root, "odiecraft.mixins.json").writeText("""
            {
              "required": true,
              "minVersion": "0.8",
              "package": "io.github.odieusg.odiecraft.mixin.forge",
              "compatibilityLevel": "JAVA_21",
              "mixins": ["BlockEntityCapsMixin"]
            }
        """.trimIndent() + "\n")
        File(root, "pack.mcmeta").writeText("{\n  \"pack\": {\n    \"description\": \"$modName resources\",\n    $fields\n  }\n}\n")
    }
}

// Forge's dev server finds the mods by their mods.toml and expects the classes next to it, so the
// resources are written into the classes folder. The built jar is the same either way.
sourceSets.main.get().output.setResourcesDir(sourceSets.main.get().java.destinationDirectory)
tasks.withType<Jar>().configureEach { duplicatesStrategy = DuplicatesStrategy.EXCLUDE }

minecraft {
    // 1.21.x is obfuscated, so it builds against Mojang's official names; 26.1 and later ship unobfuscated.
    if (minecraftVersion.startsWith("1.")) {
        mappings("official", minecraftVersion)
    }
    runs {
        register("server") {
            workingDir.set(rootProject.layout.projectDirectory.dir("run/forge/$minecraftVersion"))
            // The built jar names its mixins in its manifest; the dev server needs them named here.
            args(listOf("--nogui") + mixinConfigs.flatMap { listOf("--mixin.config", it) })
        }
    }
}

repositories {
    minecraft.mavenizer(this)
    maven(fg.forgeMaven)
    maven(fg.minecraftLibsMaven)
    mavenCentral()
}

dependencies {
    implementation(minecraft.dependency("net.minecraftforge:forge:$minecraftVersion-$forgeVersion"))
    implementation(project(":core"))
}

val patchFeatureSources = tasks.register("patchFeatureSources") {
    inputs.property("patches", kitPatches.map { it.description })
    for (patch in kitPatches) inputs.dir(File(features.first { it.id == patch.featureId }.dir, patch.root))
    outputs.dir(patchedSourceDirectory)
    doLast {
        KitPatches.writePatched(features, kitPatches, patchedSourceDirectory.get().asFile, setOf("src/shared/java", "src/$loaderName/java"))
    }
}

tasks.named<JavaCompile>("compileJava") {
    dependsOn(generateBuildInfo, patchFeatureSources)
}

tasks.withType<Jar>().configureEach {
    dependsOn(generateBuildInfo, patchFeatureSources)
}

java {
    withSourcesJar()
    sourceCompatibility = JavaVersion.toVersion(javaVersion)
    targetCompatibility = JavaVersion.toVersion(javaVersion)
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(javaVersion))
    }
}

tasks.processResources {
    from(generateMetadata)
}

tasks.named<Jar>("jar") {
    val coreShadowJar = project(":core").tasks.named<Jar>("shadowJar")
    dependsOn(coreShadowJar)
    from(coreShadowJar.map { zipTree(it.archiveFile.get().asFile) })
    // Forge reads mixin configs from the jar manifest: every feature's.
    manifest.attributes("MixinConfigs" to mixinConfigs.joinToString(","))
}

// Copies the finished jar into build/release at the root (run ./gradlew release).
tasks.register<Copy>("releaseJar") {
    dependsOn(":cleanRelease")
    from(tasks.named("jar"))
    into(rootProject.layout.buildDirectory.dir("release"))
}
