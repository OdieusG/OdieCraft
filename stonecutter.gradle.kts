stonecutter active "26.4.1-fabric"

plugins {
    id("net.fabricmc.fabric-loom-remap") version "1.20.2" apply false
    id("net.fabricmc.fabric-loom") version "1.20.2" apply false
}

stonecutter parameters {
    val (version, loader) = current.project.split('-', limit = 2)

    properties {
        tags(version, loader)
    }
}

// ./gradlew release builds every jar and puts the finished ones in build/release.
val cleanRelease = tasks.register<Delete>("cleanRelease") {
    delete(layout.buildDirectory.dir("release"))
}

// Zips for downloading: one per server type (its jars plus a readme saying which jar fits which
// Minecraft version) and one with every jar. Browsers and chat apps can mangle a bare .jar download.
val releaseZips = tasks.register("releaseZips") {
    val releaseDir = layout.buildDirectory.dir("release")
    val modId = providers.gradleProperty("mod_id").get()
    val modName = providers.gradleProperty("mod_name").get()
    val modVersion = providers.gradleProperty("mod_version").get()
    doLast {
        val dir = releaseDir.get().asFile
        // Oldest Minecraft version first: 1.21.2 before 1.21.11.
        fun versionKey(jar: File) = jar.name.substringAfterLast('+').removeSuffix(".jar").substringBefore('-')
            .split('.').map { it.toIntOrNull() ?: 0 }
        val byVersion = Comparator<File> { a, b ->
            val x = versionKey(a); val y = versionKey(b)
            (0 until maxOf(x.size, y.size)).map { (x.getOrElse(it) { 0 }).compareTo(y.getOrElse(it) { 0 }) }
                .firstOrNull { it != 0 } ?: 0
        }
        val jars = dir.listFiles { f -> f.name.endsWith(".jar") }!!.sortedWith(byVersion)
        val types = linkedMapOf(
            "paper" to "Paper",
            "spigot" to "Spigot",
            "fabric" to "Fabric",
            "neoforge" to "NeoForge",
            "forge" to "Forge"
        )
        val install = mapOf(
            "paper" to "Put the jar in the server's plugins folder.",
            "spigot" to "Put the jar in the server's plugins folder. On Paper, use the Paper jar.",
            "fabric" to "Put the jar in the mods folder, with Fabric API for the same Minecraft version. Needs Fabric Loader 0.20.1 or newer.",
            "neoforge" to "Put the jar in the mods folder.",
            "forge" to "Put the jar in the mods folder."
        )
        fun range(jar: File): String {
            val r = jar.name.substringAfterLast('+').removeSuffix(".jar")
            return if ('-' in r) r.replace("-", " to ") else r
        }
        fun typeOf(jar: File) = jar.name.removePrefix("$modId-").substringBefore('-')
        fun readme(selected: List<File>): String = buildString {
            appendLine("$modName $modVersion")
            appendLine()
            appendLine("One jar with every OdieCraft feature: " +
                KitFeature.load(rootDir, providers.gradleProperty("kit_features").get()).joinToString(", ") + ".")
            appendLine("Don't add a feature's own jar next to it; OdieCraft already has it, with the same configs and commands.")
            appendLine()
            val universal = selected.filter { typeOf(it) !in types.keys }
            if (universal.isNotEmpty()) {
                appendLine("One jar for every server: ${universal.joinToString { it.name }}")
                appendLine("  works on Paper, Spigot, Fabric, NeoForge and Forge, Minecraft ${range(universal.first())}. Install it as below for your server type.")
                appendLine()
                appendLine("Or pick the smaller jar for your server type and Minecraft version. Use one jar only.")
            } else {
                appendLine("Pick the jar for your server type and Minecraft version. Use one jar only.")
            }
            for ((type, label) in types) {
                val ofType = selected.filter { typeOf(it) == type }
                if (ofType.isEmpty()) continue
                appendLine()
                appendLine("$label: ${install[type]}")
                for (jar in ofType) appendLine("  ${jar.name}  ->  Minecraft ${range(jar)}")
            }
            appendLine()
            appendLine("Players don't install anything. Minecraft 1.21.x servers run on Java 21; 26.x servers need Java 25.")
        }
        fun zip(name: String, selected: List<File>) {
            java.util.zip.ZipOutputStream(File(dir, name).outputStream()).use { out ->
                out.putNextEntry(java.util.zip.ZipEntry("README.txt"))
                out.write(readme(selected).replace("\n", "\r\n").toByteArray())
                out.closeEntry()
                for (jar in selected) {
                    out.putNextEntry(java.util.zip.ZipEntry(jar.name))
                    jar.inputStream().use { it.copyTo(out) }
                    out.closeEntry()
                }
            }
        }
        for (type in types.keys) {
            val ofType = jars.filter { typeOf(it) == type }
            if (ofType.isNotEmpty()) zip("$modId-$type-$modVersion.zip", ofType)
        }
        zip("$modId-all-$modVersion.zip", jars)
    }
}

// Resource packs of the features that have one (Gadget Satchel's items), named as in the feature's own
// release, for server owners who host the pack themselves (resource_pack.url in that feature's config).
val releasePack = tasks.register<Copy>("releasePack") {
    dependsOn(cleanRelease)
    dependsOn(":core:packZip")
    val features = KitFeature.load(rootDir, providers.gradleProperty("kit_features").get())
    for (feature in features.filter { File(it.dir, "pack").isDirectory }) {
        from(project(":core").layout.buildDirectory.file("generated/pack/${feature.id}-pack.zip")) {
            rename { "${feature.id}-pack-${feature.version}.zip" }
        }
    }
    into(layout.buildDirectory.dir("release"))
}

tasks.register("release") {
    group = "build"
    description = "Builds every Paper, Spigot, Fabric, NeoForge and Forge jar into build/release, plus download zips and the resource pack."
    dependsOn(releasePack)
    dependsOn(":paper:releaseJar")
    dependsOn(":spigot:releaseJar")
    dependsOn(":universal:releaseJar")
    dependsOn(subprojects.filter { it.name.endsWith("-fabric") || it.name.endsWith("-neoforge") || it.name.endsWith("-forge") }.map { "${it.path}:releaseJar" })
    finalizedBy(releaseZips)
}
