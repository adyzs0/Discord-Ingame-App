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
			JsonObject o = e.getAsJsonObject();
			DGuild g = guilds.get(Json.str(o, "guild_id"));
			if (g == null)
				continue;
			g.muted = o.has("muted") && !o.get("muted").isJsonNull() && o.get("muted").getAsBoolean();
			if (o.has("channel_overrides") && o.get("channel_overrides").isJsonArray())
				for (JsonElement ce : o.getAsJsonArray("channel_overrides")) {
					JsonObject co = ce.getAsJsonObject();
					DChannel c = guildChannels.get(Json.str(co, "channel_id"));
					if (c != null)
						c.muted = co.has("muted") && !co.get("muted").isJsonNull() && co.get("muted").getAsBoolean();
				}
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
		return g;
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
		if (type != 0 && type != 4 && type != 5)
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
		if (c.historyLoaded && c.byId(m.id) == null)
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
		if (c.historyLoaded && c.byId(m.id) == null)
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
			// Keep messages that arrived while loading.
			List<DMessage> newer = new ArrayList<>(c.messages);
			c.messages.clear();
			c.messages.addAll(loaded);
			for (DMessage m : newer)
				if (m.pending || c.byId(m.id) == null)
					c.messages.add(m);
		}
		c.historyLoaded = true;
		c.loadingHistory = false;
		if (arr.size() < 50)
			c.noMoreHistory = true;
	}
}
