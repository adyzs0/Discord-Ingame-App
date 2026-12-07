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
	/** Chime with the pop-up. Put a notification.wav next to settings.json to use your own sound. */
	public boolean sound = true;
	/** Chime volume, 0 - 1 (also follows the game's master volume). */
	public float soundVolume = 0.7f;
	/** Frosted-glass blur behind the window (turn off on a weak PC). */
	public boolean blur = true;
	/** Discord button on the title screen and pause menu. */
	public boolean menuButton = true;
	/**
	 * Your Discord status always says "Playing Minecraft". With this on it also shows the server's name and address
	 * (or "Singleplayer"). Off by default.
	 */
	public boolean showServerInStatus = false;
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
		return dir().resolve("settings.json");
	}

	public static Path dir() {
		return FabricLoader.getInstance().getConfigDir().resolve("igdiscord");
	}
}
