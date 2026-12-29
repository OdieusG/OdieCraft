package net.fabricmc.api;

/** Compile-time stand-in for Fabric's interface (the real one is on the server; this one is not in the jar). */
public interface ModInitializer {
    void onInitialize();
}
