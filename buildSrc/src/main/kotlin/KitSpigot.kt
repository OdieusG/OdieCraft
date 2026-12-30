/**
 * Turns the features' Paper code into Spigot code as the kit compiles it (the feature repos stay as they are).
 * Spigot has the same plugin API minus Paper's additions, so each Paper-only call is swapped for a Spigot one
 * (SpigotText for Adventure text, SpigotCompat for the rest, SpigotNms for Minecraft's own classes). A fix
 * that names a file must find its text there exactly, or the build stops, so a change in a feature can't
 * leave a Paper-only call behind unnoticed (the compiler catches any other).
 */
object KitSpigot {
    private const val K = "io.github.odieusg.odiecraft.spigot"

    /** Swaps used in every file. */
    private val everywhere: List<Pair<Regex, String>> = listOf(
        // Each feature's Paper package moves under OdieCraft's Spigot package (so both can share one jar).
        Regex("""\bio\.github\.odieusg\.(\w+)\.paper\b""") to "$K.$1",
        // Adventure text: Spigot takes chat components and colour-coded strings.
        Regex("""\b(sender|player)\.sendMessage\(""") to "$K.SpigotText.send($1, ",
        Regex("""\bplayer\.sendActionBar\(""") to "$K.SpigotText.actionBar(player, ",
        Regex("""\bmeta\.displayName\(""") to "$K.SpigotText.displayName(meta, ",
        Regex("""\bmeta\.itemName\(\)""") to "$K.SpigotText.itemName(meta)",
        Regex("""\bmeta\.itemName\(""") to "$K.SpigotText.itemName(meta, ",
        Regex("""\bmeta\.lore\(\)""") to "$K.SpigotText.lore(meta)",
        Regex("""\bmeta\.lore\(""") to "$K.SpigotText.lore(meta, ",
        Regex("""\btarget\.name\(\)""") to "$K.SpigotText.name(target)",
        Regex("""\.translationKey\(\)""") to ".getTranslationKey()",
        // Paper's no-snapshot variants; Spigot always copies, which only costs a little.
        Regex("""\.getState\(false\)""") to ".getState()",
        Regex("""\.getTileEntities\(false\)""") to ".getTileEntities()",
        // Each feature's start-up line names the server it runs on.
        Regex("""\.loadMessage\("Paper", """) to ".loadMessage(\"Spigot\", ",
        // Server calls.
        Regex("""\b(getServer\(\)|server)\.getMinecraftVersion\(\)""") to "$K.SpigotCompat.minecraftVersion()",
        Regex("""\bgetServer\(\)\.getCommandMap\(\)""") to "$K.SpigotCompat.commandMap()",
        Regex("""\bxp\.server\(\)\.getCurrentTick\(\)""") to "$K.SpigotCompat.currentTick()",
        // Blocks and entities.
        Regex("""\bfurnace\.setRecipesUsed\(Map\.of\(\)\)""") to "$K.SpigotCompat.clearRecipesUsed(furnace)",
        Regex("""\borb\.getCount\(\)""") to "$K.SpigotCompat.orbCount(orb)",
        Regex("""\borb\.setCount\(""") to "$K.SpigotCompat.setOrbCount(orb, ",
        Regex("""\bplayer\.isInLava\(\)""") to "$K.SpigotCompat.isInLava(player)",
        Regex("""\bblock\.isReplaceable\(\)""") to "$K.SpigotCompat.isReplaceable(block)",
        Regex("""\bplayer\.setPose\(""") to "$K.SpigotCompat.setPose(player, ",
        Regex("""\bplayer\.getVirtualHost\(\)""") to "$K.SpigotCompat.virtualHost(player)",
        Regex("""!(\w+)\.spawnAt\(""") to "!$K.SpigotCompat.spawnAt($1, ",
        // Items in use (bows, crossbows, shields).
        Regex("""\b(mob|entity)\.isHandRaised\(\)""") to "$K.SpigotCompat.isHandRaised($1)",
        Regex("""\.getActiveItem\(\)""") to ".getItemInUse()",
        Regex("""\bplayer\.getActiveItemHand\(\)""") to "$K.SpigotCompat.activeHand(player)",
        Regex("""\bentity\.getActiveItemUsedTime\(\)""") to "$K.SpigotCompat.usedTime(entity)",
        Regex("""\.getActiveItemRemainingTime\(\)""") to ".getItemInUseTicks()",
        Regex("""\.setActiveItemRemainingTime\(""") to ".setItemInUseTicks(",
        Regex("""\bplayer\.clearActiveItem\(\)""") to "$K.SpigotCompat.clearActiveItem(player)",
    )

    /** Fixes for one file: its path under paper/src/main/java, the exact text, and what replaces it. */
    private class FileFix(val path: String, val find: String, val replace: String)

    private val fileFixes = listOf(
        // Spigot's resource pack call takes its prompt as text.
        FileFix("io/github/odieusg/gadgetsatchel/paper/PaperPack.java",
            "HexFormat.of().parseHex(hash), prompt, settings.required());",
            "HexFormat.of().parseHex(hash), $K.SpigotText.legacy(prompt), settings.required());"),
        // Swiftstring's start-up step (its data pack) runs as the plugin loads; see OdieCraftSpigot.
        FileFix("io/github/odieusg/swiftstring/paper/PaperBootstrap.java",
            "import io.papermc.paper.plugin.bootstrap.BootstrapContext;\nimport io.papermc.paper.plugin.bootstrap.PluginBootstrap;\n", ""),
        FileFix("io/github/odieusg/swiftstring/paper/PaperBootstrap.java",
            "public final class PaperBootstrap implements PluginBootstrap {", "public final class PaperBootstrap {"),
        FileFix("io/github/odieusg/swiftstring/paper/PaperBootstrap.java",
            "    @Override\n    public void bootstrap(BootstrapContext context) {",
            "    public void bootstrap($K.SpigotCompat.BootstrapContext context) {"),
        // Hoarder's Order normalises a dispenser's stacked gear before it fires. Spigot has no pre-dispense
        // event; its dispense event comes before the item is used and the handler works the same there.
        FileFix("io/github/odieusg/hoardersorder/paper/PaperListener.java",
            "import io.papermc.paper.event.block.BlockPreDispenseEvent;", "import org.bukkit.event.block.BlockDispenseEvent;"),
        FileFix("io/github/odieusg/hoardersorder/paper/PaperListener.java",
            "public void onPreDispense(BlockPreDispenseEvent event) {", "public void onPreDispense(BlockDispenseEvent event) {"),
        // Bottled Wisdom drops a container's XP when the game itself destroys the block (Paper's
        // BlockDestroyEvent, e.g. /setblock ... destroy). Spigot has no such event; breaking, explosions and
        // the rest work as on Paper.
        FileFix("io/github/odieusg/bottledwisdom/paper/PaperRemovalListener.java",
            "import com.destroystokyo.paper.event.block.BlockDestroyEvent;\n", ""),
        FileFix("io/github/odieusg/bottledwisdom/paper/PaperRemovalListener.java",
            "    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)\n    public void onDestroy(BlockDestroyEvent event) {\n        dropBroken(event.getBlock());\n    }\n",
            ""),
        // Hoarder's Order reaches Minecraft's item stacks by their Mojang names; on Spigot through SpigotNms.
        FileFix("io/github/odieusg/hoardersorder/paper/Nms.java",
            "Class.forName(\"org.bukkit.craftbukkit.inventory.CraftItemStack\")", "$K.SpigotNms.craft(\"inventory.CraftItemStack\")"),
        FileFix("io/github/odieusg/hoardersorder/paper/Nms.java",
            "Class.forName(\"net.minecraft.core.component.DataComponentPatch\").getMethod(\"split\")",
            "$K.SpigotNms.method($K.SpigotNms.forName(\"net.minecraft.core.component.DataComponentPatch\"), \"split\")"),
        FileFix("io/github/odieusg/hoardersorder/paper/Nms.java",
            "return c.getMethod(name, parameters);", "return $K.SpigotNms.method(c, name, parameters);"),
    )

    /** Swaps used only in Nms.java (after its fixes): Mojang names through SpigotNms. */
    private val nms: List<Pair<Regex, String>> = listOf(
        Regex("""Class\.forName\("(net\.minecraft\.[\w.$]+)"\)""") to "$K.SpigotNms.forName(\"$1\")",
        Regex("""\b(\w+)\.getMethod\("""") to "$K.SpigotNms.method($1, \"",
        Regex("""\b(\w+)\.getField\("""") to "$K.SpigotNms.field($1, \"",
    )

    /** The Spigot version of one Paper source file. */
    fun port(path: String, text: String): String {
        var result = text.replace("\r\n", "\n")
        for (fix in fileFixes) {
            if (path != fix.path) continue
            val count = result.split(fix.find).size - 1
            check(count == 1) {
                "OdieCraft's Spigot port no longer fits $path (\"${fix.find.lines().first()}\" found $count times). " +
                    "The feature changed; update buildSrc/src/main/kotlin/KitSpigot.kt."
            }
            result = result.replace(fix.find, fix.replace)
        }
        if (path.endsWith("/Nms.java")) {
            for ((regex, replacement) in nms) result = regex.replace(result, replacement)
        }
        for ((regex, replacement) in everywhere) result = regex.replace(result, replacement)
        return result
    }

    /** Where a ported file goes: each feature's Paper package moves under OdieCraft's Spigot package. */
    fun portedPath(path: String): String = path.replace(Regex("""^io/github/odieusg/(\w+)/paper/"""), "io/github/odieusg/odiecraft/spigot/$1/")
}
