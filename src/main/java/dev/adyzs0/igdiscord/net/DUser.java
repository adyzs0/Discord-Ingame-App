package dev.adyzs0.igdiscord.net;

import com.google.gson.JsonObject;

/** A Discord user (only what the chat needs). */
public final class DUser {
	public final String id;
	public String username;
	public String globalName;
	public String avatar;
	/** online / idle / dnd / offline, or null when Discord hasn't told us (only friends and some server members). */
	public String status;
	/** Their custom status text, and what they're doing ("Playing Minecraft", "Listening to Spotify: ..."). */
	public String customStatus, activity;
	/** From their profile (loaded when you open it). */
	public String bio, pronouns;
	public boolean profileLoaded, profileLoading;
	/** Profile banner picture hash, or the banner colour (0 = none). */
	public String banner;
	public int bannerColor;

	public String bannerUrl() {
		return banner == null ? null : "https://cdn.discordapp.com/banners/" + id + "/" + banner + ".png?size=480";
	}

	public DUser(String id) {
		this.id = id;
	}

	public static DUser from(JsonObject o) {
		DUser u = new DUser(Json.str(o, "id"));
		u.update(o);
		return u;
	}

	public void update(JsonObject o) {
		if (o.has("username"))
			username = Json.str(o, "username");
		if (o.has("global_name"))
			globalName = Json.str(o, "global_name");
		if (o.has("avatar"))
			avatar = Json.str(o, "avatar");
	}

	/** Display name (their nickname if they set one, otherwise their username). */
	public String name() {
		if (globalName != null && !globalName.isEmpty())
			return globalName;
		return username == null ? "Unknown" : username;
	}

	public String avatarUrl() {
		if (avatar != null && !avatar.isEmpty())
			return "https://cdn.discordapp.com/avatars/" + id + "/" + avatar + ".png?size=64";
		long n;
		try {
			n = (Long.parseLong(id) >> 22) % 6;
		} catch (NumberFormatException e) {
			n = 0;
		}
		return "https://cdn.discordapp.com/embed/avatars/" + n + ".png";
	}
}
