package dev.adyzs0.igdiscord;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;

/** Settings (config/igdiscord/settings.json). */
public final class Config {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static Config instance;

	/** Pop-up when a message arrives while the chat is closed. */
	public boolean notifications = true;
	/** Quiet ding with the pop-up. */
	public boolean sound = true;
	/** Connect when the game starts (otherwise when you first open the chat). */
	public boolean connectOnStart = true;

	public static Config get() {
		if (instance == null) {
			try {
				Path f = file();
				instance = Files.exists(f) ? GSON.fromJson(Files.readString(f), Config.class) : null;
			} catch (Throwable ignored) {
			}
			if (instance == null)
				instance = new Config();
			instance.save();
		}
		return instance;
	}

	public void save() {
		try {
			Path f = file();
			Files.createDirectories(f.getParent());
			Files.writeString(f, GSON.toJson(this));
		} catch (Throwable ignored) {
		}
	}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("igdiscord").resolve("settings.json");
	}
}
