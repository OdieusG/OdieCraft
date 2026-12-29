plugins {
    id("dev.kikugie.loom-back-compat") version "0.4.3"
}

evaluationDependsOn(":core")

val minecraftVersion = sc.current.version
val loaderName = "fabric"
// Minecraft 1.21.x runs on Java 21; 26.1 and later need Java 25.
val javaVersion = if (minecraftVersion.startsWith("1.")) 21 else 25
val mcMin = sc.properties["mc.min"].toString()
val mcMax = sc.properties["mc.max"].toString()
val fabricRunDirectory = rootProject.file("run/fabric/${project.name.removeSuffix("-fabric")}")
val modId = providers.gradleProperty("mod_id").get()
val modName = providers.gradleProperty("mod_name").get()
val modVersion = providers.gradleProperty("mod_version").get()
val fabricLoaderVersion = sc.properties["deps.fabric_loader"].toString()
val fabricApiVersion = sc.properties["deps.fabric_api"]
val features = KitFeature.load(rootDir, providers.gradleProperty("kit_features").get())

// Jar names carry the Minecraft range the jar covers, e.g. odiecraft-fabric-1.0+1.21.2-1.21.4.jar.
version = "$modVersion+" + (if (mcMin == mcMax) mcMin else "$mcMin-$mcMax")
base.archivesName.set("$modId-fabric")

val generatedBuildInfoDirectory = layout.buildDirectory.dir("generated/sources/buildInfo/java")
// Fixes where two features meet (see buildSrc/src/main/kotlin/KitPatches.kt): the touched source folders
// are compiled from a patched copy.
val kitPatches = KitPatches.active(features)
val patchedSourceDirectory = layout.buildDirectory.dir("generated/sources/kitPatched")
val generatedMetadataDirectory = layout.buildDirectory.dir("generated/resources/kitMetadata")

sourceSets {
    main {
        // OdieCraft's own code, then every feature's shared, Fabric and version-specific code.
        java.setSrcDirs(listOf(rootProject.file("src/shared/java"), rootProject.file("src/fabric/java")) +
            features.flatMap { it.javaDirs("fabric", minecraftVersion) }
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

// One fabric.mod.json for the whole jar: OdieCraft, providing each feature's own mod id.
val generateMetadata = tasks.register("generateKitMetadata") {
    val text = KitMetadata.fabricModJson(
        KitMetadata.Kit(modId, modName, modVersion), version.toString(), features,
        fabricLoaderVersion, mcMin, mcMax, javaVersion
    )
    inputs.property("text", text)
    outputs.dir(generatedMetadataDirectory)
    doLast {
        generatedMetadataDirectory.get().file("fabric.mod.json").asFile.apply { parentFile.mkdirs() }.writeText(text)
    }
}

dependencies {
    minecraft("com.mojang:minecraft:$minecraftVersion")
    loomx.applyMojangMappings()

    modImplementation("net.fabricmc:fabric-loader:$fabricLoaderVersion")
    modImplementation("net.fabricmc.fabric-api:fabric-api:$fabricApiVersion")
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

loom {
    runs {
        named("server") {
            runDirectory = fabricRunDirectory
        }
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
    // remapJar makes the finished jar on 1.21.x; 26.x has no remapping, so it's jar.
    from(if ("remapJar" in tasks.names) tasks.named("remapJar") else tasks.named("jar"))
    into(rootProject.layout.buildDirectory.dir("release"))
}
