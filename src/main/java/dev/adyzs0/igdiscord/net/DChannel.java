package dev.adyzs0.igdiscord.net;

import java.util.ArrayList;
import java.util.List;

/** A DM (type 1), group chat (type 3), or a server channel (text 0, category 4, announcement 5). */
public final class DChannel {
	/** A server channel's permission override for a role (type 0) or a member (type 1). */
	public record Overwrite(String id, int type, long allow, long deny) {
	}

	public final String id;
	public int type;
	public String name;
	public String icon;
	public final List<DUser> recipients = new ArrayList<>();
	public String lastMessageId;
	public String lastReadId;
	public int unread;
	/** Group chat owner. */
	public String ownerId;

	// Server channels only
	public String guildId, parentId, topic;
	public int position;
	public final List<Overwrite> overwrites = new ArrayList<>();
	/** Messages that mention you and you haven't read. */
	public int mentions;
	public boolean muted;
	/** Cached result of {@link DGuild#permissions} (valid while permStamp == the server's permVersion). */
	public long permCache;
	public int permStamp = -1;
	/** Showing older messages around a jump target: the newest ones aren't loaded ("Jump to present"). */
	public boolean detached;
	/** Who is typing here: user id -> when it stops showing (ms). */
	public final java.util.Map<String, Long> typing = new java.util.HashMap<>();
	/** Why history couldn't load (e.g. no access), or null. */
	public String historyError;

	/** Loaded messages, oldest first. */
	public final List<DMessage> messages = new ArrayList<>();
	public boolean historyLoaded, loadingHistory, noMoreHistory;

	public DChannel(String id) {
		this.id = id;
	}

	public boolean isGroup() {
		return type == 3;
	}

	public boolean isGuild() {
		return guildId != null;
	}

	public boolean isCategory() {
		return type == 4;
	}

	/** Voice or stage channel (you can read its text chat; joining the call happens in Discord). */
	public boolean isVoice() {
		return type == 2 || type == 13;
	}

	public String title() {
		if (name != null && !name.isEmpty())
			return name;
		if (recipients.isEmpty())
			return isGroup() ? "Empty group" : "Unknown";
		if (!isGroup())
			return recipients.get(0).name();
		StringBuilder b = new StringBuilder();
		for (DUser u : recipients) {
			if (b.length() > 0)
				b.append(", ");
			b.append(u.name());
		}
		return b.toString();
	}

	public String iconUrl() {
		if (isGuild())
			return null;
		if (isGroup()) {
			if (icon != null && !icon.isEmpty())
				return "https://cdn.discordapp.com/channel-icons/" + id + "/" + icon + ".png?size=64";
			return null;
		}
		return recipients.isEmpty() ? null : recipients.get(0).avatarUrl();
	}

	/** Snowflake of the newest message (for sorting the list). */
	public long sortKey() {
		return Json.snowflake(lastMessageId != null ? lastMessageId : id);
	}

	public boolean hasUnread() {
		return unread > 0 || (lastMessageId != null && lastReadId != null && Json.snowflake(lastMessageId) > Json.snowflake(lastReadId));
	}

	public DMessage byId(String messageId) {
		for (int i = messages.size() - 1; i >= 0; i--)
			if (messageId.equals(messages.get(i).id))
				return messages.get(i);
		return null;
	}
}
