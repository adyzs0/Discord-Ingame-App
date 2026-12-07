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
	/** Adds your Discord app's picture to the status (needs statusAppId). */
	public boolean statusPicture = true;
	/** Your Discord app's Application ID (Developer Portal -> General Information). Not a token. */
	public String statusAppId = "1538343053272817705";
	/** Window position and size as a share of the screen (-1 = centred, default size). */
	public float winX = -1, winY = -1, winW = -1, winH = -1;
	/** Accent colour and background strength (see Settings -> Look). */
	public int accent = 0, opacity = 1;
	/** Servers pinned to the top of the server column. */
	public java.util.List<String> pinnedGuilds = new java.util.ArrayList<>();
	/** Which chats pop up: DMs, group chats, server mentions; group chats only when they mention you. */
	public boolean notifyDMs = true, notifyGroups = true, notifyServers = true, groupMentionsOnly = false;
	/** Pop-up corner (0 top right, 1 top left, 2 bottom right, 3 bottom left) and how long it stays (seconds). */
	public int hudCorner = 0, hudSeconds = 5;
	/** Tighter chat: no pictures next to names, less space between messages. */
	public boolean compactChat = false;
	/** Last emojis you used (shortcode, or "<:name:id>" for server emojis), newest first. */
	public java.util.List<String> recentEmojis = new java.util.ArrayList<>();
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
			if (instance.pinnedGuilds == null)
				instance.pinnedGuilds = new java.util.ArrayList<>();
			if (instance.recentEmojis == null)
				instance.recentEmojis = new java.util.ArrayList<>();
			if (instance.hudSeconds <= 0)
				instance.hudSeconds = 5;
			if (instance.statusAppId == null)
				instance.statusAppId = "";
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
