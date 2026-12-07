package dev.adyzs0.igdiscord.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Everything the chat knows: you, the people in your DMs / group chats, the chats and their loaded messages, and
 * your servers with their channels.
 * Only touched on the game thread (network threads hand their results over with {@code client.execute}).
 */
public final class Store {
	/** Something the screen / notifications may want to react to. */
	public interface Listener {
		void onMessage(DChannel channel, DMessage message, boolean fromMe);
	}

	public DUser me;
	public final Map<String, DUser> users = new HashMap<>();
	/** DMs and group chats. */
	public final Map<String, DChannel> channels = new HashMap<>();
	/** Your servers, in the order Discord sent them. */
	public final Map<String, DGuild> guilds = new LinkedHashMap<>();
	/** Server channels by id. */
	public final Map<String, DChannel> guildChannels = new HashMap<>();
	/** Your server folders in Discord's order (a folder with no id is a single loose server). */
	public record Folder(String id, String name, int color, List<String> guildIds) {
	}

	public final List<Folder> folders = new ArrayList<>();
	/** Friends and requests: user id -> 1 friend, 2 blocked, 3 incoming request, 4 outgoing request. */
	public final Map<String, Integer> relationships = new LinkedHashMap<>();
	/** Messages that mention you, newest first. */
	public final List<DMessage> mentionFeed = new ArrayList<>();
	public boolean mentionsLoaded, mentionsLoading;
	public final List<Listener> listeners = new ArrayList<>();
	/** Chat open in the screen right now (counts as read). */
	public String viewing;

	public DUser user(JsonObject o) {
		String id = Json.str(o, "id");
		DUser u = users.get(id);
		if (u == null) {
			u = DUser.from(o);
			users.put(id, u);
		} else {
			u.update(o);
		}
		return u;
	}

	/** DMs and group chats, most recent first. */
	public List<DChannel> sortedChannels() {
		List<DChannel> list = new ArrayList<>(channels.values());
		list.sort(Comparator.comparingLong(DChannel::sortKey).reversed());
		return list;
	}

	/** A DM, group chat or server channel. */
	public DChannel find(String id) {
		if (id == null)
			return null;
		DChannel c = channels.get(id);
		return c != null ? c : guildChannels.get(id);
	}

	/** Your existing DM with someone, or null. */
	public DChannel dmWith(DUser u) {
		for (DChannel c : channels.values())
			if (c.type == 1 && !c.recipients.isEmpty() && c.recipients.get(0).id.equals(u.id))
				return c;
		return null;
	}

	public void clear() {
		me = null;
		users.clear();
		channels.clear();
		guilds.clear();
		guildChannels.clear();
		folders.clear();
		relationships.clear();
		mentionFeed.clear();
		mentionsLoaded = mentionsLoading = false;
		viewing = null;
	}

	// ---------------------------------------------------------------- READY

	public void ready(JsonObject user, JsonArray userList, JsonArray privateChannels, JsonElement readState,
					  List<JsonObject> guildList, JsonArray mergedMembers, JsonElement guildSettings) {
		clear();
		if (user != null)
			me = user(user);
		if (userList != null)
			for (JsonElement e : userList)
				user(e.getAsJsonObject());
		if (privateChannels != null)
			for (JsonElement e : privateChannels)
				channel(e.getAsJsonObject());
		if (guildList != null)
			for (int i = 0; i < guildList.size(); i++) {
				DGuild g = guild(guildList.get(i));
				if (g != null && g.me == null && mergedMembers != null && i < mergedMembers.size() && mergedMembers.get(i).isJsonArray())
					for (JsonElement e : mergedMembers.get(i).getAsJsonArray())
						if (e.isJsonObject())
							member(g, e.getAsJsonObject());
			}
		guildSettings(guildSettings);
		// Read state: older format is an array, newer {"entries": [...]}.
		JsonArray entries = null;
		if (readState != null && readState.isJsonArray())
			entries = readState.getAsJsonArray();
		else if (readState != null && readState.isJsonObject() && readState.getAsJsonObject().has("entries"))
			entries = readState.getAsJsonObject().getAsJsonArray("entries");
		if (entries != null)
			for (JsonElement e : entries) {
				JsonObject r = e.getAsJsonObject();
				if (Json.integer(r, "read_state_type") != 0)
					continue; // not a channel
				DChannel c = find(Json.str(r, "id"));
				if (c == null)
					continue;
				c.lastReadId = Json.str(r, "last_message_id");
				int mentions = Json.integer(r, "mention_count");
				if (c.isGuild())
					c.mentions = mentions;
				else
					c.unread = mentions; // in DMs every message counts
			}
	}

	/** Muted servers / channels (from your notification settings). */
	private void guildSettings(JsonElement settings) {
		JsonArray entries = null;
		if (settings != null && settings.isJsonArray())
			entries = settings.getAsJsonArray();
		else if (settings != null && settings.isJsonObject() && settings.getAsJsonObject().has("entries"))
			entries = settings.getAsJsonObject().getAsJsonArray("entries");
		if (entries == null)
			return;
		for (JsonElement e : entries) {
			if (!e.isJsonObject())
				continue;
			guildSetting(e.getAsJsonObject());
		}
	}

	/** One server's notification settings (guild_id null = your DMs and group chats). Also USER_GUILD_SETTINGS_UPDATE. */
	public void guildSetting(JsonObject o) {
		String gid = Json.str(o, "guild_id");
		DGuild g = gid == null ? null : guilds.get(gid);
		if (gid != null && g == null)
			return;
		if (g != null)
			g.muted = o.has("muted") && !o.get("muted").isJsonNull() && o.get("muted").getAsBoolean();
		if (o.has("channel_overrides") && o.get("channel_overrides").isJsonArray())
			for (JsonElement ce : o.getAsJsonArray("channel_overrides")) {
				JsonObject co = ce.getAsJsonObject();
				DChannel c = find(Json.str(co, "channel_id"));
				if (c != null)
					c.muted = co.has("muted") && !co.get("muted").isJsonNull() && co.get("muted").getAsBoolean();
			}
	}

	// ---------------------------------------------------------------- servers

	/** Adds or updates a server from READY / GUILD_CREATE / GUILD_UPDATE. */
	public DGuild guild(JsonObject o) {
		String id = Json.str(o, "id");
		if (id == null)
			return null;
		if (o.has("unavailable") && !o.get("unavailable").isJsonNull() && o.get("unavailable").getAsBoolean() && !guilds.containsKey(id))
			return null; // comes later as GUILD_CREATE
		DGuild g = guilds.computeIfAbsent(id, DGuild::new);
		g.permVersion++;
		JsonObject props = o.has("properties") && o.get("properties").isJsonObject() ? o.getAsJsonObject("properties") : o;
		if (props.has("name"))
			g.name = Json.str(props, "name");
		if (props.has("icon"))
			g.icon = Json.str(props, "icon");
		if (props.has("owner_id"))
			g.ownerId = Json.str(props, "owner_id");
		if (o.has("member_count"))
			g.memberCount = Json.integer(o, "member_count");
		if (o.has("roles") && o.get("roles").isJsonArray()) {
			g.roles.clear();
			for (JsonElement e : o.getAsJsonArray("roles"))
				role(g, e.getAsJsonObject());
		}
		if (o.has("channels") && o.get("channels").isJsonArray())
			for (JsonElement e : o.getAsJsonArray("channels")) {
				JsonObject co = e.getAsJsonObject();
				guildChannel(id, co);
			}
		if (o.has("members") && o.get("members").isJsonArray())
			for (JsonElement e : o.getAsJsonArray("members"))
				if (e.isJsonObject())
					member(g, e.getAsJsonObject());
		if (o.has("emojis") && o.get("emojis").isJsonArray())
			emojis(g, o.getAsJsonArray("emojis"));
		if (o.has("voice_states") && o.get("voice_states").isJsonArray()) {
			g.voice.clear();
			for (JsonElement e : o.getAsJsonArray("voice_states"))
				if (e.isJsonObject()) {
					JsonObject v = e.getAsJsonObject();
					v.addProperty("guild_id", id);
					voiceState(v);
				}
		}
		return g;
	}

	/** A server's emojis (from GUILD_CREATE or GUILD_EMOJIS_UPDATE). */
	public void emojis(DGuild g, JsonArray arr) {
		g.emojis.clear();
		for (JsonElement e : arr) {
			if (!e.isJsonObject())
				continue;
			JsonObject em = e.getAsJsonObject();
			boolean available = !em.has("available") || em.get("available").isJsonNull() || em.get("available").getAsBoolean();
			if (available && Json.str(em, "id") != null && Json.str(em, "name") != null)
				g.emojis.add(new DGuild.Emoji(Json.str(em, "id"), Json.str(em, "name"), em.has("animated") && em.get("animated").getAsBoolean()));
		}
	}

	public void emojisUpdate(JsonObject o) {
		DGuild g = guilds.get(Json.str(o, "guild_id"));
		if (g != null && o.has("emojis"))
			emojis(g, o.getAsJsonArray("emojis"));
	}

	// ---------------------------------------------------------------- reactions, typing, jumping

	/** MESSAGE_REACTION_ADD / REMOVE / REMOVE_ALL / REMOVE_EMOJI. */
	public void reaction(String t, JsonObject o) {
		DChannel c = find(Json.str(o, "channel_id"));
		DMessage m = c == null ? null : c.byId(Json.str(o, "message_id"));
		if (m == null)
			return;
		if ("MESSAGE_REACTION_REMOVE_ALL".equals(t)) {
			m.reactions.clear();
			return;
		}
		JsonObject emoji = o.has("emoji") && o.get("emoji").isJsonObject() ? o.getAsJsonObject("emoji") : null;
		if (emoji == null)
			return;
		DMessage.Reaction r = null;
		for (DMessage.Reaction x : m.reactions)
			if (x.same(emoji))
				r = x;
		if ("MESSAGE_REACTION_REMOVE_EMOJI".equals(t)) {
			if (r != null)
				m.reactions.remove(r);
			return;
		}
		boolean mine = me != null && me.id.equals(Json.str(o, "user_id"));
		if ("MESSAGE_REACTION_ADD".equals(t)) {
			if (r == null) {
				r = new DMessage.Reaction(Json.str(emoji, "name"), Json.str(emoji, "id"), emoji.has("animated") && emoji.get("animated").getAsBoolean());
				m.reactions.add(r);
			}
			if (!(mine && r.me)) // our own click already counted it
				r.count++;
			if (mine)
				r.me = true;
		} else if (r != null) {
			if (!(mine && !r.me))
				r.count--;
			if (mine)
				r.me = false;
			if (r.count <= 0)
				m.reactions.remove(r);
		}
	}

	/** TYPING_START: shows "... is typing" for 10 seconds (or until they send). */
	public void typing(JsonObject o) {
		DChannel c = find(Json.str(o, "channel_id"));
		String uid = Json.str(o, "user_id");
		if (c == null || uid == null || (me != null && me.id.equals(uid)))
			return;
		if (o.has("member") && o.get("member").isJsonObject() && c.isGuild()) {
			DGuild g = guilds.get(c.guildId);
			if (g != null) {
				JsonObject mem = o.getAsJsonObject("member");
				if (!mem.has("user") && !mem.has("user_id"))
					mem.addProperty("user_id", uid);
				member(g, mem);
			}
		}
		users.computeIfAbsent(uid, DUser::new);
		c.typing.put(uid, System.currentTimeMillis() + 10_000);
	}

	/** Messages around one message (for jumping to a reply or a search result). Newer ones aren't loaded then. */
	public void around(DChannel c, JsonArray arr) {
		List<DMessage> loaded = new ArrayList<>();
		for (int i = arr.size() - 1; i >= 0; i--)
			loaded.add(DMessage.from(arr.get(i).getAsJsonObject(), this));
		c.messages.clear();
		c.messages.addAll(loaded);
		c.historyLoaded = true;
		c.loadingHistory = false;
		c.noMoreHistory = false;
		c.detached = true;
	}

	/** VOICE_STATE_UPDATE: someone joined / left / moved voice channels in a server. */
	public void voiceState(JsonObject o) {
		DGuild g = guilds.get(Json.str(o, "guild_id"));
		String uid = Json.str(o, "user_id");
		if (g == null || uid == null)
			return;
		if (o.has("member") && o.get("member").isJsonObject())
			member(g, o.getAsJsonObject("member"));
		else
			users.computeIfAbsent(uid, DUser::new);
		String ch = Json.str(o, "channel_id");
		if (ch == null)
			g.voice.remove(uid);
		else
			g.voice.put(uid, ch);
	}

	/** guild_folders from your settings: the server order (and folders) you see in Discord. */
	public void folders(JsonArray arr) {
		if (arr == null)
			return;
		folders.clear();
		for (JsonElement e : arr) {
			if (!e.isJsonObject())
				continue;
			JsonObject f = e.getAsJsonObject();
			List<String> ids = new ArrayList<>();
			if (f.has("guild_ids"))
				for (JsonElement id : f.getAsJsonArray("guild_ids"))
					ids.add(id.getAsString());
			String fid = f.has("id") && !f.get("id").isJsonNull() ? f.get("id").getAsString() : null;
			folders.add(new Folder(fid, Json.str(f, "name"), Json.integer(f, "color"), ids));
		}
	}

	// ---------------------------------------------------------------- friends and presences

	public void relationships(JsonArray arr) {
		if (arr == null)
			return;
		for (JsonElement e : arr)
			if (e.isJsonObject())
				relationshipAdd(e.getAsJsonObject());
	}

	/** RELATIONSHIP_ADD (and READY's list). */
	public void relationshipAdd(JsonObject o) {
		String id = Json.str(o, "id");
		if (id == null)
			return;
		if (o.has("user") && o.get("user").isJsonObject())
			user(o.getAsJsonObject("user"));
		else
			users.computeIfAbsent(id, DUser::new);
		relationships.put(id, Json.integer(o, "type"));
	}

	public void relationshipRemove(JsonObject o) {
		relationships.remove(Json.str(o, "id"));
	}

	public List<DUser> relationshipUsers(int type) {
		List<DUser> out = new ArrayList<>();
		for (Map.Entry<String, Integer> e : relationships.entrySet())
			if (e.getValue() == type && users.get(e.getKey()) != null)
				out.add(users.get(e.getKey()));
		out.sort(Comparator.comparing(u -> u.name().toLowerCase(java.util.Locale.ROOT)));
		return out;
	}

	public int incomingRequests() {
		int n = 0;
		for (int t : relationships.values())
			if (t == 3)
				n++;
		return n;
	}

	/** READY's presences: an array, or {"friends": [...], "guilds": [[...]]}. */
	public void presences(JsonElement p) {
		if (p == null)
			return;
		if (p.isJsonArray()) {
			for (JsonElement e : p.getAsJsonArray())
				if (e.isJsonObject())
					presence(e.getAsJsonObject());
		} else if (p.isJsonObject() && p.getAsJsonObject().has("friends")) {
			presences(p.getAsJsonObject().get("friends"));
		}
	}

	/** PRESENCE_UPDATE: someone's status and what they're doing. */
	public void presence(JsonObject p) {
		String id = p.has("user") && p.get("user").isJsonObject() ? Json.str(p.getAsJsonObject("user"), "id") : Json.str(p, "user_id");
		if (id == null)
			return;
		DUser u = p.has("user") && p.getAsJsonObject("user").has("username") ? user(p.getAsJsonObject("user")) : users.computeIfAbsent(id, DUser::new);
		if (p.has("status"))
			u.status = Json.str(p, "status");
		if (p.has("activities") && p.get("activities").isJsonArray()) {
			u.customStatus = null;
			u.activity = null;
			for (JsonElement e : p.getAsJsonArray("activities")) {
				if (!e.isJsonObject())
					continue;
				JsonObject a = e.getAsJsonObject();
				int type = Json.integer(a, "type");
				if (type == 4) {
					u.customStatus = Json.str(a, "state");
				} else if (u.activity == null) {
					String verb = switch (type) {
						case 1 -> "Streaming";
						case 2 -> "Listening to";
						case 3 -> "Watching";
						case 5 -> "Competing in";
						default -> "Playing";
					};
					String line = verb + " " + Json.str(a, "name");
					String details = Json.str(a, "details"), state = Json.str(a, "state");
					if (details != null)
						line += ": " + details + (type == 2 && state != null ? " - " + state : "");
					u.activity = line;
				}
			}
		}
		DGuild g = guilds.get(Json.str(p, "guild_id"));
		if (g != null && g.members.get(id) != null)
			g.members.get(id).status = u.status;
	}

	/** Bio / pronouns from /users/{id}/profile. */
	public void profile(DUser u, JsonObject o) {
		u.profileLoaded = true;
		u.profileLoading = false;
		if (o == null)
			return;
		JsonObject up = o.has("user_profile") && o.get("user_profile").isJsonObject() ? o.getAsJsonObject("user_profile") : null;
		JsonObject gp = o.has("guild_member_profile") && o.get("guild_member_profile").isJsonObject() ? o.getAsJsonObject("guild_member_profile") : null;
		String bio = gp != null ? Json.str(gp, "bio") : null;
		if (bio == null || bio.isEmpty())
			bio = up != null ? Json.str(up, "bio") : null;
		if ((bio == null || bio.isEmpty()) && o.has("user") && o.get("user").isJsonObject())
			bio = Json.str(o.getAsJsonObject("user"), "bio");
		u.bio = bio == null || bio.isBlank() ? null : bio;
		JsonObject uo = o.has("user") && o.get("user").isJsonObject() ? o.getAsJsonObject("user") : null;
		String banner = up != null && up.has("banner") ? Json.str(up, "banner") : null;
		if (banner == null && uo != null)
			banner = Json.str(uo, "banner");
		u.banner = banner;
		int color = up != null ? Json.integer(up, "accent_color") : 0;
		if (color == 0 && uo != null)
			color = Json.integer(uo, "accent_color");
		u.bannerColor = color;
		String pr = up != null ? Json.str(up, "pronouns") : null;
		u.pronouns = pr == null || pr.isBlank() ? null : pr;
		if (o.has("user") && o.get("user").isJsonObject())
			user(o.getAsJsonObject("user"));
	}

	public void guildDelete(JsonObject o) {
		if (o.has("unavailable") && !o.get("unavailable").isJsonNull() && o.get("unavailable").getAsBoolean())
			return; // outage, not a leave
		DGuild g = guilds.remove(Json.str(o, "id"));
		if (g != null)
			for (DChannel c : g.channels)
				guildChannels.remove(c.id);
	}

	public void role(DGuild g, JsonObject r) {
		long perms = 0;
		try {
			perms = Long.parseLong(Json.str(r, "permissions"));
		} catch (Exception ignored) {
		}
		String id = Json.str(r, "id");
		g.permVersion++;
		g.roles.put(id, new DGuild.Role(id, Json.str(r, "name"), Json.integer(r, "color"), Json.integer(r, "position"), perms));
	}

	/** GUILD_ROLE_CREATE / UPDATE / DELETE. */
	public void roleEvent(JsonObject o, boolean delete) {
		DGuild g = guilds.get(Json.str(o, "guild_id"));
		if (g == null)
			return;
		g.permVersion++;
		if (delete)
			g.roles.remove(Json.str(o, "role_id"));
		else if (o.has("role"))
			role(g, o.getAsJsonObject("role"));
	}

	/** A server channel. Text (0), category (4) and announcement (5) channels are kept; voice, forums etc. aren't. */
	public DChannel guildChannel(String guildId, JsonObject o) {
		int type = Json.integer(o, "type");
		if (type != 0 && type != 4 && type != 5 && type != 2 && type != 13)
			return null;
		DGuild g = guilds.get(guildId);
		if (g == null)
			return null;
		String id = Json.str(o, "id");
		DChannel c = guildChannels.get(id);
		if (c == null) {
			c = new DChannel(id);
			guildChannels.put(id, c);
			g.channels.add(c);
		}
		c.guildId = guildId;
		c.type = type;
		g.permVersion++;
		c.name = Json.str(o, "name");
		c.parentId = Json.str(o, "parent_id");
		c.position = Json.integer(o, "position");
		c.topic = Json.str(o, "topic");
		if (o.has("last_message_id"))
			c.lastMessageId = Json.str(o, "last_message_id");
		if (o.has("permission_overwrites") && o.get("permission_overwrites").isJsonArray()) {
			c.overwrites.clear();
			for (JsonElement e : o.getAsJsonArray("permission_overwrites")) {
				JsonObject ow = e.getAsJsonObject();
				c.overwrites.add(new DChannel.Overwrite(Json.str(ow, "id"), Json.integer(ow, "type"), parseLong(Json.str(ow, "allow")), parseLong(Json.str(ow, "deny"))));
			}
		}
		return c;
	}

	private static long parseLong(String s) {
		try {
			return s == null ? 0 : Long.parseLong(s);
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	public void channelDelete(JsonObject o) {
		String id = Json.str(o, "id");
		channels.remove(id);
		DChannel c = guildChannels.remove(id);
		if (c != null) {
			DGuild g = guilds.get(c.guildId);
			if (g != null)
				g.channels.remove(c);
		}
	}

	/** A member object (from READY, messages, member list, searches). {@code user} may be inside or just user_id. */
	public DGuild.Member member(DGuild g, JsonObject o) {
		DUser u;
		if (o.has("user") && o.get("user").isJsonObject())
			u = user(o.getAsJsonObject("user"));
		else if (o.has("user_id"))
			u = users.computeIfAbsent(Json.str(o, "user_id"), DUser::new);
		else
			return null;
		DGuild.Member m = g.members.computeIfAbsent(u.id, k -> new DGuild.Member(users.get(k)));
		if (o.has("nick"))
			m.nick = Json.str(o, "nick");
		if (o.has("roles") && o.get("roles").isJsonArray()) {
			List<String> roles = new ArrayList<>();
			for (JsonElement e : o.getAsJsonArray("roles"))
				roles.add(e.getAsString());
			m.roles = roles;
		}
		if (o.has("presence") && o.get("presence").isJsonObject())
			m.status = Json.str(o.getAsJsonObject("presence"), "status");
		if (me != null && me.id.equals(u.id)) {
			g.me = m;
			g.permVersion++;
		}
		return m;
	}

	/** GUILD_MEMBER_UPDATE (e.g. your roles changed). */
	public void memberUpdate(JsonObject o) {
		DGuild g = guilds.get(Json.str(o, "guild_id"));
		if (g != null)
			member(g, o);
	}

	/** GUILD_MEMBERS_CHUNK: results of a name search (for @ suggestions). */
	public void membersChunk(JsonObject o) {
		DGuild g = guilds.get(Json.str(o, "guild_id"));
		if (g == null || !o.has("members"))
			return;
		for (JsonElement e : o.getAsJsonArray("members"))
			member(g, e.getAsJsonObject());
	}

	/** GUILD_MEMBER_LIST_UPDATE: the member list shown next to a server channel. */
	public void memberList(JsonObject o) {
		DGuild g = guilds.get(Json.str(o, "guild_id"));
		if (g == null || g.memberListChannel == null)
			return;
		if (o.has("member_count"))
			g.memberCount = Json.integer(o, "member_count");
		if (o.has("online_count"))
			g.onlineCount = Json.integer(o, "online_count");
		if (!o.has("ops"))
			return;
		List<DGuild.ListItem> list = g.memberList;
		for (JsonElement e : o.getAsJsonArray("ops")) {
			JsonObject op = e.getAsJsonObject();
			String kind = Json.str(op, "op");
			if (kind == null)
				continue;
			switch (kind) {
				case "SYNC" -> {
					int start = op.getAsJsonArray("range").get(0).getAsInt();
					JsonArray items = op.getAsJsonArray("items");
					while (list.size() > start)
						list.remove(list.size() - 1);
					while (list.size() < start)
						list.add(null);
					for (JsonElement it : items)
						list.add(listItem(g, it.getAsJsonObject()));
				}
				case "INSERT" -> {
					int i = Json.integer(op, "index");
					if (i >= 0 && i <= list.size())
						list.add(i, listItem(g, op.getAsJsonObject("item")));
				}
				case "UPDATE" -> {
					int i = Json.integer(op, "index");
					if (i >= 0 && i < list.size())
						list.set(i, listItem(g, op.getAsJsonObject("item")));
				}
				case "DELETE" -> {
					int i = Json.integer(op, "index");
					if (i >= 0 && i < list.size())
						list.remove(i);
				}
				default -> {
				}
			}
		}
	}

	private DGuild.ListItem listItem(DGuild g, JsonObject item) {
		if (item.has("group")) {
			JsonObject gr = item.getAsJsonObject("group");
			return new DGuild.ListItem(Json.str(gr, "id"), Json.integer(gr, "count"), null);
		}
		if (item.has("member"))
			return new DGuild.ListItem(null, 0, member(g, item.getAsJsonObject("member")));
		return null;
	}

	/** Adds or updates a DM / group chat (or a server channel) from Discord's channel object. */
	public DChannel channel(JsonObject o) {
		String guildId = Json.str(o, "guild_id");
		if (guildId != null)
			return guildChannel(guildId, o);
		int type = Json.integer(o, "type");
		if (type != 1 && type != 3)
			return null;
		String id = Json.str(o, "id");
		DChannel c = channels.computeIfAbsent(id, DChannel::new);
		c.type = type;
		if (o.has("name"))
			c.name = Json.str(o, "name");
		if (o.has("icon"))
			c.icon = Json.str(o, "icon");
		if (o.has("last_message_id"))
			c.lastMessageId = Json.str(o, "last_message_id");
		if (o.has("owner_id"))
			c.ownerId = Json.str(o, "owner_id");
		if (o.has("recipients") && o.get("recipients").isJsonArray()) {
			c.recipients.clear();
			for (JsonElement e : o.getAsJsonArray("recipients"))
				c.recipients.add(user(e.getAsJsonObject()));
		} else if (o.has("recipient_ids") && o.get("recipient_ids").isJsonArray()) {
			c.recipients.clear();
			for (JsonElement e : o.getAsJsonArray("recipient_ids")) {
				DUser u = users.get(e.getAsString());
				c.recipients.add(u != null ? u : users.computeIfAbsent(e.getAsString(), DUser::new));
			}
		}
		return c;
	}

	// ---------------------------------------------------------------- messages

	public void messageCreate(JsonObject o) {
		String guildId = Json.str(o, "guild_id");
		if (guildId != null) {
			guildMessage(guildId, o);
			return;
		}
		String channelId = Json.str(o, "channel_id");
		DChannel c = channels.get(channelId);
		if (c == null)
			return; // unknown chat (a new DM arrives as CHANNEL_CREATE first)
		DMessage m = DMessage.from(o, this);
		boolean mine = me != null && m.author != null && me.id.equals(m.author.id);
		// Replace our own "sending..." copy.
		if (m.nonce != null)
			c.messages.removeIf(old -> old.pending && m.nonce.equals(old.nonce));
		if (m.author != null)
			c.typing.remove(m.author.id);
		if (c.historyLoaded && !c.detached && c.byId(m.id) == null)
			c.messages.add(m);
		c.lastMessageId = m.id;
		if (mine || channelId.equals(viewing))
			c.lastReadId = m.id;
		else
			c.unread++;
		for (Listener l : listeners)
			l.onMessage(c, m, mine);
	}

	/** A message in a server channel. Only pops up a notification when it mentions you. */
	private void guildMessage(String guildId, JsonObject o) {
		DGuild g = guilds.get(guildId);
		String channelId = Json.str(o, "channel_id");
		DChannel c = guildChannels.get(channelId);
		if (g == null || c == null)
			return; // threads, voice text chats, ...
		if (o.has("member") && o.get("member").isJsonObject() && o.has("author")) {
			JsonObject mem = o.getAsJsonObject("member").deepCopy();
			mem.add("user", o.get("author"));
			member(g, mem);
		}
		DMessage m = DMessage.from(o, this);
		boolean mine = me != null && m.author != null && me.id.equals(m.author.id);
		if (m.nonce != null)
			c.messages.removeIf(old -> old.pending && m.nonce.equals(old.nonce));
		if (m.author != null)
			c.typing.remove(m.author.id);
		if (c.historyLoaded && !c.detached && c.byId(m.id) == null)
			c.messages.add(m);
		c.lastMessageId = m.id;
		if (mine || channelId.equals(viewing)) {
			c.lastReadId = m.id;
			return;
		}
		c.unread++;
		if (mentionsMe(g, o)) {
			c.mentions++;
			if (mentionsLoaded)
				mentionFeed.add(0, m);
			for (Listener l : listeners)
				l.onMessage(c, m, false);
		}
	}

	private boolean mentionsMe(DGuild g, JsonObject o) {
		if (me == null)
			return false;
		if (o.has("mention_everyone") && o.get("mention_everyone").getAsBoolean())
			return true;
		if (o.has("mentions"))
			for (JsonElement e : o.getAsJsonArray("mentions"))
				if (e.isJsonObject() && me.id.equals(Json.str(e.getAsJsonObject(), "id")))
					return true;
		if (o.has("mention_roles") && g.me != null)
			for (JsonElement e : o.getAsJsonArray("mention_roles"))
				if (g.me.roles.contains(e.getAsString()))
					return true;
		return false;
	}

	/** Result of Discord's "recent mentions" list. */
	public void mentions(JsonArray arr) {
		mentionFeed.clear();
		for (JsonElement e : arr)
			mentionFeed.add(DMessage.from(e.getAsJsonObject(), this));
		mentionsLoaded = true;
		mentionsLoading = false;
	}

	public void messageUpdate(JsonObject o) {
		DChannel c = find(Json.str(o, "channel_id"));
		if (c == null)
			return;
		DMessage m = c.byId(Json.str(o, "id"));
		if (m != null)
			m.update(o, this);
	}

	public void messageDelete(JsonObject o) {
		DChannel c = find(Json.str(o, "channel_id"));
		String id = Json.str(o, "id");
		if (c != null && id != null)
			c.messages.removeIf(m -> id.equals(m.id));
	}

	/** You read a chat somewhere else (phone, PC). */
	public void messageAck(JsonObject o) {
		DChannel c = find(Json.str(o, "channel_id"));
		if (c != null) {
			c.lastReadId = Json.str(o, "message_id");
			c.unread = 0;
			c.mentions = 0;
		}
	}

	public void history(DChannel c, JsonArray arr, boolean older) {
		List<DMessage> loaded = new ArrayList<>();
		for (int i = arr.size() - 1; i >= 0; i--) // newest first from Discord
			loaded.add(DMessage.from(arr.get(i).getAsJsonObject(), this));
		if (older) {
			c.messages.addAll(0, loaded);
		} else {
			boolean wasDetached = c.detached;
			c.detached = false;
			// Keep messages that arrived while loading (not the old ones from a jump - those are older).
			List<DMessage> newer = new ArrayList<>(c.messages);
			c.messages.clear();
			c.messages.addAll(loaded);
			for (DMessage m : newer)
				if (m.pending || (!wasDetached && c.byId(m.id) == null))
					c.messages.add(m);
		}
		c.historyLoaded = true;
		c.loadingHistory = false;
		if (arr.size() < 50)
			c.noMoreHistory = true;
	}
}
