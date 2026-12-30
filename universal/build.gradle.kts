plugins {
    java
}

// The one OdieCraft jar for every server type and Minecraft version (see buildSrc/src/main/kotlin/KitUniversal.kt).
val modId = providers.gradleProperty("mod_id").get()
val modName = providers.gradleProperty("mod_name").get()
val modVersion = providers.gradleProperty("mod_version").get()
val features = KitFeature.load(rootDir, providers.gradleProperty("kit_features").get())
val nodeToml = KitToml(rootProject.file("stonecutter.properties.toml"))
val loaders = listOf("fabric", "neoforge", "forge")
val nodeProjects = rootProject.subprojects.filter { p -> loaders.any { p.name.endsWith("-$it") } }
nodeProjects.forEach { evaluationDependsOn(it.path) }
evaluationDependsOn(":paper")
evaluationDependsOn(":spigot")

val nodes = nodeProjects.map { node ->
    val version = node.name.substringBeforeLast('-')
    val loader = node.name.substringAfterLast('-')
    val jarTask = node.tasks.named<org.gradle.api.tasks.bundling.AbstractArchiveTask>(if ("remapJar" in node.tasks.names) "remapJar" else "jar")
    Triple(node, jarTask, KitUniversal.Node(
        node.name, loader,
        nodeToml.nodeProperty("mc.min", version, loader)!!, nodeToml.nodeProperty("mc.max", version, loader)!!,
        jarTask.get().archiveFile.get().asFile
    ))
}.sortedWith { a, b -> KitVersions.compare(a.third.mcMin, b.third.mcMin) }
val mcMin = nodes.map { it.third.mcMin }.minWithOrNull(KitVersions::compare)!!
val mcMax = nodes.map { it.third.mcMax }.maxWithOrNull(KitVersions::compare)!!

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

repositories {
    mavenCentral()
    maven("https://maven.fabricmc.net/")
}

// Stand-ins for the loader types the entrypoints name (@Mod, IEventBus, ModInitializer); compiled against, not shipped.
val stubs = sourceSets.create("stubs")

dependencies {
    compileOnly(stubs.output)
    compileOnly("net.fabricmc:sponge-mixin:0.16.4+mixin.0.8.7")
    compileOnly("org.ow2.asm:asm-tree:9.8")
    compileOnly("org.slf4j:slf4j-api:2.0.16")
}

// One small @Mod class per mod id for NeoForge and for Forge; each starts that mod from the matching build.
val generatedEntrypoints = layout.buildDirectory.dir("generated/sources/kitEntrypoints/java")
sourceSets.main.get().java.srcDir(generatedEntrypoints)
val generateEntrypoints = tasks.register("generateEntrypoints") {
    val ids = listOf(modId) + features.map { it.id }
    inputs.property("ids", ids)
    outputs.dir(generatedEntrypoints)
    doLast {
        val root = generatedEntrypoints.get().asFile
        root.deleteRecursively()
        for (id in ids) {
            val simple = id.replaceFirstChar { it.uppercase() } + "Mod"
            val start = if (id == modId) "org.slf4j.LoggerFactory.getLogger(\"OdieCraft\").info(KitRuntime.startMessage());"
                else "KitRuntime.construct(\"$id\", modBus);"
            File(root, "io/github/odieusg/odiecraft/loader/neoforge/$simple.java").apply { parentFile.mkdirs() }.writeText("""
                |package io.github.odieusg.odiecraft.loader.neoforge;
                |
                |import io.github.odieusg.odiecraft.loader.KitRuntime;
                |
                |@net.neoforged.fml.common.Mod("$id")
                |public final class $simple {
                |    public $simple(net.neoforged.bus.api.IEventBus modBus) {
                |        $start
                |    }
                |}
                |""".trimMargin())
            val forgeStart = if (id == modId) start else "KitRuntime.construct(\"$id\");"
            File(root, "io/github/odieusg/odiecraft/loader/forge/$simple.java").apply { parentFile.mkdirs() }.writeText("""
                |package io.github.odieusg.odiecraft.loader.forge;
                |
                |import io.github.odieusg.odiecraft.loader.KitRuntime;
                |
                |@net.minecraftforge.fml.common.Mod("$id")
                |public final class $simple {
                |    public $simple() {
                |        $forgeStart
                |    }
                |}
                |""".trimMargin())
        }
    }
}
tasks.named<JavaCompile>("compileJava") {
    dependsOn(generateEntrypoints)
}

val kit = KitMetadata.Kit(modId, modName, modVersion)
val universalVersion = "$modVersion+$mcMin-$mcMax"
val generatedMetadata = layout.buildDirectory.dir("generated/resources/kitUniversal")
sourceSets.main.get().resources.srcDir(generatedMetadata)
val generateMetadata = tasks.register("generateKitMetadata") {
    val fabric = KitMetadata.fabricModJson(kit, universalVersion, features, nodeToml.nodeProperty("deps.fabric_loader", "", "")!!, mcMin, mcMax, 21)
    val neoforge = KitMetadata.modsToml(kit, universalVersion, features, mcMin, mcMax, neoforge = true, mixins = listOf("odiecraft-neoforge.mixins.json"))
    val forge = KitMetadata.modsToml(kit, universalVersion, features, mcMin, mcMax, neoforge = false)
    inputs.property("text", listOf(fabric, neoforge, forge))
    outputs.dir(generatedMetadata)
    doLast {
        val root = generatedMetadata.get().asFile
        // The Fabric metadata points at OdieCraft's own entrypoint and mixin config, not the features'.
        @Suppress("UNCHECKED_CAST")
        val json = groovy.json.JsonSlurper().parseText(fabric) as MutableMap<String, Any?>
        json["entrypoints"] = mapOf("main" to listOf("io.github.odieusg.odiecraft.loader.OdieCraftFabricBoot"))
        json["mixins"] = listOf("odiecraft-fabric.mixins.json")
        File(root, "fabric.mod.json").apply { parentFile.mkdirs() }.writeText(groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(json)) + "\n")
        File(root, "META-INF/neoforge.mods.toml").apply { parentFile.mkdirs() }.writeText(neoforge)
        File(root, "META-INF/mods.toml").writeText(forge)
    }
}
tasks.processResources {
    dependsOn(generateMetadata)
}

val paperJar = project(":paper").tasks.named<Jar>("jar")
val spigotJar = project(":spigot").tasks.named<Jar>("shadowJar")
val universalJar = tasks.register("universalJar") {
    group = "build"
    description = "Builds the one OdieCraft jar for Paper, Spigot, Fabric, NeoForge and Forge on every Minecraft version."
    dependsOn(tasks.named("classes"), paperJar, spigotJar)
    nodes.forEach { dependsOn(it.second) }
    inputs.files(nodes.map { it.third.jar })
    inputs.file(paperJar.flatMap { it.archiveFile })
    inputs.file(spigotJar.flatMap { it.archiveFile })
    inputs.dir(sourceSets.main.get().output.classesDirs.singleFile)
    inputs.dir(generatedMetadata)
    val output = layout.buildDirectory.file("libs/$modId-$universalVersion.jar")
    outputs.file(output)
    doLast {
        // The compiled entrypoints and the generated metadata go in together.
        val staging = layout.buildDirectory.dir("tmp/universalLoader").get().asFile
        staging.deleteRecursively()
        sourceSets.main.get().output.classesDirs.forEach { it.copyRecursively(staging, overwrite = true) }
        generatedMetadata.get().asFile.copyRecursively(staging, overwrite = true)
        KitUniversal.build(
            output.get().asFile, modName, modVersion, features, nodes.map { it.third },
            paperJar.get().archiveFile.get().asFile, spigotJar.get().archiveFile.get().asFile, staging, mcMin, mcMax
        )
    }
}

// Copies the one jar into build/release at the root (run ./gradlew release).
tasks.register<Copy>("releaseJar") {
    dependsOn(":cleanRelease")
    from(universalJar)
    into(rootProject.layout.buildDirectory.dir("release"))
}
