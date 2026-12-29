plugins {
    `java-library`
    id("com.gradleup.shadow") version "9.2.2"
}

// Every feature's core (rules, config, settings) compiled together. Each feature keeps its own package,
// so nothing overlaps; the one shared library, tomlj, is bundled once for all of them.
val features = KitFeature.load(rootDir, providers.gradleProperty("kit_features").get())
val kitId = providers.gradleProperty("mod_id").get()
val kitName = providers.gradleProperty("mod_name").get()
val kitVersion = providers.gradleProperty("mod_version").get()

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.tomlj:tomlj:1.1.1")

    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.11.4")
}

val generatedSourceDirectory = layout.buildDirectory.dir("generated/sources/modMetadata/java")
val generatedPackDirectory = layout.buildDirectory.dir("generated/pack")

sourceSets {
    main {
        java.setSrcDirs(features.map { File(it.dir, "core/src/main/java") })
        java.srcDir(generatedSourceDirectory)
        resources.setSrcDirs(features.map { File(it.dir, "core/src/main/resources") })
        resources.srcDir(generatedPackDirectory)
    }
    test {
        // Each feature's own core tests run against the kit build too.
        java.setSrcDirs(features.map { File(it.dir, "core/src/test/java") })
        resources.setSrcDirs(features.map { File(it.dir, "core/src/test/resources") })
    }
}

tasks.test {
    useJUnitPlatform()
}

tasks.shadowJar {
    archiveClassifier.set("shadowed")
    relocate("org.tomlj", "io.github.odieusg.odiecraft.shadow.org.tomlj")
    relocate("org.antlr.v4.runtime", "io.github.odieusg.odiecraft.shadow.org.antlr.v4.runtime")
    exclude("org/checkerframework/**")
}

// The class each feature's standalone build generates (BottledWisdom, HoardersOrder, ...) with its
// id, name and version, plus OdieCraft's own, which lists what the kit holds.
val generateModMetadata = tasks.register("generateModMetadata") {
    val list = features.map { listOf(it.id, it.name, it.version, it.group, it.pluginName) }
    inputs.property("features", list)
    inputs.property("kit", listOf(kitId, kitName, kitVersion))
    outputs.dir(generatedSourceDirectory)

    doLast {
        val root = generatedSourceDirectory.get().asFile
        root.deleteRecursively()
        fun write(packageName: String, className: String, body: String) {
            val file = File(root, packageName.replace('.', '/') + "/$className.java")
            file.parentFile.mkdirs()
            file.writeText("package $packageName;\n\n$body")
        }
        for ((id, name, version, group, className) in list) {
            write(
                "$group.core", className,
                """
                public final class $className {
                    public static final String MOD_ID = "$id";
                    public static final String MOD_NAME = "$name";
                    public static final String MOD_VERSION = "$version";

                    private $className() {
                    }

                    public static String loadMessage(String loader, String minecraftVersion) {
                        return MOD_NAME + " loaded (" + loader + " for Minecraft " + minecraftVersion + ")";
                    }
                }
                """.trimIndent() + "\n"
            )
        }
        val featureNames = list.joinToString(", ") { "${it[1]} ${it[2]}" }
        write(
            "io.github.odieusg.odiecraft.core", "OdieCraft",
            """
            public final class OdieCraft {
                public static final String MOD_ID = "$kitId";
                public static final String MOD_NAME = "$kitName";
                public static final String MOD_VERSION = "$kitVersion";
                /** The bundled features with their own versions, as one line. */
                public static final String FEATURES = "$featureNames";

                private OdieCraft() {
                }

                public static String loadMessage(String loader, String minecraftVersion) {
                    return MOD_NAME + " " + MOD_VERSION + " loaded (" + loader + " for Minecraft " + minecraftVersion
                            + ") with " + FEATURES;
                }
            }
            """.trimIndent() + "\n"
        )
    }
}

tasks.named<JavaCompile>("compileJava") {
    dependsOn(generateModMetadata)
}

// A feature with a resource pack (pack/, Gadget Satchel's item models) gets it zipped as <id>-pack.zip,
// the same file and SHA-1 as its standalone jar, with fixed timestamps so it only changes with the pack.
val packZips = features.filter { File(it.dir, "pack").isDirectory }.map { feature ->
    tasks.register<Zip>("packZip_${feature.id}") {
        from(File(feature.dir, "pack"))
        archiveFileName.set("${feature.id}-pack.zip")
        destinationDirectory.set(generatedPackDirectory)
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
}
val packZip = tasks.register("packZip") {
    dependsOn(packZips)
}

tasks.named<ProcessResources>("processResources") {
    dependsOn(packZip)
}
