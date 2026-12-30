#!/usr/bin/env python3
"""
Writes spigot/src/main/resources/odiecraft/spigot-names.properties: the names Spigot's server uses at run time
for the few Minecraft classes, methods and fields OdieCraft's Spigot build reaches by reflection (Hoarder's
Order's item stacks, Swiftstring's bow draw, Bottled Wisdom's XP orbs).

Spigot renames Minecraft's classes (its own names, e.g. TileEntity for BlockEntity) and keeps methods and fields
obfuscated (a, b, ...), and both change with every Minecraft version. This reads Mojang's official mappings
(Mojang name -> obfuscated) and Spigot's class mappings (obfuscated -> Spigot name) for each version and keeps
only what OdieCraft asks for. Run it again when a new Spigot version is added:

    python3 tools/spigot_names.py <BuildData git clone> 1.21.1 1.21.2 ...

A key is "<version>|<Spigot class>#<Mojang member>(<Spigot parameter classes>)" for a method,
"<version>|<Spigot class>#<Mojang field>" for a field and "<version>|class|<Mojang class>" for a class;
the value is the run-time name.
"""
import json
import subprocess
import sys
import urllib.request

WANTED = {
    "net.minecraft.world.item.ItemStack": ["getPrototype", "getComponentsPatch", "getItem", "getCount", "setCount",
                                          "getMaxStackSize", "isEmpty", "copyWithCount", "set", "remove"],
    "net.minecraft.core.component.DataComponentPatch": ["split"],
    "net.minecraft.core.component.DataComponentPatch$SplitResult": ["added", "removed"],
    "net.minecraft.core.component.DataComponentMap": ["keySet", "get", "has"],
    "net.minecraft.core.component.PatchedDataComponentMap": ["keySet", "get", "has"],
    # From 1.21.5 DataComponentMap's get comes from this interface.
    "net.minecraft.core.component.DataComponentGetter": ["get", "has"],
    "net.minecraft.core.registries.BuiltInRegistries": ["DATA_COMPONENT_TYPE", "ITEM"],
    "net.minecraft.core.component.DataComponents": ["MAX_STACK_SIZE", "MAX_DAMAGE"],
    "net.minecraft.core.component.DataComponentType": [],
    "net.minecraft.core.Registry": ["getKey"],
    "net.minecraft.core.MappedRegistry": ["getKey"],
    "net.minecraft.core.DefaultedMappedRegistry": ["getKey"],
    "net.minecraft.core.DefaultedRegistry": ["getKey"],
    "net.minecraft.core.WritableRegistry": ["getKey"],
    "net.minecraft.world.entity.LivingEntity": ["getTicksUsingItem", "stopUsingItem"],
    "net.minecraft.world.entity.ExperienceOrb": ["count"],
}
PRIMITIVES = {"int", "long", "boolean", "byte", "short", "char", "float", "double", "void"}


def fetch(url):
    with urllib.request.urlopen(url) as response:
        return response.read().decode("utf-8")


def git(builddata, ref, path):
    return subprocess.run(["git", "-C", builddata, "show", f"{ref}:{path}"], capture_output=True, text=True, check=True).stdout


def parse_mojang(text):
    """Mojang class -> (obf class, [(kind, return, name, params, obf)])."""
    classes = {}
    current = None
    for line in text.splitlines():
        if line.startswith("#") or not line.strip():
            continue
        if not line.startswith(" "):
            mojang, obf = line.rstrip(":").split(" -> ")
            current = (obf, [])
            classes[mojang] = current
            continue
        body, obf = line.strip().split(" -> ")
        body = body.split(":")[-1]  # drop line numbers
        ret, rest = body.split(" ", 1)
        if "(" in rest:
            name, params = rest[:-1].split("(", 1)
            current[1].append(("m", ret, name, [p for p in params.split(",") if p], obf))
        else:
            current[1].append(("f", ret, rest, None, obf))
    return classes


def main():
    builddata, versions = sys.argv[1], sys.argv[2:]
    out = []
    for version in versions:
        ref = json.loads(fetch(f"https://hub.spigotmc.org/versions/{version}.json"))["refs"]["BuildData"]
        info = json.loads(git(builddata, ref, "info.json"))
        spigot_classes = {}
        class_mappings = git(builddata, ref, "mappings/" + info["classMappings"]) if info.get("classMappings") else ""
        for line in class_mappings.splitlines():
            if line.startswith("#") or not line.strip():
                continue
            obf, name = line.split()
            spigot_classes[obf] = name.replace("/", ".")
        packages = {}
        for line in git(builddata, ref, "mappings/" + info["packageMappings"]).splitlines():
            parts = line.split()
            if len(parts) == 2:
                packages[parts[0]] = parts[1].replace("/", ".")
        if "mappingsUrl" in info:
            mojang = parse_mojang(fetch(info["mappingsUrl"]))
        else:
            mojang = None  # an unobfuscated version: Mojang's names are the run-time names

        def spigot_class(mojang_name):
            if mojang is None or mojang_name not in mojang:
                return mojang_name
            obf = mojang[mojang_name][0]
            if obf in spigot_classes:
                return spigot_classes[obf]
            outer, _, inner = obf.partition("$")
            if inner and outer in spigot_classes:
                return spigot_classes[outer] + "$" + inner
            return packages.get("./", "net.minecraft.server.") + obf if "." not in obf else obf

        def type_name(t):
            dims = t.count("[]")
            base = t.replace("[]", "")
            return (base if base in PRIMITIVES or base.startswith("java.") else spigot_class(base)) + "[]" * dims

        for mojang_class, members in WANTED.items():
            runtime_class = spigot_class(mojang_class)
            out.append(f"{version}|class|{mojang_class}={runtime_class}")
            if mojang is None or mojang_class not in mojang:
                continue
            found = {member[2] for member in mojang[mojang_class][1]}
            missing = [m for m in members if m not in found]
            if missing:
                print(f"{version}: {mojang_class} declares none of {missing} (inherited)", file=sys.stderr)
            for kind, ret, name, params, obf in mojang[mojang_class][1]:
                if name not in members:
                    continue
                if kind == "m":
                    signature = ",".join(type_name(p) for p in params)
                    out.append(f"{version}|{runtime_class}#{name}({signature})={obf}")
                else:
                    out.append(f"{version}|{runtime_class}#{name}={obf}")
    print("# Generated by tools/spigot_names.py: Spigot run-time names for the members OdieCraft reaches by reflection.")
    for line in sorted(set(out)):
        print(line)


if __name__ == "__main__":
    main()
