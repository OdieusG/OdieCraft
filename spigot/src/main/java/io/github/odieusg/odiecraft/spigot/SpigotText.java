package io.github.odieusg.odiecraft.spigot;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.chat.ComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The features' Paper code writes its messages and item names with Adventure text, which Paper speaks and
 * Spigot doesn't. OdieCraft's Spigot build carries Adventure itself and turns that text into what Spigot
 * takes: chat components for messages and the action bar (the player's game still translates them), and
 * colour-coded strings for item names and lore (there, a translated name such as "Iron Chestplate" is
 * written out in English, since Spigot has no way to set a translated item name).
 */
public final class SpigotText {
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();

    private SpigotText() {
    }

    public static void send(CommandSender to, Component message) {
        if (message != null) {
            to.spigot().sendMessage(chat(message));
        }
    }

    public static void send(CommandSender to, String message) {
        to.sendMessage(message);
    }

    public static void actionBar(Player player, Component message) {
        if (message != null) {
            player.spigot().sendMessage(ChatMessageType.ACTION_BAR, chat(message));
        }
    }

    @SuppressWarnings("deprecation")
    private static BaseComponent[] chat(Component message) {
        return ComponentSerializer.parse(GsonComponentSerializer.gson().serialize(message));
    }

    /** Colour-coded text with translated names in English; null stays null. */
    public static String legacy(Component text) {
        return text == null ? null : LEGACY.serialize(english(text));
    }

    /** Like legacy, starting with a reset so an item name or lore line isn't shown in italics unless asked. */
    private static String itemText(Component text) {
        if (text == null) {
            return null;
        }
        boolean italic = text.decoration(TextDecoration.ITALIC) == TextDecoration.State.TRUE;
        return (italic ? "" : "\u00a7r") + legacy(text);
    }

    public static void displayName(ItemMeta meta, Component name) {
        meta.setDisplayName(itemText(name));
    }

    public static void itemName(ItemMeta meta, Component name) {
        meta.setItemName(name == null ? null : legacy(name));
    }

    public static Component itemName(ItemMeta meta) {
        return meta.hasItemName() ? LEGACY.deserialize(meta.getItemName()) : Component.empty();
    }

    public static List<Component> lore(ItemMeta meta) {
        if (!meta.hasLore()) {
            return null;
        }
        List<Component> lines = new ArrayList<>();
        for (String line : meta.getLore()) {
            lines.add(LEGACY.deserialize(line));
        }
        return lines;
    }

    public static void lore(ItemMeta meta, List<? extends Component> lines) {
        if (lines == null) {
            meta.setLore(null);
            return;
        }
        List<String> text = new ArrayList<>();
        for (Component line : lines) {
            text.add(itemText(line));
        }
        meta.setLore(text);
    }

    /** An entity's name as text (its custom name, else its kind). */
    public static Component name(Entity entity) {
        return Component.text(entity.getName());
    }

    /** Swaps translated parts for English, e.g. item.minecraft.iron_chestplate to "Iron Chestplate". */
    private static Component english(Component text) {
        Component result = text;
        if (text instanceof TranslatableComponent translatable) {
            result = Component.text(english(translatable.key()), translatable.style());
        }
        if (!text.children().isEmpty()) {
            List<Component> children = new ArrayList<>();
            for (Component child : text.children()) {
                children.add(english(child));
            }
            result = result.children(children);
        }
        return result;
    }

    static String english(String key) {
        if (key.equals("item.minecraft.experience_bottle")) {
            return "Bottle o' Enchanting";
        }
        String last = key.substring(key.lastIndexOf('.') + 1);
        StringBuilder name = new StringBuilder();
        for (String word : last.split("_")) {
            if (word.isEmpty()) {
                continue;
            }
            if (!name.isEmpty()) {
                name.append(' ');
            }
            name.append(word.substring(0, 1).toUpperCase(Locale.ROOT)).append(word.substring(1));
        }
        return name.toString();
    }

    static TextComponent empty() {
        return Component.empty();
    }
}
