package dev.adyzs0.igdiscord.util;

import com.sun.jna.platform.win32.Crypt32Util;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.util.Util;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Keeps your Discord token on this PC only. On Windows it's locked with Windows' own encryption (DPAPI), so the
 * file is useless on any other PC or Windows account - it can only be opened while logged into YOUR Windows.
 * Nothing is sent anywhere except to Discord itself.
 */
public final class TokenStore {
	private TokenStore() {
	}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("igdiscord").resolve("token.dat");
	}

	private static boolean windows() {
		return Util.getOperatingSystem() == Util.OperatingSystem.WINDOWS;
	}

	public static void save(String token) {
		try {
			byte[] raw = token.getBytes(StandardCharsets.UTF_8);
			byte[] locked = windows() ? Crypt32Util.cryptProtectData(raw) : scramble(raw);
			Path f = file();
			Files.createDirectories(f.getParent());
			Files.write(f, locked);
		} catch (Throwable ignored) {
		}
	}

	/** The saved token, or null. */
	public static String load() {
		try {
			Path f = file();
			if (!Files.exists(f))
				return null;
			byte[] locked = Files.readAllBytes(f);
			byte[] raw = windows() ? Crypt32Util.cryptUnprotectData(locked) : scramble(locked);
			String t = new String(raw, StandardCharsets.UTF_8).trim();
			return t.isEmpty() ? null : t;
		} catch (Throwable t) {
			return null;
		}
	}

	public static void delete() {
		try {
			Files.deleteIfExists(file());
		} catch (Throwable ignored) {
		}
	}

	/** Not real encryption - only so the file isn't plain text on non-Windows systems. */
	private static byte[] scramble(byte[] in) {
		byte[] key = (System.getProperty("user.name", "") + "igd").getBytes(StandardCharsets.UTF_8);
		byte[] out = new byte[in.length];
		for (int i = 0; i < in.length; i++)
			out[i] = (byte) (in[i] ^ key[i % key.length] ^ 0x5A);
		return out;
	}
}
