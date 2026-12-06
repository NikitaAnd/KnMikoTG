package ru.knmiko.tg.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import ru.knmiko.tg.util.Log;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Загрузка/сохранение конфигов (Gson, без внешних зависимостей). */
public final class ConfigManager {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().setLenient().create();
    private static final Path CONFIG_DIR = Paths.get("config");
    public static final Path CONFIG_FILE = CONFIG_DIR.resolve("knmikotg.json");

    private ConfigManager() {
    }

    public static ModConfig loadConfig() {
        try {
            if (!Files.exists(CONFIG_DIR)) Files.createDirectories(CONFIG_DIR);
            if (!Files.exists(CONFIG_FILE)) {
                ModConfig def = new ModConfig();
                Files.write(CONFIG_FILE, GSON.toJson(def).getBytes(StandardCharsets.UTF_8));
                Log.info("§7Создан конфиг: %s", CONFIG_FILE.toString());
                return def;
            }
            String content = new String(Files.readAllBytes(CONFIG_FILE), StandardCharsets.UTF_8);
            ModConfig cfg = GSON.fromJson(content, ModConfig.class);
            if (cfg == null) cfg = new ModConfig();
            cfg.sanitize();
            return cfg;
        } catch (IOException e) {
            Log.error("§cНе удалось загрузить конфиг: %s", e.getMessage());
            return new ModConfig();
        }
    }

    public static void saveConfig(ModConfig cfg) {
        try {
            if (!Files.exists(CONFIG_DIR)) Files.createDirectories(CONFIG_DIR);
            Files.write(CONFIG_FILE, GSON.toJson(cfg).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.error("§cНе удалось сохранить конфиг: %s", e.getMessage());
        }
    }
}
