import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.objectweb.asm.AnnotationVisitor
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.commons.ClassRemapper
import org.objectweb.asm.commons.Remapper
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Properties
import java.util.jar.Attributes
import java.util.jar.JarOutputStream
import java.util.jar.Manifest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Builds the one OdieCraft jar: every per-version build (Fabric, NeoForge and Forge, each Minecraft range)
 * plus the Paper and Spigot plugins, in a single jar that each loader reads its own way.
 *
 * - Paper reads paper-plugin.yml and runs the Paper code at the top of the jar, as in the Paper jar.
 * - Spigot reads plugin.yml (Paper never does while paper-plugin.yml is there) and runs the Spigot code
 *   (io.github.odieusg.odiecraft.spigot), as in the Spigot jar.
 * - Fabric, NeoForge and Forge read their own metadata (fabric.mod.json, neoforge.mods.toml, mods.toml),
 *   which point at small version-independent entrypoints (io.github.odieusg.odiecraft.loader). Those pick the
 *   build for the running loader and Minecraft version and start the features from it.
 * - Each build's classes are moved under io.github.odieusg.odiecraft.nodes.<build> (mixins under
 *   ...mixins.<build>), so builds for different versions sit side by side. The shared code (each feature's
 *   core, the bundled TOML library) is the same in every build and stays at the top, once.
 * - Their @Mod markers are removed (OdieCraft's entrypoints stand in for them), and every class is
 *   marked as Java 21 bytecode so older loaders can read the jar (Java 25-only servers still run it).
 */
object KitUniversal {
    class Node(val name: String, val loader: String, val mcMin: String, val mcMax: String, val jar: File) {
        /** Package-safe name, e.g. v1_21_1_fabric. */
        val token = "v" + name.replace('.', '_').replace('-', '_')
    }

    private val MOD_ANNOTATIONS = setOf("Lnet/neoforged/fml/common/Mod;", "Lnet/minecraftforge/fml/common/Mod;")
    private const val ROOT = "io/github/odieusg/"

    private class Relocator(val token: String, val ids: Set<String>) : Remapper() {
        override fun map(internalName: String): String {
            if (!internalName.startsWith(ROOT)) return internalName
            val rest = internalName.removePrefix(ROOT)
            val id = rest.substringBefore('/')
            if (id !in ids || '/' !in rest) return internalName
            val tail = rest.substringAfter('/')
            if (tail.startsWith("core/") || tail.startsWith("shadow/")) return internalName
            return if (tail.startsWith("mixin/")) "${ROOT}odiecraft/mixins/$token/$id/${tail.removePrefix("mixin/")}"
            else "${ROOT}odiecraft/nodes/$token/$id/$tail"
        }
    }

    /** Copies a class with the build's package moved, its @Mod marker taken off (and noted), and Java 21 bytecode. */
    private fun transform(bytes: ByteArray, relocator: Relocator, modEntrypoints: MutableMap<String, String>): Pair<String, ByteArray> {
        val reader = ClassReader(bytes)
        val writer = ClassWriter(0)
        var newName = ""
        val stripper = object : ClassVisitor(Opcodes.ASM9, writer) {
            override fun visit(version: Int, access: Int, name: String, signature: String?, superName: String?, interfaces: Array<out String>?) {
                newName = name
                val major = version and 0xFFFF
                super.visit(if (major > Opcodes.V21) Opcodes.V21 else version, access, name, signature, superName, interfaces)
            }

            override fun visitAnnotation(descriptor: String, visible: Boolean): AnnotationVisitor? {
                if (descriptor in MOD_ANNOTATIONS) {
                    return object : AnnotationVisitor(Opcodes.ASM9) {
                        override fun visit(name: String?, value: Any?) {
                            if (name == "value") modEntrypoints[value.toString()] = newName.replace('/', '.')
                        }
                    }
                }
                return super.visitAnnotation(descriptor, visible)
            }
        }
        reader.accept(ClassRemapper(stripper, relocator), 0)
        return newName to writer.toByteArray()
    }

    @Suppress("UNCHECKED_CAST")
    private fun json(text: String) = JsonSlurper().parseText(text) as Map<String, Any?>

    fun build(
        output: File,
        kitName: String,
        kitVersion: String,
        features: List<KitFeature>,
        nodes: List<Node>,
        paperJar: File,
        spigotJar: File,
        loaderClasses: File,
        mcMin: String,
        mcMax: String
    ) {
        val ids = features.map { it.id }.toSet() + "odiecraft"
        val written = HashSet<String>()
        val nodeNames = mutableListOf<String>()
        output.parentFile.mkdirs()

        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            // Forge reads its mixin config from here; the config's plugin hands out the right build's mixins.
            mainAttributes.putValue("MixinConfigs", "odiecraft-forge.mixins.json")
            // Paper: the plugin uses Mojang's names (Hoarder's Order looks Minecraft methods up by them).
            mainAttributes.putValue("paperweight-mappings-namespace", "mojang")
            mainAttributes.putValue("Implementation-Title", kitName)
            mainAttributes.putValue("Implementation-Version", kitVersion)
        }

        JarOutputStream(output.outputStream(), manifest).use { out ->
            fun put(path: String, bytes: ByteArray) {
                if (!written.add(path)) return
                out.putNextEntry(ZipEntry(path).apply { time = 315532800000L })
                out.write(bytes)
                out.closeEntry()
            }
            fun putText(path: String, text: String) = put(path, text.toByteArray(Charsets.UTF_8))

            // 1. The Paper plugin, as built: its code, the features' shared core and the bundled TOML library.
            ZipFile(paperJar).use { zip ->
                for (entry in zip.entries()) {
                    if (entry.isDirectory || entry.name.equals("META-INF/MANIFEST.MF", true)) continue
                    put(entry.name, zip.getInputStream(entry).readBytes())
                }
            }

            // 1b. The Spigot plugin, as built (what it shares with the Paper plugin is already in).
            ZipFile(spigotJar).use { zip ->
                for (entry in zip.entries()) {
                    if (entry.isDirectory || entry.name.equals("META-INF/MANIFEST.MF", true)) continue
                    put(entry.name, zip.getInputStream(entry).readBytes())
                }
            }

            // 2. OdieCraft's version-independent entrypoints and mixin plugin.
            loaderClasses.walkTopDown().filter { it.isFile }.forEach {
                put(it.relativeTo(loaderClasses).invariantSeparatorsPath, it.readBytes())
            }

            // 3. Every build, moved under its own package.
            val mixinOptions = linkedMapOf<String, Any?>()
            for (node in nodes) {
                val relocator = Relocator(node.token, ids)
                val entrypoints = linkedMapOf<String, String>()
                val index = Properties()
                index["name"] = node.name
                index["loader"] = node.loader
                index["min"] = node.mcMin
                index["max"] = node.mcMax
                val mixins = mutableListOf<String>()
                val client = mutableListOf<String>()
                val fabricMain = mutableListOf<String>()
                ZipFile(node.jar).use { zip ->
                    for (entry in zip.entries()) {
                        val name = entry.name
                        if (entry.isDirectory) continue
                        when {
                            name.endsWith(".class") && name.startsWith(ROOT) -> {
                                val (newName, bytes) = transform(zip.getInputStream(entry).readBytes(), relocator, entrypoints)
                                // The kit's own per-build entrypoints aren't needed: the top-level ones stand in.
                                if (newName.startsWith("${ROOT}odiecraft/nodes/") &&
                                    newName.substringAfter("${ROOT}odiecraft/nodes/${node.token}/").startsWith("odiecraft/")) continue
                                put("$newName.class", bytes)
                            }
                            name.endsWith(".mixins.json") -> {
                                val config = json(zip.getInputStream(entry).readBytes().toString(Charsets.UTF_8))
                                val pkg = (config["package"] as String).replace('.', '/')
                                fun relocated(simple: Any?): String {
                                    val full = relocator.map("$pkg/${simple.toString().replace('.', '/')}")
                                    return full.removePrefix("${ROOT}odiecraft/mixins/").replace('/', '.')
                                }
                                (config["mixins"] as List<*>?).orEmpty().mapTo(mixins) { relocated(it) }
                                (config["client"] as List<*>?).orEmpty().mapTo(client) { relocated(it) }
                                for (key in listOf("required", "minVersion", "compatibilityLevel", "injectors")) {
                                    if (key in config && key !in mixinOptions) mixinOptions[key] = config[key]
                                }
                            }
                            name == "fabric.mod.json" -> {
                                val main = ((json(zip.getInputStream(entry).readBytes().toString(Charsets.UTF_8))["entrypoints"]
                                    as Map<*, *>?)?.get("main") as List<*>?).orEmpty()
                                for (className in main) {
                                    val moved = relocator.map(className.toString().replace('.', '/')).replace('/', '.')
                                    if (!moved.contains(".nodes.${node.token}.odiecraft.")) fabricMain += moved
                                }
                            }
                        }
                    }
                }
                index["mixins"] = mixins.joinToString(",")
                index["client"] = client.joinToString(",")
                index["fabric.main"] = fabricMain.joinToString(",")
                for ((modId, className) in entrypoints) {
                    if (modId != "odiecraft") index["entry.$modId"] = className
                }
                val text = ByteArrayOutputStream().also { index.store(it, "OdieCraft build ${node.name}") }.toByteArray()
                put("odiecraft/nodes/${node.token}.properties", text)
                nodeNames += node.token
            }
            putText("odiecraft/nodes.txt", nodeNames.joinToString("\n") + "\n")
            putText("odiecraft/version.txt", kitVersion + "\n")

            // 4. One mixin config per loader; its plugin lists the matching build's mixins.
            for ((loader, plugin) in listOf("fabric" to "Fabric", "neoforge" to "NeoForge", "forge" to "Forge")) {
                val config = linkedMapOf<String, Any?>()
                config.putAll(mixinOptions)
                config["required"] = true
                config["package"] = "io.github.odieusg.odiecraft.mixins"
                config["plugin"] = "io.github.odieusg.odiecraft.loader.KitMixinPlugin\$$plugin"
                config["mixins"] = emptyList<String>()
                putText("odiecraft-$loader.mixins.json", JsonOutput.prettyPrint(JsonOutput.toJson(config)) + "\n")
            }

            // 5. Data files: the features' own (each build has the same ones), with recipes that change format
            //    across versions as pack overlays, which Minecraft applies by its data pack format.
            val overlays = mutableListOf<Map<String, Any>>()
            for (feature in features) {
                for (dir in feature.resourceDirs(mcMax)) addResources(dir, ::put)
                val recipes = File(feature.dir, "src/recipes")
                if (recipes.isDirectory) {
                    // Data pack formats: 1.21.1 is 48; 1.21.2 to 1.21.4 are 57 to 61; 1.21.5 and later read the base.
                    for ((set, range) in listOf("legacy" to listOf(48, 56), "mid" to listOf(57, 70))) {
                        val directory = "odiecraft_${feature.id}_$set"
                        File(recipes, set).walkTopDown().filter { it.isFile }.forEach {
                            put("$directory/" + it.relativeTo(File(recipes, set)).invariantSeparatorsPath, it.readBytes())
                        }
                        overlays += linkedMapOf("formats" to range, "min_format" to range[0], "max_format" to range[1], "directory" to directory)
                    }
                }
            }
            val pack = linkedMapOf<String, Any>(
                "pack" to linkedMapOf(
                    "description" to "$kitName resources",
                    "pack_format" to 34,
                    "supported_formats" to listOf(34, 999),
                    "min_format" to 34,
                    "max_format" to 999
                )
            )
            if (overlays.isNotEmpty()) pack["overlays"] = linkedMapOf("entries" to overlays)
            putText("pack.mcmeta", JsonOutput.prettyPrint(JsonOutput.toJson(pack)) + "\n")
        }
    }

    private fun addResources(dir: File, put: (String, ByteArray) -> Unit) {
        if (!dir.isDirectory) return
        dir.walkTopDown().filter { it.isFile }.forEach {
            val path = it.relativeTo(dir).invariantSeparatorsPath
            if (path == "fabric.mod.json" || path.startsWith("META-INF/") || path.endsWith(".mixins.json")) return@forEach
            put(path, it.readBytes())
        }
    }
}

/** Minecraft version order: 1.21.4 < 1.21.10 < 26.1 < 26.1.2. */
object KitVersions {
    fun compare(a: String, b: String): Int {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }
}
