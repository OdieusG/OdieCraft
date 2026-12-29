plugins {
    id("net.neoforged.moddev") version "2.0.152"
}

evaluationDependsOn(":core")

val minecraftVersion = sc.current.version
val loaderName = "neoforge"
// Minecraft 1.21.x runs on Java 21; 26.1 and later need Java 25.
val javaVersion = if (minecraftVersion.startsWith("1.")) 21 else 25
val mcMin = sc.properties["mc.min"].toString()
val mcMax = sc.properties["mc.max"].toString()
val modId = providers.gradleProperty("mod_id").get()
val modName = providers.gradleProperty("mod_name").get()
val modVersion = providers.gradleProperty("mod_version").get()
val neoForgeVersion = sc.properties["deps.neo_loader"].toString()
val features = KitFeature.load(rootDir, providers.gradleProperty("kit_features").get())

// Jar names carry the Minecraft range the jar covers, e.g. odiecraft-neoforge-1.0+1.21.2-1.21.4.jar.
version = "$modVersion+" + (if (mcMin == mcMax) mcMin else "$mcMin-$mcMax")
base.archivesName.set("$modId-neoforge")

val generatedBuildInfoDirectory = layout.buildDirectory.dir("generated/sources/buildInfo/java")
// Fixes where two features meet (see buildSrc/src/main/kotlin/KitPatches.kt): the touched source folders
// are compiled from a patched copy.
val kitPatches = KitPatches.active(features)
val patchedSourceDirectory = layout.buildDirectory.dir("generated/sources/kitPatched")
val generatedMetadataDirectory = layout.buildDirectory.dir("generated/resources/kitMetadata")

sourceSets {
    main {
        // OdieCraft's own code, then every feature's shared, NeoForge and version-specific code.
        java.setSrcDirs(listOf(rootProject.file("src/shared/java"), rootProject.file("src/neoforge/java")) +
            features.flatMap { it.javaDirs("neoforge", minecraftVersion) }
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

// One neoforge.mods.toml for the whole jar: OdieCraft plus each feature as its own mod, with its mixins.
val generateMetadata = tasks.register("generateKitMetadata") {
    val text = KitMetadata.modsToml(KitMetadata.Kit(modId, modName, modVersion), version.toString(), features, mcMin, mcMax, neoforge = true)
    inputs.property("text", text)
    outputs.dir(generatedMetadataDirectory)
    doLast {
        generatedMetadataDirectory.get().file("META-INF/neoforge.mods.toml").asFile.apply { parentFile.mkdirs() }.writeText(text)
    }
}

dependencies {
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

neoForge {
    version = neoForgeVersion

    mods {
        register(modId) {
            sourceSet(sourceSets.main.get())
        }
    }

    runs {
        register("server") {
            gameDirectory = rootProject.file("run/neoforge/$minecraftVersion")
            server()
        }
    }
}

// NeoForge before 1.21.9 needs core on its extra runtime classpath; later versions removed it.
if (minecraftVersion in setOf("1.21.1", "1.21.4", "1.21.8")) {
    dependencies {
        add("additionalRuntimeClasspath", project(":core"))
    }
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
}

// Copies the finished jar into build/release at the root (run ./gradlew release).
tasks.register<Copy>("releaseJar") {
    dependsOn(":cleanRelease")
    from(tasks.named("jar"))
    into(rootProject.layout.buildDirectory.dir("release"))
}
