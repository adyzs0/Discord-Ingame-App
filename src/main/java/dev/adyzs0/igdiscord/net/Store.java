package dev.adyzs0.igdiscord.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Everything the chat knows: you, the people in your DMs / group chats, the chats and their loaded messages.
 * Only touched on the game thread (network threads hand their results over with {@code client.execute}).
 */
public final class Store {
	/** Something the screen / notifications may want to react to. */
	public interface Listener {
		void onMessage(DChannel channel, DMessage message, boolean fromMe);
	}

	public DUser me;
	public final Map<String, DUser> users = new HashMap<>();
	public final Map<String, DChannel> channels = new HashMap<>();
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

	public void clear() {
		me = null;
		users.clear();
		channels.clear();
		viewing = null;
	}

	// ---------------------------------------------------------------- READY

	public void ready(JsonObject user, JsonArray userList, JsonArray privateChannels, JsonElement readState) {
		clear();
		if (user != null)
			me = user(user);
		if (userList != null)
			for (JsonElement e : userList)
				user(e.getAsJsonObject());
		if (privateChannels != null)
			for (JsonElement e : privateChannels)
				channel(e.getAsJsonObject());
		// Read state: older format is an array, newer {"entries": [...]}.
		JsonArray entries = null;
		if (readState != null && readState.isJsonArray())
			entries = readState.getAsJsonArray();
		else if (readState != null && readState.isJsonObject() && readState.getAsJsonObject().has("entries"))
			entries = readState.getAsJsonObject().getAsJsonArray("entries");
		if (entries != null)
			for (JsonElement e : entries) {
				JsonObject r = e.getAsJsonObject();
				DChannel c = channels.get(Json.str(r, "id"));
				if (c != null)
					c.lastReadId = Json.str(r, "last_message_id");
			}
	}

	/** Adds or updates a DM / group chat from Discord's channel object. Ignores server channels. */
	public DChannel channel(JsonObject o) {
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
		if (o.has("guild_id") && !o.get("guild_id").isJsonNull())
			return; // server message: not shown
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

	public void messageUpdate(JsonObject o) {
		DChannel c = channels.get(Json.str(o, "channel_id"));
		if (c == null)
			return;
		DMessage m = c.byId(Json.str(o, "id"));
		if (m != null)
			m.update(o, this);
	}

	public void messageDelete(JsonObject o) {
		DChannel c = channels.get(Json.str(o, "channel_id"));
		String id = Json.str(o, "id");
		if (c != null && id != null)
			c.messages.removeIf(m -> id.equals(m.id));
	}

	/** You read a chat somewhere else (phone, PC). */
	public void messageAck(JsonObject o) {
		DChannel c = channels.get(Json.str(o, "channel_id"));
		if (c != null) {
			c.lastReadId = Json.str(o, "message_id");
			c.unread = 0;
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
