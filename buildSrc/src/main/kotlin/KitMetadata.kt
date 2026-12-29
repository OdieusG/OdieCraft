import groovy.json.JsonOutput
import groovy.json.JsonSlurper

/**
 * The loader metadata for one OdieCraft jar. OdieCraft is the main mod (id odiecraft); each feature
 * keeps its own mod id, entrypoints and mixin config, so worlds, configs and commands carry over from
 * the standalone jars unchanged.
 */
object KitMetadata {
    class Kit(val id: String, val name: String, val version: String)

    private fun description(features: List<KitFeature>) =
        "All of OdieCraft in one jar: " + features.joinToString(", ") { "${it.name} ${it.version}" } + "."

    /** Each package's BuildInfo class (the kit's and every feature's), keyed by its path under the source root. */
    fun buildInfoSources(features: List<KitFeature>, minecraftVersion: String): Map<String, String> =
        (features.map { it.group } + "io.github.odieusg.odiecraft").associate { group ->
            group.replace('.', '/') + "/BuildInfo.java" to """
                package $group;

                public final class BuildInfo {
                    public static final String MINECRAFT_VERSION = "$minecraftVersion";

                    private BuildInfo() {
                    }
                }
            """.trimIndent() + "\n"
        }

    /** The feature's fabric.mod.json, read as data (only its entrypoints and mixins are used). */
    @Suppress("UNCHECKED_CAST")
    private fun fabricJson(feature: KitFeature): Map<String, Any?> =
        JsonSlurper().parseText(feature.expand(java.io.File(feature.dir, "src/main/resources/fabric.mod.json").readText())) as Map<String, Any?>

    /** Mixin configs of every feature, e.g. bottledwisdom.mixins.json. */
    @Suppress("UNCHECKED_CAST")
    fun mixinConfigs(features: List<KitFeature>): List<String> =
        features.flatMap { (fabricJson(it)["mixins"] as List<Any?>?).orEmpty().map { m -> m.toString() } }

    @Suppress("UNCHECKED_CAST")
    fun fabricModJson(
        kit: Kit, version: String, features: List<KitFeature>,
        fabricLoaderVersion: String, mcMin: String, mcMax: String, javaVersion: Int
    ): String {
        val entrypoints = linkedMapOf<String, MutableList<String>>("main" to mutableListOf("io.github.odieusg.odiecraft.fabric.OdieCraftFabric"))
        for (feature in features) {
            val own = fabricJson(feature)["entrypoints"] as Map<String, List<Any?>>? ?: emptyMap()
            for ((kind, list) in own) entrypoints.getOrPut(kind) { mutableListOf() } += list.map { it.toString() }
        }
        val json = linkedMapOf<String, Any?>(
            "schemaVersion" to 1,
            "id" to kit.id,
            "version" to version,
            "name" to kit.name,
            "description" to description(features),
            "environment" to "*",
            // The features' own ids, so anything asking for bottledwisdom, swiftstring, ... finds them.
            "provides" to features.map { it.id },
            "entrypoints" to entrypoints,
            "mixins" to mixinConfigs(features),
            "depends" to linkedMapOf(
                "fabric-api" to "*",
                "fabricloader" to ">=$fabricLoaderVersion",
                "minecraft" to ">=$mcMin <=$mcMax",
                "java" to ">=$javaVersion"
            )
        )
        return JsonOutput.prettyPrint(JsonOutput.toJson(json)) + "\n"
    }

    private fun mcRange(mcMin: String, mcMax: String) = if (mcMin == mcMax) "[$mcMin]" else "[$mcMin,$mcMax]"

    /** META-INF/neoforge.mods.toml (neoforge = true) or META-INF/mods.toml (Forge). */
    fun modsToml(
        kit: Kit, version: String, features: List<KitFeature>, mcMin: String, mcMax: String, neoforge: Boolean,
        mixins: List<String> = mixinConfigs(features)
    ): String = buildString {
        val loaderId = if (neoforge) "neoforge" else "forge"
        val required = if (neoforge) "type=\"required\"" else "mandatory=true"
        appendLine("modLoader=\"javafml\"")
        appendLine("loaderVersion=\"[1,)\"")
        appendLine("license=\"All Rights Reserved\"")
        val mods = listOf(Triple(kit.id, kit.name, version)) +
            features.map { Triple(it.id, "${kit.name}: ${it.name}", "${it.version}+${version.substringAfter('+')}") }
        for ((id, name, modVersion) in mods) {
            appendLine()
            appendLine("[[mods]]")
            appendLine("modId=\"$id\"")
            appendLine("version=\"$modVersion\"")
            appendLine("displayName=\"$name\"")
            if (id == kit.id) appendLine("description=\"${description(features)}\"")
            appendLine("displayTest=\"IGNORE_SERVER_VERSION\"")
        }
        if (neoforge) {
            for (config in mixins) {
                appendLine()
                appendLine("[[mixins]]")
                appendLine("config=\"$config\"")
            }
        }
        for ((id, _, _) in mods) {
            for ((dependency, range) in listOf(loaderId to "[1,)", "minecraft" to mcRange(mcMin, mcMax))) {
                appendLine()
                appendLine("[[dependencies.$id]]")
                appendLine("modId=\"$dependency\"")
                appendLine(required)
                appendLine("versionRange=\"$range\"")
                appendLine("ordering=\"NONE\"")
                appendLine("side=\"BOTH\"")
            }
        }
    }
}
