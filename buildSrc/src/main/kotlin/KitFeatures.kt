import java.io.File
import java.util.Properties

/**
 * One feature mod bundled into OdieCraft: a git submodule under features/ with the same layout as the
 * standalone repo (core/, paper/, src/). The kit reads the feature's own gradle.properties and
 * stonecutter.properties.toml, so its id, name, version and version-specific code stay exactly as in its
 * standalone jar.
 */
class KitFeature(val dir: File) {
    private val properties = Properties().apply {
        File(dir, "gradle.properties").reader().use { load(it) }
    }
    private val nodeTables = KitToml(File(dir, "stonecutter.properties.toml"))

    val id: String = properties.getProperty("mod_id")
    val name: String = properties.getProperty("mod_name")
    /** Paper plugin name: names the feature's plugins/<name> data folder, as in the standalone plugin. */
    val pluginName: String = properties.getProperty("plugin_name")
    val version: String = properties.getProperty("mod_version")
    val group: String = properties.getProperty("mod_group")
    val packagePath: String get() = group.replace('.', '/')

    /** A Stonecutter property for one node, read the way Stonecutter does: [loader."version"], then ["version"], then the top. */
    fun nodeProperty(key: String, minecraftVersion: String, loader: String): String? =
        nodeTables.nodeProperty(key, minecraftVersion, loader)

    /** The feature's Java source folders for one node, with its own src.shared / src.<loader> borrowing. */
    fun javaDirs(loader: String, minecraftVersion: String): List<File> {
        val sharedVersion = nodeProperty("src.shared", minecraftVersion, loader) ?: minecraftVersion
        val loaderVersion = nodeProperty("src.$loader", minecraftVersion, loader) ?: minecraftVersion
        return listOf(
            File(dir, "src/shared/java"),
            File(dir, "src/$loader/java"),
            File(dir, "src/versions/$sharedVersion/shared/java"),
            File(dir, "src/versions/$loaderVersion/$loader/java")
        )
    }

    /** The feature's resource folders for one node (recipes come in three formats where a feature has them). */
    fun resourceDirs(minecraftVersion: String): List<File> {
        val dirs = mutableListOf(File(dir, "src/main/resources"))
        val recipes = File(dir, "src/recipes")
        if (recipes.isDirectory) {
            dirs += File(recipes, when (minecraftVersion) { "1.21.1" -> "legacy"; "1.21.4" -> "mid"; else -> "modern" })
        }
        return dirs
    }

    /** The feature's Paper plugin descriptor (plugin.yml or paper-plugin.yml). */
    val paperDescriptor: File
        get() = listOf("paper-plugin.yml", "plugin.yml").map { File(dir, "paper/src/main/resources/$it") }.first { it.isFile }

    /** The feature's Paper descriptor with its ${'$'}{...} placeholders filled in. */
    fun paperDescriptorText(): String = expand(paperDescriptor.readText())

    fun expand(text: String): String = text
        .replace("\${mod_id}", id)
        .replace("\${mod_name}", name)
        .replace("\${plugin_name}", pluginName)
        .replace("\${mod_version}", version)

    /** A top-level key of the Paper descriptor, such as main or bootstrapper. */
    fun paperKey(key: String): String? = paperDescriptorText().lines()
        .firstOrNull { it.startsWith("$key:") }
        ?.substringAfter(':')?.trim()?.trim('\'', '"')

    /** The indented lines under the descriptor's top-level permissions: key (empty when it has none). */
    fun paperPermissionLines(): List<String> {
        val lines = paperDescriptorText().lines()
        val start = lines.indexOfFirst { it.trimEnd() == "permissions:" }
        if (start < 0) return emptyList()
        return lines.drop(start + 1).takeWhile { it.isBlank() || it.startsWith(" ") }.filter { it.isNotBlank() }
    }

    override fun toString() = "$name $version"

    companion object {
        fun load(rootDir: File, list: String): List<KitFeature> =
            list.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { name ->
                val dir = File(rootDir, "features/$name")
                require(File(dir, "gradle.properties").isFile) {
                    "features/$name is empty. Run: git submodule update --init"
                }
                KitFeature(dir)
            }

    }
}

/** Just enough TOML for stonecutter.properties.toml: [table] headers and key = "value" lines. */
class KitToml(file: File) {
    private val tables = linkedMapOf<String, MutableMap<String, String>>("" to linkedMapOf())

    init {
        var current = ""
        for (raw in file.readLines()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            if (line.startsWith("[") && line.endsWith("]")) {
                current = line.removePrefix("[").removeSuffix("]").replace(" ", "")
                tables.getOrPut(current) { linkedMapOf() }
            } else if ('=' in line) {
                tables.getValue(current)[line.substringBefore('=').trim()] = line.substringAfter('=').trim().trim('"')
            }
        }
    }

    /** A Stonecutter property for one node, read the way Stonecutter does: [loader."version"], then ["version"], then the top. */
    fun nodeProperty(key: String, minecraftVersion: String, loader: String): String? =
        tables["$loader.\"$minecraftVersion\""]?.get(key)
            ?: tables["\"$minecraftVersion\""]?.get(key)
            ?: tables[""]?.get(key)
}
