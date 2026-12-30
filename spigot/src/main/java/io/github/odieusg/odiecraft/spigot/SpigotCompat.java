package io.github.odieusg.odiecraft.spigot;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Furnace;
import org.bukkit.command.CommandMap;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Spigot stand-ins for the Paper calls the features' Paper code makes, each doing the same job with Spigot's
 * API, or with Minecraft's own classes where Spigot has no API (through SpigotNms).
 */
public final class SpigotCompat {
    private SpigotCompat() {
    }

    /** The Minecraft version, e.g. 1.21.1 (Paper: Server#getMinecraftVersion). */
    public static String minecraftVersion() {
        return SpigotNms.VERSION;
    }

    /** The server's command map (Paper: Server#getCommandMap; on Spigot it's on CraftServer). */
    public static CommandMap commandMap() {
        try {
            return (CommandMap) Bukkit.getServer().getClass().getMethod("getCommandMap").invoke(Bukkit.getServer());
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("No command map on this server", exception);
        }
    }

    /** A number that goes up by one every server tick (Paper: Server#getCurrentTick). */
    public static int currentTick() {
        World world = Bukkit.getWorlds().get(0);
        return (int) world.getGameTime();
    }

    /** Clears the smelting XP a furnace has collected (Paper: Furnace#setRecipesUsed(Map.of())). */
    public static void clearRecipesUsed(Furnace furnace) {
        try {
            Method live = null;
            for (Class<?> c = furnace.getClass(); c != null && live == null; c = c.getSuperclass()) {
                for (Method method : c.getDeclaredMethods()) {
                    if (method.getName().equals("getTileEntityFromWorld") && method.getParameterCount() == 0) {
                        live = method;
                    }
                }
            }
            if (live == null) {
                return;
            }
            live.setAccessible(true);
            Object blockEntity = live.invoke(furnace);
            if (blockEntity == null) {
                return;
            }
            // The furnace keeps its smelting XP in one map of recipe to count; found by its type.
            for (Class<?> c = blockEntity.getClass(); c != null; c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    if (Map.class.isAssignableFrom(field.getType())
                            && field.getType().getName().contains("Object2Int")) {
                        field.setAccessible(true);
                        ((Map<?, ?>) field.get(blockEntity)).clear();
                        return;
                    }
                }
            }
        } catch (ReflectiveOperationException exception) {
            Bukkit.getLogger().log(Level.WARNING, "OdieCraft could not clear a furnace's smelting XP", exception);
        }
    }

    /** How many orbs this XP orb stands for after merging (Paper: ExperienceOrb#getCount). */
    public static int orbCount(ExperienceOrb orb) {
        try {
            Object handle = SpigotNms.handle(orb);
            return SpigotNms.field(handle.getClass(), "count").getInt(handle);
        } catch (ReflectiveOperationException exception) {
            return 1;
        }
    }

    /** Paper: ExperienceOrb#setCount. */
    public static void setOrbCount(ExperienceOrb orb, int count) {
        try {
            Object handle = SpigotNms.handle(orb);
            SpigotNms.field(handle.getClass(), "count").setInt(handle, count);
        } catch (ReflectiveOperationException exception) {
            Bukkit.getLogger().log(Level.WARNING, "OdieCraft could not change an XP orb", exception);
        }
    }

    /** Touching lava (Paper: Entity#isInLava). */
    public static boolean isInLava(Entity entity) {
        Location at = entity.getLocation();
        return at.getBlock().getType() == Material.LAVA || at.clone().add(0, 1, 0).getBlock().getType() == Material.LAVA;
    }

    /** Can be built over, like air, grass or snow (Paper: Block#isReplaceable). */
    public static boolean isReplaceable(Block block) {
        Material type = block.getType();
        return type.isAir() || Tag.REPLACEABLE.isTagged(type);
    }

    /**
     * Paper can hold a player in a pose (the sleeping bag's lying down). Spigot has no way to, and Minecraft
     * resets a player's pose every tick, so on Spigot the player rests standing up; the rest works the same.
     */
    public static void setPose(Player player, Pose pose, boolean fixed) {
    }

    /** Paper's Player#getVirtualHost, where the server has it. */
    private static final Method PAPER_VIRTUAL_HOST = paperVirtualHost();
    /** On Spigot: the address each online player typed to join, from their login (see HostListener). */
    private static final Map<java.util.UUID, String> HOSTS = new java.util.concurrent.ConcurrentHashMap<>();

    private static Method paperVirtualHost() {
        try {
            return Player.class.getMethod("getVirtualHost");
        } catch (NoSuchMethodException exception) {
            return null;
        }
    }

    /**
     * The address the player typed to join (Paper: Player#getVirtualHost). Gadget Satchel builds its resource
     * pack link from it; without it the link would say "localhost", which only works on the server's own machine.
     */
    public static InetSocketAddress virtualHost(Player player) {
        if (PAPER_VIRTUAL_HOST != null) {
            try {
                return (InetSocketAddress) PAPER_VIRTUAL_HOST.invoke(player);
            } catch (ReflectiveOperationException | ClassCastException exception) {
                return null;
            }
        }
        String typed = HOSTS.get(player.getUniqueId());
        if (typed == null || typed.isBlank()) {
            return null;
        }
        // "host:port" as the client sent it; keep the host (the pack link adds its own port).
        String host = typed;
        int nul = host.indexOf('\0');
        if (nul >= 0) {
            host = host.substring(0, nul);
        }
        int colon = host.lastIndexOf(':');
        if (colon > 0 && host.indexOf(':') == colon) {
            host = host.substring(0, colon);
        } else if (host.startsWith("[") && host.contains("]")) {
            host = host.substring(1, host.indexOf(']'));
        }
        return InetSocketAddress.createUnresolved(host, 0);
    }

    /** Registered by OdieCraft on servers without Paper's virtual host: remembers the address each player typed. */
    static org.bukkit.event.Listener hostListener() {
        if (PAPER_VIRTUAL_HOST != null) {
            return null;
        }
        return new HostListener();
    }

    private static final class HostListener implements org.bukkit.event.Listener {
        @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.LOWEST)
        public void onLogin(org.bukkit.event.player.PlayerLoginEvent event) {
            HOSTS.put(event.getPlayer().getUniqueId(), event.getHostname());
        }

        @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
        public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) {
            HOSTS.remove(event.getPlayer().getUniqueId());
        }
    }

    /**
     * Paper's Entity#spawnAt spawns an entity made from a snapshot. On Spigot, EntitySnapshot#createEntity with a
     * location has already spawned it, so this only reports whether it's in the world.
     */
    public static boolean spawnAt(Entity entity, Location where) {
        return entity.isValid();
    }

    /** Using an item, such as drawing a bow (Paper: LivingEntity#isHandRaised). */
    public static boolean isHandRaised(LivingEntity entity) {
        if (entity instanceof HumanEntity human) {
            return human.isHandRaised();
        }
        ItemStack use = entity.getItemInUse();
        return use != null && !use.getType().isAir();
    }

    /** Which hand holds the item in use (Paper: LivingEntity#getActiveItemHand). */
    public static EquipmentSlot activeHand(Player player) {
        ItemStack use = player.getItemInUse();
        if (use == null) {
            return EquipmentSlot.HAND;
        }
        ItemStack main = player.getInventory().getItemInMainHand();
        ItemStack off = player.getInventory().getItemInOffHand();
        return !use.equals(main) && use.equals(off) ? EquipmentSlot.OFF_HAND : EquipmentSlot.HAND;
    }

    /** Ticks the item has been in use (Paper: LivingEntity#getActiveItemUsedTime). */
    public static int usedTime(LivingEntity entity) {
        try {
            Object handle = SpigotNms.handle(entity);
            return (int) SpigotNms.method(handle.getClass(), "getTicksUsingItem").invoke(handle);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("OdieCraft could not read how long an item has been used", exception);
        }
    }

    /** Stops using the item (Paper: LivingEntity#clearActiveItem). */
    public static void clearActiveItem(LivingEntity entity) {
        try {
            Object handle = SpigotNms.handle(entity);
            SpigotNms.method(handle.getClass(), "stopUsingItem").invoke(handle);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("OdieCraft could not stop an item's use", exception);
        }
    }

    /** What a Paper bootstrapper is handed; on Spigot, OdieCraft runs it as the plugin loads. */
    public static final class BootstrapContext {
        private final BootstrapLogger logger;

        public BootstrapContext(Logger logger) {
            this.logger = new BootstrapLogger(logger);
        }

        public BootstrapLogger getLogger() {
            return logger;
        }
    }

    public static final class BootstrapLogger {
        private final Logger logger;

        BootstrapLogger(Logger logger) {
            this.logger = logger;
        }

        public void error(String message) {
            logger.severe(message);
        }

        public void info(String message) {
            logger.info(message);
        }
    }
}
