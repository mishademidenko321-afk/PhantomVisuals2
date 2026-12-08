package com.phantomvisuals;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;

/** Settings file: .minecraft/config/phantomvisuals.json (created on first launch). */
public class Config {
    public String mob = "creeper";            // "creeper" or "magma_cube"
    public int spawnIntervalTicks = 40;       // how often a spawner tries to spawn
    public int maxMobsPerSpawner = 6;
    public boolean requireGround = false;     // false = mobs spawn in the air at the spawner's height
    public boolean gravity = false;           // true = mobs fall down to the floor
    public int spawnDepth = 12;               // how far below the spawner a floor is searched
    public int spawnRadius = 3;               // horizontal spawn range around the spawner
    public double damagerRadius = 3.0;        // horizontal reach of the damager
    public int damagerIntervalTicks = 20;     // delay between damager hits
    public float damagerDamage = 6.0f;        // damage per hit (creeper has 20 hp, magma cube 4 hp)
    public int loaderChunks = 3;              // 1, 3 or 5
    public int scanRadius = 24;               // radius around the player that is scanned for blocks

    public static Config INSTANCE = new Config();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static void load() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("phantomvisuals.json");
        try {
            if (Files.exists(file)) {
                INSTANCE = GSON.fromJson(Files.readString(file), Config.class);
                if (INSTANCE == null) INSTANCE = new Config();
            } else {
                Files.writeString(file, GSON.toJson(INSTANCE));
            }
        } catch (Exception e) {
            e.printStackTrace();
            INSTANCE = new Config();
        }
    }
}
