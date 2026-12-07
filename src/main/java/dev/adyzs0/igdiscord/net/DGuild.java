package dev.adyzs0.igdiscord.net;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A server (guild): its name, icon, roles, text channels and the members seen so far. */
public final class DGuild {
	public static final long ADMIN = 1L << 3, VIEW = 1L << 10, SEND = 1L << 11, HISTORY = 1L << 16;

	public record Role(String id, String name, int color, int position, long permissions) {
	}

	/** A member of this server (only the ones the chat has seen: you, message authors, member list, searches). */
	public static final class Member {
		public final DUser user;
		public String nick;
		public List<String> roles = new ArrayList<>();
		/** online / idle / dnd / offline, or null if unknown. */
		public String status;

		public Member(DUser user) {
			this.user = user;
		}
	}

	/** One row of the member list Discord sends: a group header (role / Online / Offline) or a member. */
	public record ListItem(String groupId, int groupCount, Member member) {
	}

	public final String id;
	public String name = "Server", icon, ownerId;
	public boolean muted;
	public final Map<String, Role> roles = new HashMap<>();
	/** Text, announcement and category channels you can see. */
	public final List<DChannel> channels = new ArrayList<>();
	public final Map<String, Member> members = new HashMap<>();
	public Member me;
	/** Bumped when roles / overwrites / your roles change, so cached channel permissions are recalculated. */
	public int permVersion;
	/** The server's own emojis (still pictures only - animated ones need Nitro to send). */
	public record Emoji(String id, String name, boolean animated) {
		public String url() {
			return "https://cdn.discordapp.com/emojis/" + id + ".png?size=48";
		}

		public String code() {
			return "<" + (animated ? "a" : "") + ":" + name + ":" + id + ">";
		}
	}

	public final List<Emoji> emojis = new ArrayList<>();

	/** Who is in which voice channel: user id -> channel id. */
	public final Map<String, String> voice = new java.util.LinkedHashMap<>();

	/** People in a voice channel. */
	public List<DUser> inVoice(DChannel c, Map<String, DUser> users) {
		List<DUser> out = new ArrayList<>();
		for (Map.Entry<String, String> e : voice.entrySet())
			if (c.id.equals(e.getValue())) {
				DUser u = users.get(e.getKey());
				if (u != null)
					out.add(u);
			}
		return out;
	}

	/** Last channel you had open here (to come back to it). */
	public String lastChannelId;

	/** Member list for {@link #memberListChannel}, in Discord's order. */
	public final List<ListItem> memberList = new ArrayList<>();
	public String memberListChannel;
	public int memberCount, onlineCount;

	public DGuild(String id) {
		this.id = id;
	}

	public String iconUrl() {
		return icon == null || icon.isEmpty() ? null : "https://cdn.discordapp.com/icons/" + id + "/" + icon + ".png?size=64";
	}

	/** "My Cool Server" -> "MCS" (shown when there's no icon). */
	public String initials() {
		StringBuilder b = new StringBuilder();
		for (String w : name.trim().split("\\s+"))
			if (!w.isEmpty() && b.length() < 3)
				b.appendCodePoint(w.codePointAt(0));
		return b.length() == 0 ? "?" : b.toString().toUpperCase(Locale.ROOT);
	}

	/** Name to show for a user here (their server nickname if they have one). */
	public String nameOf(DUser u) {
		Member m = u == null ? null : members.get(u.id);
		return m != null && m.nick != null && !m.nick.isEmpty() ? m.nick : u == null ? "Unknown" : u.name();
	}

	/** Colour of the member's highest coloured role, or 0. */
	public int colorOf(DUser u) {
		Member m = u == null ? null : members.get(u.id);
		if (m == null)
			return 0;
		Role best = null;
		for (String rid : m.roles) {
			Role r = roles.get(rid);
			if (r != null && r.color() != 0 && (best == null || r.position() > best.position()))
				best = r;
		}
		return best == null ? 0 : 0xFF000000 | best.color();
	}

	/** Role names of a member, highest first. */
	public List<String> roleNames(Member m) {
		List<Role> list = new ArrayList<>();
		for (String rid : m.roles) {
			Role r = roles.get(rid);
			if (r != null)
				list.add(r);
		}
		list.sort(Comparator.comparingInt(Role::position).reversed());
		List<String> out = new ArrayList<>();
		for (Role r : list)
			out.add(r.name());
		return out;
	}

	public String groupName(String groupId) {
		if ("online".equals(groupId))
			return "Online";
		if ("offline".equals(groupId))
			return "Offline";
		Role r = roles.get(groupId);
		return r == null ? "Members" : r.name();
	}

	/** Your permissions in a channel (the same rules Discord uses). All bits set if we can't tell. */
	public long permissions(DChannel c) {
		if (c.permStamp == permVersion)
			return c.permCache;
		c.permCache = computePermissions(c);
		c.permStamp = permVersion;
		return c.permCache;
	}

	private long computePermissions(DChannel c) {
		if (me == null)
			return -1L;
		if (ownerId != null && ownerId.equals(me.user.id))
			return -1L;
		Role everyone = roles.get(id);
		long p = everyone != null ? everyone.permissions() : 0;
		for (String rid : me.roles) {
			Role r = roles.get(rid);
			if (r != null)
				p |= r.permissions();
		}
		if ((p & ADMIN) != 0)
			return -1L;
		long roleAllow = 0, roleDeny = 0;
		DChannel.Overwrite everyoneOw = null, memberOw = null;
		for (DChannel.Overwrite o : c.overwrites) {
			if (o.type() == 0 && o.id().equals(id))
				everyoneOw = o;
			else if (o.type() == 0 && me.roles.contains(o.id())) {
				roleAllow |= o.allow();
				roleDeny |= o.deny();
			} else if (o.type() == 1 && o.id().equals(me.user.id))
				memberOw = o;
		}
		if (everyoneOw != null)
			p = (p & ~everyoneOw.deny()) | everyoneOw.allow();
		p = (p & ~roleDeny) | roleAllow;
		if (memberOw != null)
			p = (p & ~memberOw.deny()) | memberOw.allow();
		return p;
	}

	public boolean canView(DChannel c) {
		return (permissions(c) & VIEW) != 0;
	}

	public boolean canSend(DChannel c) {
		return (permissions(c) & SEND) != 0;
	}

	/** Channels you can see, in Discord's order: loose channels, then each category followed by its channels. */
	public List<DChannel> orderedChannels() {
		// Text channels first, then voice (like Discord), each by position.
		Comparator<DChannel> byPos = Comparator.<DChannel>comparingInt(c -> c.isVoice() ? 1 : 0).thenComparingInt(c -> c.position)
				.thenComparingLong(c -> Json.snowflake(c.id));
		List<DChannel> loose = new ArrayList<>(), cats = new ArrayList<>();
		Map<String, List<DChannel>> children = new HashMap<>();
		for (DChannel c : channels) {
			if (c.isCategory())
				cats.add(c);
			else if (!canView(c))
				continue;
			else if (c.parentId == null)
				loose.add(c);
			else
				children.computeIfAbsent(c.parentId, k -> new ArrayList<>()).add(c);
		}
		loose.sort(byPos);
		cats.sort(byPos);
		List<DChannel> out = new ArrayList<>(loose);
		for (DChannel cat : cats) {
			List<DChannel> kids = children.remove(cat.id);
			if (kids == null || kids.isEmpty())
				continue; // empty or all hidden
			kids.sort(byPos);
			out.add(cat);
			out.addAll(kids);
		}
		for (List<DChannel> orphans : children.values()) { // category we don't know about
			orphans.sort(byPos);
			out.addAll(orphans);
		}
		return out;
	}

	public boolean hasUnread() {
		if (muted)
			return false;
		for (DChannel c : channels)
			if (!c.isCategory() && !c.isVoice() && !c.muted && c.hasUnread() && canView(c))
				return true;
		return false;
	}

	public int mentionCount() {
		int n = 0;
		for (DChannel c : channels)
			n += c.mentions;
		return n;
	}
}
