package dev.adyzs0.igdiscord.net;

import java.util.ArrayList;
import java.util.List;

/** A DM (type 1) or group chat (type 3). */
public final class DChannel {
	public final String id;
	public int type;
	public String name;
	public String icon;
	public final List<DUser> recipients = new ArrayList<>();
	public String lastMessageId;
	public String lastReadId;
	public int unread;

	/** Loaded messages, oldest first. */
	public final List<DMessage> messages = new ArrayList<>();
	public boolean historyLoaded, loadingHistory, noMoreHistory;

	public DChannel(String id) {
		this.id = id;
	}

	public boolean isGroup() {
		return type == 3;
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
