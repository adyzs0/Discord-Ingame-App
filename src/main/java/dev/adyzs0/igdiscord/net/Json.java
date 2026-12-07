package dev.adyzs0.igdiscord.net;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Small JSON helpers. */
public final class Json {
	private Json() {
	}

	public static String str(JsonObject o, String key) {
		JsonElement e = o == null ? null : o.get(key);
		return e == null || e.isJsonNull() ? null : e.getAsString();
	}

	public static int integer(JsonObject o, String key) {
		JsonElement e = o == null ? null : o.get(key);
		try {
			return e == null || e.isJsonNull() ? 0 : e.getAsInt();
		} catch (Exception ex) {
			return 0;
		}
	}

	public static long snowflake(String id) {
		if (id == null)
			return 0;
		try {
			return Long.parseUnsignedLong(id);
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	/** A new snowflake-like number for message nonces. */
	public static String nonce() {
		return Long.toUnsignedString((System.currentTimeMillis() - 1420070400000L) << 22);
	}
}
