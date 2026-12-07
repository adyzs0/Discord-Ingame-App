package dev.adyzs0.igdiscord.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/** One message. */
public final class DMessage {
	/** A picture (attachment, or the preview of a link like a GIF). */
	public record Image(String url, int width, int height, String filename) {
	}

	/** A non-image file. */
	public record File(String url, String filename, long size) {
	}

	public String id;
	public String channelId;
	/** Set for server messages. */
	public String guildId;
	public DUser author;
	public String content = "";
	public OffsetDateTime time;
	public boolean edited;
	public int type;
	public String nonce;
	public final List<Image> images = new ArrayList<>();
	public final List<File> files = new ArrayList<>();

	/** The message this one replies to (name + short text), if any. */
	public DUser replyAuthor;
	public String replyText;
	/** What a message we sent was made of, so it can be sent again if it failed. */
	public String retryText, retryFilename;
	public byte[] retryImage;
	public DMessage retryReply;
	public boolean retryPing;
	/** Local copy shown while sending. */
	public boolean pending, failed;

	public static DMessage from(JsonObject o, Store store) {
		DMessage m = new DMessage();
		m.id = Json.str(o, "id");
		m.channelId = Json.str(o, "channel_id");
		m.type = o.has("type") && !o.get("type").isJsonNull() ? o.get("type").getAsInt() : 0;
		m.nonce = Json.str(o, "nonce");
		m.guildId = Json.str(o, "guild_id");
		if (o.has("author") && o.get("author").isJsonObject())
			m.author = store.user(o.getAsJsonObject("author"));
		if (o.has("referenced_message") && o.get("referenced_message").isJsonObject()) {
			JsonObject ref = o.getAsJsonObject("referenced_message");
			if (ref.has("author") && ref.get("author").isJsonObject())
				m.replyAuthor = store.user(ref.getAsJsonObject("author"));
			String t = Json.str(ref, "content");
			m.replyText = t == null || t.isEmpty() ? "(picture or file)" : t.replace('\n', ' ');
		} else if (o.has("message_reference") && m.type == 19) {
			m.replyText = "(original message was deleted)";
		}
		// Remember mentioned people so <@id> shows their name.
		if (o.has("mentions") && o.get("mentions").isJsonArray())
			for (JsonElement e : o.getAsJsonArray("mentions"))
				if (e.isJsonObject())
					store.user(e.getAsJsonObject());
		m.update(o, store);
		return m;
	}

	public void update(JsonObject o, Store store) {
		if (o.has("content"))
			content = Json.str(o, "content");
		if (content == null)
			content = "";
		String ts = Json.str(o, "timestamp");
		if (ts != null)
			try {
				time = OffsetDateTime.parse(ts);
			} catch (Exception ignored) {
			}
		if (o.has("edited_timestamp"))
			edited = !o.get("edited_timestamp").isJsonNull();
		if (o.has("attachments")) {
			images.clear();
			files.clear();
			for (JsonElement e : o.getAsJsonArray("attachments")) {
				JsonObject a = e.getAsJsonObject();
				String type = Json.str(a, "content_type");
				int w = Json.integer(a, "width"), h = Json.integer(a, "height");
				String proxy = Json.str(a, "proxy_url");
				if ((type != null && type.startsWith("image/")) || (w > 0 && h > 0))
					images.add(new Image(proxy != null ? proxy : Json.str(a, "url"), w, h, Json.str(a, "filename")));
				else
					files.add(new File(Json.str(a, "url"), Json.str(a, "filename"), a.has("size") ? a.get("size").getAsLong() : 0));
			}
		}
		if (o.has("embeds") && o.get("embeds").isJsonArray()) {
			JsonArray embeds = o.getAsJsonArray("embeds");
			for (JsonElement e : embeds) {
				JsonObject em = e.getAsJsonObject();
				String kind = Json.str(em, "type");
				JsonObject pic = em.has("image") ? em.getAsJsonObject("image") : em.has("thumbnail") ? em.getAsJsonObject("thumbnail") : null;
				if (pic != null && ("image".equals(kind) || "gifv".equals(kind))) {
					String proxy = Json.str(pic, "proxy_url");
					String url = proxy != null ? proxy : Json.str(pic, "url");
					if (url != null && images.stream().noneMatch(i -> i.url().equals(url)))
						images.add(new Image(url, Json.integer(pic, "width"), Json.integer(pic, "height"), null));
				}
			}
		}
	}

	/** Text for system messages (calls, people added, renames ...), or null for normal messages. */
	public String systemText() {
		String who = author == null ? "Someone" : author.name();
		return switch (type) {
			case 1 -> who + " added someone to the group";
			case 2 -> who + " left or removed someone from the group";
			case 3 -> who + " started a call";
			case 4 -> who + " changed the group name";
			case 5 -> who + " changed the group icon";
			case 6 -> who + " pinned a message";
			case 7 -> who + " joined the server";
			case 8 -> who + " boosted the server";
			default -> null;
		};
	}
}
