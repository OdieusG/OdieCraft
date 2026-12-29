import java.io.File

/**
 * Small fixes OdieCraft makes where two bundled features meet. Each one changes a few lines of a feature's
 * source as the kit compiles it (the feature's own repo stays as it is), applies only when every feature it
 * involves is in the kit, and stops the build if its anchor text is no longer found exactly once, so a
 * change in the feature can't leave a fix silently unapplied.
 */
object KitPatches {
    class Patch(
        val description: String,
        val featureId: String,
        val needs: Set<String>,
        /** Source root inside the feature, e.g. src/shared/java. */
        val root: String,
        /** File under that root. */
        val file: String,
        val anchor: String,
        val insert: String
    )

    val all = listOf(
        // Hoarder's Order turns modified stacks of unstackable items back to normal and resets the extras.
        // Gadget Satchel's own items (a grappling hook is a carrot on a stick with Gadget Satchel's data) stack
        // by Gadget Satchel's rules: unused ones stack, a used one splits off on its own. Without this, Hoarder's
        // Order kept one hook of a stack and reset the rest to plain carrots on a stick.
        Patch(
            "Hoarder's Order leaves Gadget Satchel items to Gadget Satchel (mods)",
            "hoardersorder", setOf("gadgetsatchel"),
            "src/shared/java", "io/github/odieusg/hoardersorder/stack/Stacks.java",
            anchor = "        if (stack.isEmpty() || !StackRuntime.ready()) {\n            return Action.NONE;\n        }\n",
            insert = "        // OdieCraft: Gadget Satchel's items stack by Gadget Satchel's own rules, so they're left alone here.\n" +
                "        if (io.github.odieusg.gadgetsatchel.item.GadgetItems.kind(stack) != null) {\n" +
                "            return Action.NONE;\n" +
                "        }\n"
        ),
        Patch(
            "Hoarder's Order leaves Gadget Satchel items to Gadget Satchel (Paper)",
            "hoardersorder", setOf("gadgetsatchel"),
            "paper/src/main/java", "io/github/odieusg/hoardersorder/paper/PaperStacks.java",
            anchor = "        Object handle = item == null ? null : nms.handle(item);\n        if (handle == null) {\n            return null;\n        }\n",
            insert = "        // OdieCraft: Gadget Satchel's items stack by Gadget Satchel's own rules, so they're left alone here.\n" +
                "        if (item.hasItemMeta() && io.github.odieusg.gadgetsatchel.core.GadgetKind.byId(item.getItemMeta()\n" +
                "                .getPersistentDataContainer().get(new org.bukkit.NamespacedKey(\"gadgetsatchel\", \"item\"),\n" +
                "                        org.bukkit.persistence.PersistentDataType.STRING)) != null) {\n" +
                "            return null;\n" +
                "        }\n"
        )
    )

    fun active(features: List<KitFeature>): List<Patch> {
        val ids = features.map { it.id }.toSet()
        return all.filter { it.featureId in ids && it.needs.all { need -> need in ids } }
    }

    fun apply(text: String, patch: Patch): String {
        val normalized = text.replace("\r\n", "\n")
        val count = normalized.split(patch.anchor).size - 1
        if (count != 1) {
            throw IllegalStateException(
                "OdieCraft fix \"${patch.description}\" no longer fits ${patch.file} (anchor found $count times). " +
                    "The feature changed; update the fix in buildSrc/src/main/kotlin/KitPatches.kt."
            )
        }
        return normalized.replace(patch.anchor, patch.anchor + patch.insert)
    }

    /** The patched copy of a feature's source root lives here when a fix touches that root. */
    fun patchedDir(output: File, feature: KitFeature, root: String) = File(output, "${feature.id}/$root")

    /** A feature source folder, or its patched copy when a fix changes a file in it. */
    fun redirect(dir: File, features: List<KitFeature>, patches: List<Patch>, output: File): File {
        for (feature in features) {
            for (patch in patches.filter { it.featureId == feature.id }) {
                if (dir.canonicalFile == File(feature.dir, patch.root).canonicalFile) {
                    return patchedDir(output, feature, patch.root)
                }
            }
        }
        return dir
    }

    /** Copies every source root a fix touches into {@code output}, with the fixes applied. */
    fun writePatched(features: List<KitFeature>, patches: List<Patch>, output: File, roots: Set<String>) {
        output.deleteRecursively()
        for (feature in features) {
            val mine = patches.filter { it.featureId == feature.id && it.root in roots }
            for (root in mine.map { it.root }.distinct()) {
                val source = File(feature.dir, root)
                val target = patchedDir(output, feature, root)
                source.copyRecursively(target, overwrite = true)
                for (patch in mine.filter { it.root == root }) {
                    val file = File(target, patch.file)
                    file.writeText(apply(file.readText(), patch))
                }
            }
        }
    }
}
