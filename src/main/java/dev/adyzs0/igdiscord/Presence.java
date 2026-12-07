package dev.adyzs0.igdiscord;

import dev.adyzs0.igdiscord.net.Discord;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ServerInfo;

/**
 * Your Discord status: "Playing Minecraft". Only when you turn on "Server in status" does it add where you are -
 * the server's name and address, or "Singleplayer". With your Discord app's id set, it also shows a picture: the
 * "minecraft" art asset, or the server's icon (fetched from api.mcsrvstat.us) while the server is shown. Checked every
 * 2 seconds and only sent when something changed.
 */
public final class Presence {
	private static final long STARTED = System.currentTimeMillis();
	private static String lastKey;
	private static int ticks;

	private Presence() {
	}

	public static void tick(MinecraftClient mc) {
		if (++ticks % 40 != 0)
			return;
		Discord d = Discord.INSTANCE;
		if (d.status() != Discord.Status.ONLINE) {
			lastKey = null;
			return;
		}
		boolean show = Config.get().showServerInStatus;
		String details = null, state = null;
		if (show && mc.world != null) {
			if (mc.isInSingleplayer()) {
				details = "Singleplayer";
			} else {
				ServerInfo s = mc.getCurrentServerEntry();
				if (s != null) {
					details = s.name;
					state = s.address;
				}
			}
		}
		// Pictures need your own Discord app: "minecraft" from its art assets, or the server's icon when it's shown.
		Config cfg = Config.get();
		String appId = cfg.statusPicture && cfg.statusAppId != null && cfg.statusAppId.matches("\\d{15,21}") ? cfg.statusAppId : null;
		String mcPic = appId == null ? null : minecraftAsset(d, appId); // the "minecraft" picture's id, or null
		String large = mcPic, small = null;
		if (appId != null && state != null) {
			String icon = ICONS.get(state);
			if (icon == null && !ICONS.containsKey(state)) {
				ICONS.put(state, null); // asked once per server
				String address = state;
				d.externalAsset(appId, "https://api.mcsrvstat.us/icon/" + address, path -> {
					ICONS.put(address, path);
					lastKey = null; // send again with the picture
				});
			}
			if (icon != null) {
				large = icon;
				small = mcPic;
			}
		}
		String key = d.session() + "|" + d.presenceStatus() + "|" + details + "|" + state + "|" + appId + "|" + large + "|" + small;
		if (key.equals(lastKey))
			return;
		lastKey = key;
		d.setActivity(details, state, STARTED, appId, large, small);
	}

	/** Server address -> its icon as a status picture ("mp:..."), or null while loading / if it failed. */
	private static final java.util.Map<String, String> ICONS = new java.util.HashMap<>();

	// The "minecraft" art asset of your Discord app: Discord wants its id here, not its name (a name shows up black).
	private static String assetsApp, minecraftId;
	private static long assetsAsked;

	private static String minecraftAsset(Discord d, String appId) {
		long now = System.currentTimeMillis();
		// Ask once per app id; if it wasn't there (just uploaded?), ask again every 2 minutes.
		if (!appId.equals(assetsApp) || (minecraftId == null && now - assetsAsked > 120_000)) {
			if (!appId.equals(assetsApp))
				minecraftId = null;
			assetsApp = appId;
			assetsAsked = now;
			d.appAssets(appId, map -> {
				if (!appId.equals(assetsApp))
					return;
				String id = map.get("minecraft");
				if (id != null && !id.equals(minecraftId)) {
					minecraftId = id;
					lastKey = null; // send again with the picture
				}
			});
		}
		return minecraftId;
	}
}
