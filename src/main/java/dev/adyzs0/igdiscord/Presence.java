package dev.adyzs0.igdiscord;

import dev.adyzs0.igdiscord.net.Discord;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ServerInfo;

/**
 * Your Discord status: "Playing Minecraft". Only when you turn on "Server in status" does it add where you are -
 * the server's name and address, or "Singleplayer". Checked every 2 seconds and only sent when something changed.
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
		String key = d.session() + "|" + d.presenceStatus() + "|" + details + "|" + state;
		if (key.equals(lastKey))
			return;
		lastKey = key;
		d.setActivity(details, state, STARTED);
	}
}
