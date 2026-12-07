package dev.adyzs0.igdiscord.ui;

import dev.adyzs0.igdiscord.Config;
import dev.adyzs0.igdiscord.net.DChannel;
import dev.adyzs0.igdiscord.net.DGuild;
import dev.adyzs0.igdiscord.net.DMessage;
import dev.adyzs0.igdiscord.net.DUser;
import dev.adyzs0.igdiscord.net.Discord;
import dev.adyzs0.igdiscord.net.Json;
import dev.adyzs0.igdiscord.net.Store;
import dev.adyzs0.igdiscord.util.Emojis;
import dev.adyzs0.igdiscord.util.PastedImage;
import dev.adyzs0.igdiscord.util.RemoteImages;
import dev.adyzs0.igdiscord.util.TokenStore;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.io.File;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The chat window: your servers in a thin column on the far left (with Home = DMs and Mentions on top), then your DMs /
 * group chats or the server's channels, the open chat on the right, and a message box at the bottom with emojis,
 * pictures (Ctrl+V pastes what Screenshot Fixer copied, or pick a recent screenshot) and @ suggestions.
 */
public final class DiscordScreen extends Screen {
	// Dark glass: translucent panels over a blurred game, faint light edges, blurple accents.
	private static final int BG = 0xB4141519, SIDEBAR = 0x50000000, HEADER = 0x38000000, INPUT_BG = 0x48000000,
			HOVER = 0x16FFFFFF, SELECTED = 0x385865F2, TEXT = 0xFFDBDEE1, MUTED = 0xFF949BA4, WHITE = 0xFFFFFFFF,
			BLURPLE = 0xFF5865F2, RED = 0xFFF23F43, GREEN = 0xFF23A55A, YELLOW = 0xFFF0B232, BORDER = 0x30FFFFFF,
			DIVIDER = 0x14FFFFFF, POPUP = 0xEC111215;
	private static final int ROW = 24, HEAD = 20, INPUT_H = 22, EMOJI = 9, LINE = 11, RAIL = 28, CH_ROW = 16, MEM_W = 110,
			RAIL_BG = 0x70000000;
	private static final Pattern MENTION = Pattern.compile("<@!?(\\d+)>"), ROLE_MENTION = Pattern.compile("<@&(\\d+)>"),
			CHANNEL_MENTION = Pattern.compile("<#(\\d+)>");
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

	// Where you were, so reopening the window brings you back there (kept while the game runs).
	private static String navGuildId, navOpenId, navLastDmId;
	private static boolean navMembersOpen;
	/** Collapsed server categories. */
	private static final Set<String> COLLAPSED = new HashSet<>();
	private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");
	private static final DateTimeFormatter DMHM = DateTimeFormatter.ofPattern("dd/MM HH:mm");

	private final Screen parent;
	private final Discord discord = Discord.INSTANCE;
	private final Store store = discord.store;

	private TextFieldWidget input, tokenField;
	private DChannel open;
	/** Server shown in the sidebar, or null for your DMs. */
	private DGuild guild;
	private boolean mentionsOpen, membersOpen, restored;
	private double listScroll, chatScroll, railScroll, memberScroll, mentionsScroll;
	private long memberListAsked;
	/** Tooltip for the server column (drawn last, on top). */
	private String railTip;
	private int railTipY;
	// Profile card
	private DUser profileUser;
	private DGuild profileGuild;
	private int profileX, profileY;
	// @ suggestions
	private final List<DUser> suggestions = new ArrayList<>();
	private int sugIndex, sugStart = -1, sugDismissedAt = -1;
	private String sugQuery = "", lastSearchQuery = "";
	private long lastSearch;
	/** Usernames picked from the suggestions -> user id (turned into real mentions when sending). */
	private final Map<String, String> chosenMentions = new HashMap<>();
	private Boolean placeholderCanSend;
	private PastedImage attachment;
	private String attachmentStatus;
	private boolean emojiPicker, shotPicker, settingsOpen;
	private DMessage.Image viewingImage;
	private final List<Btn> buttons = new ArrayList<>();
	private final Map<DMessage, Layout> layouts = new HashMap<>();
	private int chatContentHeight;

	private record Btn(int x0, int y0, int x1, int y1, Runnable action) {
		boolean over(double x, double y) {
			return x >= x0 && x < x1 && y >= y0 && y < y1;
		}
	}

	/** A piece of a laid-out line: text or an emoji picture at x. */
	private record Seg(int x, String text, String emojiUrl) {
	}

	private record Layout(int width, String content, List<List<Seg>> lines, List<int[]> imageSizes, int height) {
	}

	public DiscordScreen(Screen parent) {
		super(Text.literal("Discord"));
		this.parent = parent;
	}

	public boolean isViewing(DChannel c) {
		return open != null && c != null && open.id.equals(c.id);
	}

	// ---------------------------------------------------------------- layout numbers

	private int px0() {
		return Math.max(8, width / 2 - 280);
	}

	private int px1() {
		return Math.min(width - 8, width / 2 + 280);
	}

	private int railX1() {
		return px0() + RAIL;
	}

	private int py0() {
		return Math.max(8, height / 2 - 150);
	}

	private int py1() {
		return Math.min(height - 8, height / 2 + 150);
	}

	private int sideW() {
		return Math.max(100, Math.min(150, (px1() - px0()) / 3));
	}

	private int chatX0() {
		return railX1() + sideW();
	}

	/** Member list showing on the right? */
	private boolean membersVisible() {
		return membersOpen && !mentionsOpen && open != null && (open.isGroup() || open.isGuild());
	}

	/** Right edge of the chat (left edge of the member list when it's open). */
	private int chatX1() {
		return px1() - (membersVisible() ? MEM_W : 0);
	}

	private DGuild guildOf(DChannel c) {
		return c != null && c.isGuild() ? store.guilds.get(c.guildId) : null;
	}

	private boolean canSendHere() {
		DGuild g = guildOf(open);
		return open != null && (g == null || g.canSend(open));
	}

	private int inputY() {
		return py1() - INPUT_H - 6;
	}

	private int msgTop() {
		return py0() + HEAD;
	}

	private int msgBottom() {
		return inputY() - (attachment != null || attachmentStatus != null ? 44 : 4);
	}

	private boolean loggedIn() {
		return discord.hasToken() && discord.status() != Discord.Status.BAD_TOKEN;
	}

	@Override
	protected void init() {
		// Not connected yet (Connect On Start off, or it was just installed): use the saved token.
		if (!discord.hasToken() && discord.status() != Discord.Status.BAD_TOKEN) {
			String saved = TokenStore.load();
			if (saved != null)
				discord.login(saved);
		}
		int ix = chatX0() + 24, iw = px1() - 24 - ix - 6;
		input = new TextFieldWidget(textRenderer, ix, inputY() + 7, iw, 10, Text.empty());
		input.setMaxLength(2000);
		input.setDrawsBackground(false);
		input.setPlaceholder(Text.literal("Message"));
		addDrawableChild(input);

		int cx = width / 2;
		tokenField = new TextFieldWidget(textRenderer, cx - 110, height / 2 - 4, 220, 16, Text.empty());
		tokenField.setMaxLength(200);
		// Show dots instead of the token.
		tokenField.addFormatter((s, first) -> OrderedText.styledForwardsVisitedString("•".repeat(s.length()), Style.EMPTY));
		addDrawableChild(tokenField);
		if (!restored) { // bring back the server / chat you had open last time
			restored = true;
			membersOpen = navMembersOpen;
			guild = navGuildId == null ? null : store.guilds.get(navGuildId);
			DChannel last = store.find(navOpenId);
			if (last != null && (guild == null ? !last.isGuild() : guild.id.equals(last.guildId)))
				openChat(last);
		}
		updateFocus();
		if (open != null && !mentionsOpen)
			store.viewing = open.id;
	}

	private void updateFocus() {
		boolean login = !loggedIn();
		input.visible = !login && open != null && !mentionsOpen;
		input.active = input.visible;
		tokenField.visible = login;
		tokenField.active = login;
		setFocused(login ? tokenField : input);
	}

	@Override
	public boolean shouldPause() {
		return false;
	}

	@Override
	public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {
		// Frosted glass: the game's own blur (one pass), or just a dim when Blur is off. On the title screen the
		// vanilla background also draws the panorama.
		if (Config.get().blur || client == null || client.world == null)
			super.renderBackground(ctx, mouseX, mouseY, delta);
		ctx.fillGradient(0, 0, width, height, 0x50000000, 0x78000000);
	}

	@Override
	public void close() {
		client.setScreen(parent);
	}

	@Override
	public void removed() {
		store.viewing = null;
		RemoteImages.clearLarge();
		layouts.clear();
	}

	// ---------------------------------------------------------------- render

	@Override
	public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
		buttons.clear();
		boolean login = !loggedIn();
		railTip = null;
		if (tokenField.visible != login || input.visible != (!login && open != null && !mentionsOpen))
			updateFocus();
		if (!login) {
			// The message box follows the chat's width (the member list can take the right side).
			int ix = chatX0() + 24;
			input.setX(ix);
			input.setWidth(Math.max(20, chatX1() - 24 - ix - 6));
			boolean canSend = canSendHere();
			input.setEditable(canSend);
			if (placeholderCanSend == null || placeholderCanSend != canSend) {
				placeholderCanSend = canSend;
				input.setPlaceholder(Text.literal(canSend ? "Message" : "You can't send messages here"));
			}
			updateSuggestions();
		}
		if (login)
			renderLogin(ctx, mouseX, mouseY);
		else
			renderChat(ctx, mouseX, mouseY);
		super.render(ctx, mouseX, mouseY, delta);
		if (!login) {
			renderRailTip(ctx);
			if (profileUser != null)
				renderProfile(ctx, mouseX, mouseY);
		}
		if (!login && viewingImage != null)
			renderImageViewer(ctx);
	}

	private void renderLogin(DrawContext ctx, int mouseX, int mouseY) {
		int cx = width / 2, cy = height / 2;
		int x0 = cx - 130, y0 = cy - 62, x1 = cx + 130, y1 = cy + 64;
		glassPanel(ctx, x0, y0, x1, y1);
		ctx.fill(x0 + 20, y0, x1 - 20, y0 + 1, 0xA05865F2);
		center(ctx, "Log in to Discord", cx, y0 + 10, WHITE);
		center(ctx, "Paste your Discord token (Ctrl+V) and press Enter", cx, y0 + 26, MUTED);
		Glass.panel(ctx, cx - 112, cy - 8, cx + 112, cy + 14, INPUT_BG);
		Glass.edge(ctx, cx - 112, cy - 8, cx + 112, cy + 14, tokenField.isFocused() ? 0x805865F2 : DIVIDER);
		String err = discord.status() == Discord.Status.BAD_TOKEN ? discord.error() : null;
		if (err != null)
			center(ctx, err, cx, cy + 20, RED);
		button(ctx, cx - 40, cy + 32, cx + 40, cy + 46, "Log in", mouseX, mouseY, this::doLogin);
		center(ctx, "Saved only on this PC, locked with Windows encryption.", cx, y1 - 12, 0xFF6D6F78);
	}

	private void doLogin() {
		String t = tokenField.getText().trim();
		if (t.isEmpty())
			return;
		TokenStore.save(t);
		tokenField.setText("");
		discord.login(t);
		updateFocus();
	}

	private void renderChat(DrawContext ctx, int mouseX, int mouseY) {
		int x0 = px0(), y0 = py0(), x1 = px1(), y1 = py1(), rx1 = railX1(), sx1 = chatX0(), cx1 = chatX1();
		if (guild != null && !store.guilds.containsKey(guild.id)) // you left that server
			selectHome();
		Glass.panel(ctx, x0, y0, x1, y1, BG);
		ctx.fill(x0 + 1, y0 + 1, rx1, y1 - 1, RAIL_BG);
		ctx.fill(rx1, y0, sx1, y1, SIDEBAR);
		ctx.fillGradient(x0 + 1, y0 + 1, x1 - 1, y0 + 40, 0x10FFFFFF, 0x00FFFFFF);
		ctx.fill(rx1, y0, rx1 + 1, y1, DIVIDER);
		ctx.fill(sx1, y0, sx1 + 1, y1, DIVIDER);
		Glass.edge(ctx, x0, y0, x1, y1, BORDER);

		renderRail(ctx, mouseX, mouseY, x0, y0, y1);

		// Sidebar header + status
		ctx.fill(rx1 + 1, y0 + HEAD - 1, sx1, y0 + HEAD, DIVIDER);
		int dot = switch (discord.status()) {
			case ONLINE -> store.me != null ? GREEN : YELLOW;
			case CONNECTING -> YELLOW;
			default -> RED;
		};
		ctx.fill(rx1 + 6, y0 + 8, rx1 + 10, y0 + 12, dot);
		String head = discord.status() == Discord.Status.ONLINE ? (store.me != null ? (guild != null ? guild.name : store.me.name()) : "Loading...") : discord.status() == Discord.Status.CONNECTING ? "Connecting..." : "Offline";
		ctx.drawText(textRenderer, textRenderer.trimToWidth(head, sx1 - rx1 - 18), rx1 + 14, y0 + 6, WHITE, false);

		if (guild != null)
			renderGuildList(ctx, mouseX, mouseY, rx1, y0 + HEAD, sx1, y1 - 16);
		else
			renderList(ctx, mouseX, mouseY, rx1, y0 + HEAD, sx1, y1 - 16);

		// Sidebar footer: settings + log out
		int fy = y1 - 16;
		ctx.fill(rx1 + 1, fy, sx1, y1 - 1, HEADER);
		ctx.fill(rx1 + 1, fy, sx1, fy + 1, DIVIDER);
		smallButton(ctx, rx1 + 4, fy + 3, "Settings", mouseX, mouseY, () -> settingsOpen = !settingsOpen);
		smallButton(ctx, sx1 - 4 - textRenderer.getWidth("Log out") - 6, fy + 3, "Log out", mouseX, mouseY, () -> {
			TokenStore.delete();
			discord.logout();
			open = null;
			guild = null;
			mentionsOpen = false;
			profileUser = null;
			navGuildId = navOpenId = navLastDmId = null;
			updateFocus();
		});

		// Chat header
		ctx.fill(sx1 + 1, y0 + HEAD - 1, x1 - 1, y0 + HEAD, DIVIDER);
		if (mentionsOpen) {
			ctx.drawText(textRenderer, "@ Mentions", sx1 + 8, y0 + 6, WHITE, false);
			smallButton(ctx, x1 - 6 - textRenderer.getWidth("Refresh") - 6, y0 + 4, "Refresh", mouseX, mouseY, discord::loadMentions);
			renderMentions(ctx, mouseX, mouseY, sx1, y0 + HEAD, x1, y1);
			if (settingsOpen)
				renderSettings(ctx, mouseX, mouseY, rx1, fy);
			return;
		}
		if (open == null) {
			String hint = store.me == null ? "Loading your chats..." : guild != null ? "Pick a channel on the left" : "Pick a chat on the left";
			center(ctx, hint, (sx1 + x1) / 2, (y0 + y1) / 2 - 4, MUTED);
			if (settingsOpen)
				renderSettings(ctx, mouseX, mouseY, rx1, fy);
			return;
		}
		int titleMax = x1 - sx1 - 12;
		if (open.isGroup() || open.isGuild()) {
			String label = "Members";
			int bw = textRenderer.getWidth(label) + 6, bx = x1 - 6 - bw;
			smallButton(ctx, bx, y0 + 4, label, mouseX, mouseY, this::toggleMembers);
			if (membersOpen)
				outline(ctx, bx, y0 + 4, bx + bw, y0 + 15, BLURPLE);
			titleMax = bx - sx1 - 14;
		}
		String title = (open.isGroup() || open.isGuild() ? "# " : "@ ") + open.title();
		String shown = textRenderer.trimToWidth(title, titleMax);
		ctx.drawText(textRenderer, shown, sx1 + 8, y0 + 6, WHITE, false);
		if (open.isGuild() && open.topic != null && !open.topic.isBlank()) {
			int tx = sx1 + 8 + textRenderer.getWidth(shown) + 8, room = sx1 + 8 + titleMax - tx;
			if (room > 20)
				ctx.drawText(textRenderer, textRenderer.trimToWidth(open.topic.replace('\n', ' '), room), tx, y0 + 6, 0xFF80848E, false);
		}

		renderMessages(ctx, mouseX, mouseY, sx1, msgTop(), cx1, msgBottom());
		renderInput(ctx, mouseX, mouseY, sx1, cx1);
		if (membersVisible())
			renderMembers(ctx, mouseX, mouseY, cx1, y0 + HEAD, x1, y1);
		if (emojiPicker)
			renderEmojiPicker(ctx, mouseX, mouseY, cx1);
		if (shotPicker)
			renderShotPicker(ctx, mouseX, mouseY, sx1);
		renderSuggestions(ctx, mouseX, mouseY, sx1);
		if (settingsOpen)
			renderSettings(ctx, mouseX, mouseY, rx1, fy);
	}

	/** Little settings card above the footer: pop-ups, sound, blur, menu button. */
	private void renderSettings(DrawContext ctx, int mouseX, int mouseY, int x0, int footerY) {
		Config cfg = Config.get();
		String[] labels = {
				"Pop-ups: " + (cfg.notifications ? "on" : "off"),
				"Sound: " + (cfg.sound ? "on" : "off"),
				"Volume: " + Math.round(cfg.soundVolume * 100) + "%",
				"Glass blur: " + (cfg.blur ? "on" : "off"),
				"Menu button: " + (cfg.menuButton ? "on" : "off"),
				"Server in status: " + (cfg.showServerInStatus ? "on" : "off"),
		};
		Runnable[] actions = {
				() -> cfg.notifications = !cfg.notifications,
				() -> cfg.sound = !cfg.sound,
				() -> cfg.soundVolume = cfg.soundVolume >= 0.99f ? 0.1f : Math.min(1f, Math.round(cfg.soundVolume * 10 + 1) / 10f),
				() -> cfg.blur = !cfg.blur,
				() -> cfg.menuButton = !cfg.menuButton,
				() -> cfg.showServerInStatus = !cfg.showServerInStatus,
		};
		int w = 0;
		for (String l : labels)
			w = Math.max(w, textRenderer.getWidth(l));
		w += 16;
		int h = labels.length * 13 + 8, bx = x0 + 4, by1 = footerY - 2, by0 = by1 - h;
		Glass.panel(ctx, bx, by0, bx + w, by1, POPUP);
		Glass.edge(ctx, bx, by0, bx + w, by1, BORDER);
		for (int i = 0; i < labels.length; i++) {
			int ry = by0 + 4 + i * 13;
			boolean over = mouseX >= bx && mouseX < bx + w && mouseY >= ry && mouseY < ry + 13;
			if (over)
				ctx.fill(bx + 2, ry, bx + w - 2, ry + 13, HOVER);
			ctx.drawText(textRenderer, labels[i], bx + 8, ry + 3, over ? WHITE : TEXT, false);
			Runnable a = actions[i];
			buttons.add(new Btn(bx, ry, bx + w, ry + 13, () -> {
				a.run();
				cfg.save();
				if (a == actions[1] && cfg.sound || a == actions[2])
					Chime.preview();
			}));
		}
	}

	// ---------------------------------------------------------------- server column (far left)

	private void renderRail(DrawContext ctx, int mouseX, int mouseY, int x0, int y0, int y1) {
		int y = y0 + 4;
		int dmCount = 0;
		boolean dmUnread = false;
		for (DChannel c : store.channels.values())
			if (c.hasUnread() && !isViewing(c)) {
				dmUnread = true;
				dmCount += Math.max(1, c.unread);
			}
		railItem(ctx, mouseX, mouseY, x0, y, y0, y1, guild == null && !mentionsOpen, dmUnread, null, "DM", BLURPLE, "Direct messages", dmCount, this::selectHome);
		y += 24;
		int mentionTotal = 0;
		for (DGuild g : store.guilds.values())
			if (!g.muted)
				mentionTotal += g.mentionCount();
		railItem(ctx, mouseX, mouseY, x0, y, y0, y1, mentionsOpen, false, null, "@", 0xFF313338, "Mentions", mentionTotal, this::toggleMentions);
		y += 24;
		ctx.fill(x0 + 8, y, x0 + RAIL - 8, y + 1, 0xFF3F4147);
		int top = y + 3;
		List<DGuild> list = new ArrayList<>(store.guilds.values());
		int total = list.size() * 24 + 4;
		railScroll = Math.max(0, Math.min(railScroll, Math.max(0, total - (y1 - top))));
		ctx.enableScissor(x0, top, x0 + RAIL, y1);
		for (int i = 0; i < list.size(); i++) {
			DGuild g = list.get(i);
			int gy = top + 2 + i * 24 - (int) railScroll;
			if (gy + 24 < top || gy > y1)
				continue;
			int mentions = g.muted ? 0 : g.mentionCount();
			railItem(ctx, mouseX, mouseY, x0, gy, top, y1, guild == g && !mentionsOpen, g.hasUnread(), g.iconUrl(), g.initials(),
					0xFF313338, g.name, mentions, () -> selectGuild(g));
		}
		ctx.disableScissor();
	}

	/** One round-ish button in the server column, with Discord's white pill (selected / unread) and red count. */
	private void railItem(DrawContext ctx, int mx, int my, int x0, int y, int clipTop, int clipBottom, boolean selected,
						  boolean unread, String iconUrl, String label, int bg, String tip, int badge, Runnable action) {
		int ix = x0 + 4, size = 20;
		if (selected)
			ctx.fill(x0, y + 2, x0 + 2, y + 18, WHITE);
		else if (unread)
			ctx.fill(x0, y + 7, x0 + 2, y + 13, WHITE);
		RemoteImages.Loaded tex = iconUrl == null ? null : RemoteImages.get(iconUrl, size * RemoteImages.guiScale(), size * RemoteImages.guiScale());
		if (tex != null) {
			ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex.id(), ix, y, 0f, 0f, size, size, tex.width(), tex.height(), tex.width(), tex.height());
		} else {
			ctx.fill(ix, y, ix + size, y + size, selected ? BLURPLE : bg);
			String l = label;
			while (l.length() > 1 && textRenderer.getWidth(l) > size - 2)
				l = l.substring(0, l.length() - 1);
			center(ctx, l, ix + size / 2, y + 6, WHITE);
		}
		if (badge > 0)
			badge(ctx, ix + size + 1, y + size + 1, badge);
		boolean over = mx >= x0 && mx < x0 + RAIL && my >= y && my < y + 22 && my >= clipTop && my < clipBottom;
		if (over) {
			railTip = tip;
			railTipY = y + 6;
			buttons.add(new Btn(x0, Math.max(y, clipTop), x0 + RAIL, Math.min(y + 22, clipBottom), action));
		}
	}

	/** Red count bubble whose bottom-right corner is at (x1, y1). */
	private void badge(DrawContext ctx, int x1, int y1, int count) {
		String n = count > 99 ? "99+" : String.valueOf(count);
		int w = Math.max(9, textRenderer.getWidth(n) + 4);
		ctx.fill(x1 - w, y1 - 9, x1, y1, RED);
		ctx.drawText(textRenderer, n, x1 - w + (w - textRenderer.getWidth(n) + 1) / 2, y1 - 8, WHITE, false);
	}

	private void renderRailTip(DrawContext ctx) {
		if (railTip == null || railTip.isEmpty())
			return;
		int x = railX1() + 4, w = textRenderer.getWidth(railTip) + 8;
		Glass.panel(ctx, x, railTipY - 3, x + w, railTipY + 10, POPUP);
		Glass.edge(ctx, x, railTipY - 3, x + w, railTipY + 10, BORDER);
		ctx.drawText(textRenderer, railTip, x + 4, railTipY, WHITE, false);
	}

	// ---------------------------------------------------------------- sidebar lists

	private void renderList(DrawContext ctx, int mouseX, int mouseY, int x0, int top, int x1, int bottom) {
		List<DChannel> list = store.sortedChannels();
		int total = list.size() * ROW;
		listScroll = Math.max(0, Math.min(listScroll, Math.max(0, total - (bottom - top))));
		ctx.enableScissor(x0, top, x1, bottom);
		int scale = RemoteImages.guiScale();
		for (int i = 0; i < list.size(); i++) {
			int y = top + i * ROW - (int) listScroll;
			if (y + ROW < top || y > bottom)
				continue;
			DChannel c = list.get(i);
			boolean hover = mouseX >= x0 && mouseX < x1 && mouseY >= y && mouseY < y + ROW && mouseY >= top && mouseY < bottom;
			if (isViewing(c)) {
				Glass.panel(ctx, x0 + 3, y + 1, x1 - 3, y + ROW - 1, SELECTED);
				ctx.fill(x0 + 1, y + 6, x0 + 2, y + ROW - 6, WHITE);
			} else if (hover)
				Glass.panel(ctx, x0 + 3, y + 1, x1 - 3, y + ROW - 1, HOVER);
			drawAvatar(ctx, c.iconUrl(), x0 + 7, y + 4, 16, scale, c.isGroup() ? BLURPLE : 0xFF4E5058);
			boolean unread = c.hasUnread() && !isViewing(c);
			String count = unread && c.unread > 0 ? (c.unread > 99 ? "99+" : String.valueOf(c.unread)) : null;
			int nameMax = x1 - x0 - 32 - (unread ? (count != null ? textRenderer.getWidth(count) + 10 : 10) : 0);
			ctx.drawText(textRenderer, textRenderer.trimToWidth(c.title(), nameMax), x0 + 28, y + 8, unread ? WHITE : MUTED, false);
			if (count != null)
				badge(ctx, x1 - 6, y + 16, c.unread);
			else if (unread)
				ctx.fill(x1 - 11, y + 10, x1 - 6, y + 15, RED);
			if (hover)
				buttons.add(new Btn(x0, Math.max(y, top), x1, Math.min(y + ROW, bottom), () -> openChat(c)));
		}
		ctx.disableScissor();
		if (list.isEmpty() && store.me != null)
			ctx.drawText(textRenderer, "No DMs yet", x0 + 8, top + 8, MUTED, false);
	}

	/** The rows of the server sidebar (collapsed categories hide their channels). */
	private List<DChannel> guildRows(DGuild g) {
		List<DChannel> rows = new ArrayList<>();
		String hiddenParent = null;
		for (DChannel c : g.orderedChannels()) {
			if (c.isCategory()) {
				rows.add(c);
				hiddenParent = COLLAPSED.contains(c.id) ? c.id : null;
			} else if (hiddenParent == null || !hiddenParent.equals(c.parentId) || isViewing(c)) {
				rows.add(c);
			}
		}
		return rows;
	}

	private void renderGuildList(DrawContext ctx, int mouseX, int mouseY, int x0, int top, int x1, int bottom) {
		DGuild g = guild;
		List<DChannel> rows = guildRows(g);
		int total = rows.size() * CH_ROW + 6;
		listScroll = Math.max(0, Math.min(listScroll, Math.max(0, total - (bottom - top))));
		ctx.enableScissor(x0, top, x1, bottom);
		for (int i = 0; i < rows.size(); i++) {
			int y = top + 3 + i * CH_ROW - (int) listScroll;
			if (y + CH_ROW < top || y > bottom)
				continue;
			DChannel c = rows.get(i);
			boolean hover = mouseX >= x0 && mouseX < x1 && mouseY >= y && mouseY < y + CH_ROW && mouseY >= top && mouseY < bottom;
			if (c.isCategory()) {
				String arrow = COLLAPSED.contains(c.id) ? "▸ " : "▾ ";
				String name = c.name == null ? "" : c.name.toUpperCase(Locale.ROOT);
				ctx.drawText(textRenderer, textRenderer.trimToWidth(arrow + name, x1 - x0 - 8), x0 + 3, y + 5, hover ? TEXT : 0xFF80848E, false);
				if (hover)
					buttons.add(new Btn(x0, Math.max(y, top), x1, Math.min(y + CH_ROW, bottom), () -> {
						if (!COLLAPSED.remove(c.id))
							COLLAPSED.add(c.id);
					}));
				continue;
			}
			boolean viewing = isViewing(c);
			boolean unread = !viewing && !c.muted && c.hasUnread();
			if (viewing)
				Glass.panel(ctx, x0 + 3, y + 1, x1 - 3, y + CH_ROW - 1, SELECTED);
			else if (hover)
				Glass.panel(ctx, x0 + 3, y + 1, x1 - 3, y + CH_ROW - 1, HOVER);
			if (unread)
				ctx.fill(x0, y + 5, x0 + 2, y + 11, WHITE);
			int nameMax = x1 - x0 - 14 - (c.mentions > 0 ? 16 : 0);
			int color = viewing || unread ? WHITE : c.muted ? 0xFF5C5E66 : MUTED;
			ctx.drawText(textRenderer, textRenderer.trimToWidth((c.type == 5 ? "» " : "# ") + c.title(), nameMax), x0 + 8, y + 4, color, false);
			if (c.mentions > 0 && !viewing)
				badge(ctx, x1 - 5, y + 13, c.mentions);
			if (hover)
				buttons.add(new Btn(x0, Math.max(y, top), x1, Math.min(y + CH_ROW, bottom), () -> openChat(c)));
		}
		ctx.disableScissor();
		if (rows.isEmpty())
			ctx.drawText(textRenderer, "No text channels you can see", x0 + 6, top + 8, MUTED, false);
	}

	// ---------------------------------------------------------------- navigation

	private void openChat(DChannel c) {
		open = c;
		mentionsOpen = false;
		profileUser = null;
		store.viewing = c.id;
		chatScroll = 0;
		emojiPicker = shotPicker = false;
		suggestions.clear();
		sugDismissedAt = -1;
		DGuild g = guildOf(c);
		if (g != null) {
			guild = g;
			g.lastChannelId = c.id;
			if (membersOpen)
				askMemberList(g, c);
		} else {
			guild = null;
			navLastDmId = c.id;
		}
		navGuildId = g == null ? null : g.id;
		navOpenId = c.id;
		if (c.historyError != null) { // try again (maybe you got access since)
			c.historyLoaded = false;
			c.historyError = null;
		}
		if (!c.historyLoaded)
			discord.loadHistory(c, false);
		discord.markRead(c);
		updateFocus();
	}

	/** Home button: back to your DMs, on the chat you had open there. */
	private void selectHome() {
		guild = null;
		mentionsOpen = false;
		listScroll = 0;
		DChannel last = store.channels.get(navLastDmId);
		if (last != null) {
			openChat(last);
			return;
		}
		open = null;
		store.viewing = null;
		navGuildId = navOpenId = null;
		updateFocus();
	}

	/** A server in the left column: opens the channel you were in last time (or its first channel). */
	private void selectGuild(DGuild g) {
		listScroll = 0;
		DChannel c = store.guildChannels.get(g.lastChannelId);
		if (c == null || !g.canView(c)) {
			c = null;
			for (DChannel ch : g.orderedChannels())
				if (!ch.isCategory()) {
					c = ch;
					break;
				}
		}
		if (c != null) {
			openChat(c);
			return;
		}
		guild = g;
		mentionsOpen = false;
		open = null;
		store.viewing = null;
		navGuildId = g.id;
		navOpenId = null;
		updateFocus();
	}

	private void toggleMentions() {
		mentionsOpen = !mentionsOpen;
		profileUser = null;
		mentionsScroll = 0;
		store.viewing = mentionsOpen || open == null ? null : open.id;
		if (mentionsOpen)
			discord.loadMentions(); // fresh list each time
		else if (open != null)
			discord.markRead(open);
		updateFocus();
	}

	private void toggleMembers() {
		membersOpen = !membersOpen;
		navMembersOpen = membersOpen;
		memberScroll = 0;
		DGuild g = guildOf(open);
		if (membersOpen && g != null)
			askMemberList(g, open);
	}

	private void askMemberList(DGuild g, DChannel c) {
		discord.requestMemberList(g, c);
		memberListAsked = System.currentTimeMillis();
	}

	/** Alt+Up / Alt+Down: previous / next chat in the sidebar. */
	private void stepChat(int dir) {
		List<DChannel> list = new ArrayList<>();
		if (guild != null) {
			for (DChannel c : guild.orderedChannels())
				if (!c.isCategory())
					list.add(c);
		} else {
			list.addAll(store.sortedChannels());
		}
		if (list.isEmpty())
			return;
		int i = open == null ? -1 : list.indexOf(open);
		int next = i < 0 ? 0 : Math.floorMod(i + dir, list.size());
		openChat(list.get(next));
	}

	/** Opens the chat a mention is in. */
	private void jumpTo(DMessage m) {
		DChannel c = store.find(m.channelId);
		if (c != null)
			openChat(c);
	}

	// ---------------------------------------------------------------- messages

	private void renderMessages(DrawContext ctx, int mouseX, int mouseY, int x0, int top, int x1, int bottom) {
		DChannel c = open;
		int textX = x0 + 30, textW = x1 - textX - 10;
		if (!c.historyLoaded) {
			center(ctx, "Loading messages...", (x0 + x1) / 2, (top + bottom) / 2, MUTED);
			return;
		}
		if (c.historyError != null && c.messages.isEmpty()) {
			center(ctx, c.historyError, (x0 + x1) / 2, (top + bottom) / 2, MUTED);
			return;
		}
		DGuild g = guildOf(c);
		// Heights, newest at the bottom.
		List<DMessage> msgs = c.messages;
		int[] heights = new int[msgs.size()];
		boolean[] header = new boolean[msgs.size()];
		int total = 6;
		for (int i = 0; i < msgs.size(); i++) {
			DMessage m = msgs.get(i);
			header[i] = i == 0 || startsGroup(msgs.get(i - 1), m);
			heights[i] = layout(m, textW).height() + (header[i] ? LINE + 6 : 1);
			total += heights[i];
		}
		chatContentHeight = total;
		int view = bottom - top;
		chatScroll = Math.max(0, Math.min(chatScroll, Math.max(0, total - view)));
		// Near the top: load older messages.
		if (total - view - chatScroll < 30 && !c.noMoreHistory && !c.loadingHistory && msgs.size() >= 50)
			discord.loadHistory(c, true);

		ctx.enableScissor(x0, top, x1, bottom);
		int y = bottom - 4 + (int) chatScroll;
		int scale = RemoteImages.guiScale();
		for (int i = msgs.size() - 1; i >= 0; i--) {
			y -= heights[i];
			if (y > bottom || y + heights[i] < top)
				continue;
			DMessage m = msgs.get(i);
			int ty = y;
			if (header[i]) {
				ty += 5;
				drawAvatar(ctx, m.author == null ? null : m.author.avatarUrl(), x0 + 8, ty, 16, scale, 0xFF4E5058);
				String name = g != null ? g.nameOf(m.author) : m.author == null ? "Unknown" : m.author.name();
				int nameColor = g != null && g.colorOf(m.author) != 0 ? g.colorOf(m.author) : WHITE;
				ctx.drawText(textRenderer, name, textX, ty, nameColor, false);
				ctx.drawText(textRenderer, time(m), textX + textRenderer.getWidth(name) + 6, ty, 0xFF80848E, false);
				// Avatar and name open their profile.
				if (m.author != null && mouseY >= top && mouseY < bottom) {
					DUser who = m.author;
					int px = mouseX, py = mouseY, nx1 = textX + textRenderer.getWidth(name);
					if (mouseX >= x0 + 8 && mouseX < x0 + 24 && mouseY >= ty && mouseY < ty + 16)
						buttons.add(new Btn(x0 + 8, ty, x0 + 24, ty + 16, () -> showProfile(who, g, px, py)));
					else if (mouseX >= textX && mouseX < nx1 && mouseY >= ty - 1 && mouseY < ty + 9)
						buttons.add(new Btn(textX, ty - 1, nx1, ty + 9, () -> showProfile(who, g, px, py)));
				}
				ty += LINE + 1;
			}
			Layout l = layout(m, textW);
			int color = m.failed ? RED : m.pending ? MUTED : m.systemText() != null ? MUTED : TEXT;
			drawBody(ctx, m, l, textX, ty, textW, color, mouseX, mouseY, top, bottom);
		}
		ctx.disableScissor();
		if (c.messages.isEmpty())
			center(ctx, "No messages yet - say hi!", (x0 + x1) / 2, (top + bottom) / 2, MUTED);
	}

	/** Text (with emojis), pictures and files of a message, starting at (textX, ty). */
	private void drawBody(DrawContext ctx, DMessage m, Layout l, int textX, int ty, int textW, int color, int mouseX, int mouseY, int top, int bottom) {
		int scale = RemoteImages.guiScale();
		for (List<Seg> line : l.lines()) {
			for (Seg s : line) {
				if (s.emojiUrl() != null) {
					RemoteImages.Loaded e = RemoteImages.get(s.emojiUrl(), EMOJI * scale, EMOJI * scale);
					if (e != null)
						ctx.drawTexture(RenderPipelines.GUI_TEXTURED, e.id(), textX + s.x(), ty - 1, 0f, 0f, EMOJI, EMOJI, e.width(), e.height(), e.width(), e.height());
					else
						ctx.drawText(textRenderer, "□", textX + s.x(), ty, MUTED, false);
				} else {
					ctx.drawText(textRenderer, s.text(), textX + s.x(), ty, color, false);
				}
			}
			ty += LINE;
		}
		for (int k = 0; k < m.images.size(); k++) {
			DMessage.Image img = m.images.get(k);
			int[] size = l.imageSizes().get(k);
			int iw = size[0], ih = size[1];
			ty += 2;
			RemoteImages.Loaded tex = RemoteImages.get(sized(img.url(), iw * scale, ih * scale), iw * scale, ih * scale);
			if (tex != null) {
				iw = Math.max(1, tex.width() / scale);
				ih = Math.max(1, tex.height() / scale);
				ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex.id(), textX, ty, 0f, 0f, iw, ih, tex.width(), tex.height(), tex.width(), tex.height());
			} else {
				ctx.fill(textX, ty, textX + iw, ty + ih, 0xFF2B2D31);
				ctx.drawText(textRenderer, "Loading picture...", textX + 4, ty + 4, MUTED, false);
			}
			int fx = textX, fy = ty, fw = iw, fh = ih;
			if (mouseX >= fx && mouseX < fx + fw && mouseY >= fy && mouseY < fy + fh && mouseY >= top && mouseY < bottom)
				buttons.add(new Btn(fx, fy, fx + fw, fy + fh, () -> viewingImage = img));
			ty += size[1] + 2;
		}
		for (DMessage.File f : m.files) {
			ctx.drawText(textRenderer, textRenderer.trimToWidth("📎 " + f.filename(), textW), textX, ty, 0xFF00A8FC, false);
			ty += LINE;
		}
	}

	private static boolean startsGroup(DMessage prev, DMessage m) {
		if (prev.author == null || m.author == null || !prev.author.id.equals(m.author.id))
			return true;
		if (prev.time == null || m.time == null)
			return false;
		return m.time.toEpochSecond() - prev.time.toEpochSecond() > 7 * 60;
	}

	private String time(DMessage m) {
		if (m.pending)
			return "sending...";
		if (m.time == null)
			return "";
		ZonedDateTime t = m.time.atZoneSameInstant(ZoneId.systemDefault());
		return (t.toLocalDate().equals(LocalDate.now()) ? HM : DMHM).format(t) + (m.edited ? " (edited)" : "");
	}

	/** Media proxy link for a picture at a given size (smaller download). */
	private static String sized(String url, int w, int h) {
		if (url.contains("media.discordapp.net") || url.contains("images-ext"))
			return url + (url.contains("?") ? "&" : "?") + "format=png&width=" + w + "&height=" + h;
		return url;
	}

	private String displayText(DMessage m) {
		String sys = m.systemText();
		if (sys != null)
			return sys;
		DChannel c = store.find(m.channelId);
		DGuild g = guildOf(c);
		Matcher mm = MENTION.matcher(m.content);
		StringBuilder b = new StringBuilder();
		while (mm.find()) {
			DUser u = store.users.get(mm.group(1));
			String name = u == null ? "someone" : g != null ? g.nameOf(u) : u.name();
			mm.appendReplacement(b, Matcher.quoteReplacement("@" + name));
		}
		mm.appendTail(b);
		String text = b.toString();
		if (g != null && text.contains("<@&")) {
			Matcher rm = ROLE_MENTION.matcher(text);
			b = new StringBuilder();
			while (rm.find()) {
				DGuild.Role r = g.roles.get(rm.group(1));
				rm.appendReplacement(b, Matcher.quoteReplacement("@" + (r != null ? r.name() : "role")));
			}
			rm.appendTail(b);
			text = b.toString();
		}
		if (text.contains("<#")) {
			Matcher cm = CHANNEL_MENTION.matcher(text);
			b = new StringBuilder();
			while (cm.find()) {
				DChannel ch = store.guildChannels.get(cm.group(1));
				cm.appendReplacement(b, Matcher.quoteReplacement("#" + (ch != null ? ch.title() : "channel")));
			}
			cm.appendTail(b);
			text = b.toString();
		}
		return text;
	}

	private Layout layout(DMessage m, int width) {
		String content = displayText(m);
		Layout cached = layouts.get(m);
		if (cached != null && cached.width() == width && cached.content().equals(content) && cached.imageSizes().size() == m.images.size())
			return cached;
		List<List<Seg>> lines = new ArrayList<>();
		if (!content.isEmpty())
			for (String para : content.split("\n", -1))
				lines.addAll(wrap(para, width));
		List<int[]> sizes = new ArrayList<>();
		int height = lines.size() * LINE;
		for (DMessage.Image img : m.images) {
			int maxW = Math.min(220, width), maxH = 150;
			int w = img.width() > 0 ? img.width() : 200, h = img.height() > 0 ? img.height() : 120;
			float s = Math.min(1f, Math.min(maxW / (float) w, maxH / (float) h));
			int[] size = {Math.max(8, Math.round(w * s)), Math.max(8, Math.round(h * s))};
			sizes.add(size);
			height += size[1] + 4;
		}
		height += m.files.size() * LINE;
		Layout l = new Layout(width, content, lines, sizes, Math.max(LINE, height));
		layouts.put(m, l);
		return l;
	}

	/** Word-wraps one paragraph, with emojis as little pictures. */
	private List<List<Seg>> wrap(String para, int width) {
		List<List<Seg>> lines = new ArrayList<>();
		List<Seg> line = new ArrayList<>();
		StringBuilder run = new StringBuilder();
		int x = 0, runX = 0;
		for (Emojis.Piece p : Emojis.split(para)) {
			if (p.isEmoji()) {
				if (x + EMOJI > width && x > 0) {
					flush(line, run, runX);
					lines.add(line);
					line = new ArrayList<>();
					x = 0;
				}
				flush(line, run, runX);
				line.add(new Seg(x, null, p.emojiUrl()));
				x += EMOJI + 1;
				runX = x;
				continue;
			}
			for (String word : p.text().split("(?<= )")) {
				int w = textRenderer.getWidth(word);
				if (x + w > width && x > 0) {
					flush(line, run, runX);
					lines.add(line);
					line = new ArrayList<>();
					x = 0;
					runX = 0;
					if (word.isBlank())
						continue;
				}
				// A single word longer than the line: cut it.
				while (w > width) {
					String part = textRenderer.trimToWidth(word, Math.max(1, width - x));
					if (part.isEmpty())
						part = word.substring(0, 1);
					run.append(part);
					flush(line, run, runX);
					lines.add(line);
					line = new ArrayList<>();
					x = 0;
					runX = 0;
					word = word.substring(part.length());
					w = textRenderer.getWidth(word);
				}
				if (run.length() == 0)
					runX = x;
				run.append(word);
				x += w;
			}
		}
		flush(line, run, runX);
		lines.add(line);
		return lines;
	}

	private static void flush(List<Seg> line, StringBuilder run, int runX) {
		if (run.length() > 0) {
			line.add(new Seg(runX, run.toString(), null));
			run.setLength(0);
		}
	}

	// ---------------------------------------------------------------- mentions view

	private void renderMentions(DrawContext ctx, int mouseX, int mouseY, int x0, int top, int x1, int bottom) {
		if (!store.mentionsLoaded) {
			center(ctx, "Loading mentions...", (x0 + x1) / 2, (top + bottom) / 2, MUTED);
			return;
		}
		List<DMessage> feed = store.mentionFeed;
		if (feed.isEmpty()) {
			center(ctx, "Nobody mentioned you recently", (x0 + x1) / 2, (top + bottom) / 2, MUTED);
			return;
		}
		int textX = x0 + 30, textW = x1 - textX - 10;
		int[] heights = new int[feed.size()];
		int total = 4;
		for (int i = 0; i < feed.size(); i++) {
			heights[i] = 12 + LINE + 1 + layout(feed.get(i), textW).height() + 8;
			total += heights[i];
		}
		mentionsScroll = Math.max(0, Math.min(mentionsScroll, Math.max(0, total - (bottom - top))));
		ctx.enableScissor(x0, top, x1, bottom);
		int y = top + 4 - (int) mentionsScroll, scale = RemoteImages.guiScale();
		for (int i = 0; i < feed.size(); i++) {
			DMessage m = feed.get(i);
			int h = heights[i];
			if (y + h >= top && y <= bottom) {
				DChannel c = store.find(m.channelId);
				DGuild g = guildOf(c);
				if (g == null && m.guildId != null)
					g = store.guilds.get(m.guildId);
				boolean hover = mouseX >= x0 && mouseX < x1 && mouseY >= y && mouseY < y + h - 4 && mouseY >= top && mouseY < bottom;
				Glass.panel(ctx, x0 + 4, y, x1 - 4, y + h - 4, hover ? 0x28FFFFFF : 0x30000000);
				String where = (c != null ? "#" + c.title() : "#unknown") + (g != null ? "  -  " + g.name : "");
				ctx.drawText(textRenderer, textRenderer.trimToWidth(where, x1 - x0 - 16), x0 + 8, y + 3, 0xFF80848E, false);
				int ty = y + 14;
				drawAvatar(ctx, m.author == null ? null : m.author.avatarUrl(), x0 + 8, ty, 16, scale, 0xFF4E5058);
				String name = g != null ? g.nameOf(m.author) : m.author == null ? "Unknown" : m.author.name();
				ctx.drawText(textRenderer, name, textX, ty, WHITE, false);
				ctx.drawText(textRenderer, time(m), textX + textRenderer.getWidth(name) + 6, ty, 0xFF80848E, false);
				if (hover)
					buttons.add(new Btn(x0 + 4, Math.max(y, top), x1 - 4, Math.min(y + h - 4, bottom), () -> jumpTo(m)));
				drawBody(ctx, m, layout(m, textW), textX, ty + LINE + 1, textW, TEXT, mouseX, mouseY, top, bottom);
			}
			y += h;
		}
		ctx.disableScissor();
	}

	// ---------------------------------------------------------------- member list (right)

	private void renderMembers(DrawContext ctx, int mouseX, int mouseY, int x0, int top, int x1, int bottom) {
		ctx.fill(x0, top, x1 - 1, bottom - 1, SIDEBAR);
		ctx.fill(x0, top, x0 + 1, bottom - 1, DIVIDER);
		DGuild g = guildOf(open);
		// Rows: a String is a group header, a DUser is a person.
		List<Object> rows = new ArrayList<>();
		String owner = null;
		if (g == null) {
			List<DUser> people = new ArrayList<>(open.recipients);
			if (store.me != null && !people.contains(store.me))
				people.add(0, store.me);
			rows.add("MEMBERS - " + people.size());
			rows.addAll(people);
			owner = open.ownerId;
		} else {
			if (!open.id.equals(g.memberListChannel))
				askMemberList(g, open);
			for (DGuild.ListItem it : g.memberList) {
				if (it == null)
					continue;
				if (it.member() != null)
					rows.add(it.member().user);
				else
					rows.add(g.groupName(it.groupId()).toUpperCase(Locale.ROOT) + " - " + it.groupCount());
			}
			owner = g.ownerId;
			if (rows.isEmpty()) {
				String msg = System.currentTimeMillis() - memberListAsked < 6000 ? "Loading members..." : "Discord didn't send a list";
				ctx.drawText(textRenderer, textRenderer.trimToWidth(msg, x1 - x0 - 10), x0 + 6, top + 8, MUTED, false);
				return;
			}
		}
		int total = 4;
		for (Object r : rows)
			total += r instanceof String ? 14 : 20;
		memberScroll = Math.max(0, Math.min(memberScroll, Math.max(0, total - (bottom - top))));
		ctx.enableScissor(x0 + 1, top, x1, bottom);
		int y = top + 4 - (int) memberScroll, scale = RemoteImages.guiScale();
		for (Object r : rows) {
			if (r instanceof String header) {
				if (y + 14 >= top && y <= bottom)
					ctx.drawText(textRenderer, textRenderer.trimToWidth(header, x1 - x0 - 10), x0 + 6, y + 4, 0xFF80848E, false);
				y += 14;
				continue;
			}
			DUser u = (DUser) r;
			if (y + 20 >= top && y <= bottom) {
				boolean hover = mouseX >= x0 && mouseX < x1 && mouseY >= y && mouseY < y + 20 && mouseY >= top && mouseY < bottom;
				if (hover)
					ctx.fill(x0 + 3, y + 1, x1 - 3, y + 19, HOVER);
				drawAvatar(ctx, u.avatarUrl(), x0 + 6, y + 2, 16, scale, 0xFF4E5058);
				DGuild.Member mem = g == null ? null : g.members.get(u.id);
				if (mem != null && mem.status != null) {
					int sc = switch (mem.status) {
						case "online" -> GREEN;
						case "idle" -> YELLOW;
						case "dnd" -> RED;
						default -> 0xFF80848E;
					};
					ctx.fill(x0 + 17, y + 13, x0 + 23, y + 19, 0xFF1A1B1F);
					ctx.fill(x0 + 18, y + 14, x0 + 22, y + 18, sc);
				}
				boolean isOwner = u.id.equals(owner);
				String name = g != null ? g.nameOf(u) : u.name();
				int color = g != null && g.colorOf(u) != 0 ? g.colorOf(u) : (mem != null && "offline".equals(mem.status) ? MUTED : TEXT);
				int max = x1 - x0 - 30 - (isOwner ? 10 : 0);
				String shown = textRenderer.trimToWidth(name, max);
				ctx.drawText(textRenderer, shown, x0 + 26, y + 6, color, false);
				if (isOwner)
					ctx.drawText(textRenderer, "★", x0 + 28 + textRenderer.getWidth(shown), y + 6, YELLOW, false);
				if (hover) {
					int px = mouseX, py = mouseY;
					buttons.add(new Btn(x0, Math.max(y, top), x1, Math.min(y + 20, bottom), () -> showProfile(u, g, px, py)));
				}
			}
			y += 20;
		}
		ctx.disableScissor();
	}

	// ---------------------------------------------------------------- profile card

	private void showProfile(DUser u, DGuild g, int x, int y) {
		profileUser = u;
		profileGuild = g;
		profileX = x;
		profileY = y;
		emojiPicker = shotPicker = false;
	}

	private void renderProfile(DrawContext ctx, int mouseX, int mouseY) {
		DUser u = profileUser;
		DGuild g = profileGuild;
		int w = 170;
		DGuild.Member mem = g == null ? null : g.members.get(u.id);
		List<OrderedText> roleLines = new ArrayList<>();
		if (mem != null) {
			List<String> roles = g.roleNames(mem);
			if (!roles.isEmpty())
				roleLines = textRenderer.wrapLines(Text.literal(String.join(", ", roles)), w - 16);
			if (roleLines.size() > 3)
				roleLines = roleLines.subList(0, 3);
		}
		String display = g != null ? g.nameOf(u) : u.name();
		String handle = "@" + (u.username != null ? u.username : u.id);
		String nickNote = g != null && !display.equals(u.name()) ? "Also known as " + u.name() : null;
		long created = (Json.snowflake(u.id) >> 22) + 1420070400000L;
		String since = "On Discord since " + DAY.format(java.time.Instant.ofEpochMilli(created).atZone(ZoneId.systemDefault()));
		boolean isMe = store.me != null && store.me.id.equals(u.id);
		DChannel dm = isMe ? null : store.dmWith(u);
		boolean canMention = open != null && !mentionsOpen && canSendHere() && u.username != null;

		int h = 46 + (nickNote != null ? LINE : 0) + LINE + (roleLines.isEmpty() ? 0 : LINE + roleLines.size() * LINE + 2) + 20;
		int x = Math.max(4, Math.min(profileX + 6, width - w - 4)), y = Math.max(4, Math.min(profileY - 10, height - h - 4));

		// Clicking outside closes it; clicks on the card itself don't reach what's under it.
		buttons.add(new Btn(0, 0, width, height, () -> profileUser = null));
		buttons.add(new Btn(x, y, x + w, y + h, () -> {
		}));

		Glass.panel(ctx, x, y, x + w, y + h, POPUP);
		ctx.fillGradient(x + 1, y + 1, x + w - 1, y + 22, 0xA05865F2, 0x405865F2);
		Glass.edge(ctx, x, y, x + w, y + h, BORDER);
		drawAvatar(ctx, u.avatarUrl(), x + 8, y + 8, 32, RemoteImages.guiScale(), 0xFF4E5058);
		ctx.drawText(textRenderer, textRenderer.trimToWidth(display, w - 52), x + 46, y + 25, WHITE, false);
		ctx.drawText(textRenderer, textRenderer.trimToWidth(handle, w - 52), x + 46, y + 35, MUTED, false);
		int ty = y + 48;
		if (nickNote != null) {
			ctx.drawText(textRenderer, textRenderer.trimToWidth(nickNote, w - 16), x + 8, ty, MUTED, false);
			ty += LINE;
		}
		ctx.drawText(textRenderer, textRenderer.trimToWidth(since, w - 16), x + 8, ty, MUTED, false);
		ty += LINE;
		if (!roleLines.isEmpty()) {
			ty += 2;
			ctx.drawText(textRenderer, "Roles", x + 8, ty, WHITE, false);
			ty += LINE;
			for (OrderedText line : roleLines) {
				ctx.drawText(textRenderer, line, x + 8, ty, TEXT, false);
				ty += LINE;
			}
		}
		int bx = x + 8, by = y + h - 16;
		if (dm != null) {
			smallButton(ctx, bx, by, "Message", mouseX, mouseY, () -> openChat(dm));
			bx += textRenderer.getWidth("Message") + 10;
		}
		if (canMention) {
			smallButton(ctx, bx, by, "Mention", mouseX, mouseY, () -> {
				chosenMentions.put(u.username, u.id);
				input.write("@" + u.username + " ");
				profileUser = null;
				setFocused(input);
			});
			bx += textRenderer.getWidth("Mention") + 10;
		}
		if (u.username != null)
			smallButton(ctx, bx, by, "Copy name", mouseX, mouseY, () -> {
				MinecraftClient.getInstance().keyboard.setClipboard(u.username);
				profileUser = null;
			});
	}

	// ---------------------------------------------------------------- @ suggestions

	/** Looks for "@something" right before the text cursor and finds matching people. */
	private void updateSuggestions() {
		suggestions.clear();
		sugStart = -1;
		if (open == null || mentionsOpen || !input.visible || !canSendHere())
			return;
		String text = input.getText();
		int cur = Math.min(input.getCursor(), text.length());
		int at = -1;
		for (int i = cur - 1; i >= 0 && cur - i <= 33; i--) {
			char ch = text.charAt(i);
			if (ch == '@') {
				if (i == 0 || Character.isWhitespace(text.charAt(i - 1)))
					at = i;
				break;
			}
			if (Character.isWhitespace(ch))
				break;
		}
		if (at < 0) {
			sugDismissedAt = -1;
			return;
		}
		if (at == sugDismissedAt)
			return;
		String query = text.substring(at + 1, cur).toLowerCase(Locale.ROOT);
		if (!query.equals(sugQuery)) {
			sugQuery = query;
			sugIndex = 0;
		}
		sugStart = at;

		DGuild g = guildOf(open);
		Map<String, DUser> pool = new LinkedHashMap<>();
		if (g != null) {
			for (int i = open.messages.size() - 1; i >= 0; i--) { // people talking here first
				DUser a = open.messages.get(i).author;
				if (a != null)
					pool.putIfAbsent(a.id, a);
			}
			for (DGuild.Member m : g.members.values())
				if (m.user != null)
					pool.putIfAbsent(m.user.id, m.user);
			// Ask Discord for more people with that name (at most every 400 ms, once per text).
			long now = System.currentTimeMillis();
			if (!query.isEmpty() && !query.equals(lastSearchQuery) && now - lastSearch > 400) {
				lastSearchQuery = query;
				lastSearch = now;
				discord.searchMembers(g, query);
			}
		} else {
			for (DUser u : open.recipients)
				pool.putIfAbsent(u.id, u);
		}
		List<DUser> starts = new ArrayList<>(), contains = new ArrayList<>();
		for (DUser u : pool.values()) {
			if (u.username == null)
				continue;
			String user = u.username.toLowerCase(Locale.ROOT), shown = (g != null ? g.nameOf(u) : u.name()).toLowerCase(Locale.ROOT);
			if (user.startsWith(query) || shown.startsWith(query))
				starts.add(u);
			else if (user.contains(query) || shown.contains(query))
				contains.add(u);
		}
		Comparator<DUser> byName = Comparator.comparing(u -> (g != null ? g.nameOf(u) : u.name()).toLowerCase(Locale.ROOT));
		starts.sort(byName);
		contains.sort(byName);
		for (DUser u : starts)
			if (suggestions.size() < 8)
				suggestions.add(u);
		for (DUser u : contains)
			if (suggestions.size() < 8)
				suggestions.add(u);
		sugIndex = Math.max(0, Math.min(sugIndex, suggestions.size() - 1));
	}

	private void renderSuggestions(DrawContext ctx, int mouseX, int mouseY, int x0) {
		if (suggestions.isEmpty())
			return;
		DGuild g = guildOf(open);
		int w = 190, rowH = 14, h = suggestions.size() * rowH + 16;
		int bx = x0 + 6, y1 = msgBottom() - 2, y0 = y1 - h;
		Glass.panel(ctx, bx, y0, bx + w, y1, POPUP);
		Glass.edge(ctx, bx, y0, bx + w, y1, BORDER);
		ctx.drawText(textRenderer, "MEMBERS" + (sugQuery.isEmpty() ? "" : " MATCHING @" + sugQuery), bx + 5, y0 + 4, 0xFF80848E, false);
		int scale = RemoteImages.guiScale();
		for (int i = 0; i < suggestions.size(); i++) {
			DUser u = suggestions.get(i);
			int ry = y0 + 14 + i * rowH;
			boolean over = mouseX >= bx && mouseX < bx + w && mouseY >= ry && mouseY < ry + rowH;
			if (over)
				sugIndex = i;
			if (i == sugIndex)
				ctx.fill(bx + 2, ry, bx + w - 2, ry + rowH, SELECTED);
			drawAvatar(ctx, u.avatarUrl(), bx + 5, ry + 2, 10, scale, 0xFF4E5058);
			String shown = textRenderer.trimToWidth(g != null ? g.nameOf(u) : u.name(), 90);
			ctx.drawText(textRenderer, shown, bx + 19, ry + 3, WHITE, false);
			int ux = bx + 23 + textRenderer.getWidth(shown);
			ctx.drawText(textRenderer, textRenderer.trimToWidth(u.username, bx + w - 4 - ux), ux, ry + 3, MUTED, false);
			if (over)
				buttons.add(new Btn(bx, ry, bx + w, ry + rowH, () -> applySuggestion(u)));
		}
	}

	/** Replaces "@que" before the cursor with "@username ". */
	private void applySuggestion(DUser u) {
		String text = input.getText();
		int cur = Math.min(input.getCursor(), text.length());
		if (sugStart < 0 || sugStart > cur)
			return;
		String insert = "@" + u.username + " ";
		input.setText(text.substring(0, sugStart) + insert + text.substring(cur));
		input.setCursor(sugStart + insert.length(), false);
		chosenMentions.put(u.username, u.id);
		suggestions.clear();
		sugDismissedAt = -1;
		setFocused(input);
	}

	/** "@username" picked from the suggestions -> a real Discord mention. */
	private String applyMentions(String text) {
		for (Map.Entry<String, String> e : chosenMentions.entrySet())
			text = text.replaceAll("(?<![\\w<@])@" + Pattern.quote(e.getKey()) + "(?![\\w.])", Matcher.quoteReplacement("<@" + e.getValue() + ">"));
		return text;
	}

	// ---------------------------------------------------------------- input bar, pickers

	private void renderInput(DrawContext ctx, int mouseX, int mouseY, int x0, int x1) {
		int y = inputY();
		if (attachment != null || attachmentStatus != null) {
			int ay = y - 40;
			Glass.panel(ctx, x0 + 6, ay, x1 - 6, y - 2, INPUT_BG);
			if (attachment != null) {
				ctx.drawText(textRenderer, "Picture: " + attachment.filename() + "  (" + attachment.width() + "x" + attachment.height() + ", "
						+ (attachment.bytes().length / 1024) + " KB)", x0 + 12, ay + 8, TEXT, false);
				ctx.drawText(textRenderer, "Press Enter to send it (with your text)", x0 + 12, ay + 22, MUTED, false);
				smallButton(ctx, x1 - 12 - textRenderer.getWidth("Remove") - 6, ay + 13, "Remove", mouseX, mouseY, () -> attachment = null);
			} else {
				ctx.drawText(textRenderer, attachmentStatus, x0 + 12, ay + 15, MUTED, false);
			}
		}
		Glass.panel(ctx, x0 + 6, y, x1 - 6, y + INPUT_H, INPUT_BG);
		Glass.edge(ctx, x0 + 6, y, x1 - 6, y + INPUT_H, input.isFocused() ? 0x605865F2 : DIVIDER);
		iconButton(ctx, x0 + 9, y + 4, "+", mouseX, mouseY, () -> {
			shotPicker = !shotPicker;
			emojiPicker = false;
		});
		RemoteImages.Loaded smile = RemoteImages.get(Emojis.twemojiUrl("😀"), EMOJI * RemoteImages.guiScale(), EMOJI * RemoteImages.guiScale());
		int ex = x1 - 22;
		if (smile != null)
			ctx.drawTexture(RenderPipelines.GUI_TEXTURED, smile.id(), ex + 3, y + 6, 0f, 0f, EMOJI + 1, EMOJI + 1, smile.width(), smile.height(), smile.width(), smile.height());
		else
			ctx.drawText(textRenderer, ":)", ex + 3, y + 7, MUTED, false);
		if (mouseX >= ex && mouseX < ex + 16 && mouseY >= y && mouseY < y + INPUT_H)
			buttons.add(new Btn(ex, y, ex + 16, y + INPUT_H, () -> {
				emojiPicker = !emojiPicker;
				shotPicker = false;
			}));
	}

	private void renderEmojiPicker(DrawContext ctx, int mouseX, int mouseY, int x1) {
		List<Map.Entry<String, String>> all = new ArrayList<>(Emojis.CODES.entrySet());
		int cols = 12, cell = 16, rows = (all.size() + cols - 1) / cols;
		int w = cols * cell + 8, h = Math.min(rows * cell + 20, inputY() - msgTop() - 8);
		int x0 = x1 - 8 - w, y1 = inputY() - 4, y0 = y1 - h;
		Glass.panel(ctx, x0, y0, x0 + w, y1, POPUP);
		Glass.edge(ctx, x0, y0, x0 + w, y1, BORDER);
		int scale = RemoteImages.guiScale();
		String hoverName = null;
		ctx.enableScissor(x0, y0 + 4, x0 + w, y1 - 14);
		for (int i = 0; i < all.size(); i++) {
			int cx = x0 + 4 + (i % cols) * cell, cy = y0 + 4 + (i / cols) * cell;
			if (cy > y1 - 14)
				break;
			Map.Entry<String, String> e = all.get(i);
			boolean over = mouseX >= cx && mouseX < cx + cell && mouseY >= cy && mouseY < cy + cell;
			if (over) {
				ctx.fill(cx, cy, cx + cell, cy + cell, HOVER);
				hoverName = ":" + e.getKey() + ":";
				buttons.add(new Btn(cx, cy, cx + cell, cy + cell, () -> {
					input.write(":" + e.getKey() + ": ");
					setFocused(input);
				}));
			}
			RemoteImages.Loaded tex = RemoteImages.get(Emojis.twemojiUrl(e.getValue()), 12 * scale, 12 * scale);
			if (tex != null)
				ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex.id(), cx + 2, cy + 2, 0f, 0f, 12, 12, tex.width(), tex.height(), tex.width(), tex.height());
		}
		ctx.disableScissor();
		ctx.drawText(textRenderer, hoverName != null ? hoverName : "Click to add  -  or type :name:", x0 + 4, y1 - 11, MUTED, false);
	}

	private List<File> screenshots() {
		File dir = new File(MinecraftClient.getInstance().runDirectory, "screenshots");
		File[] files = dir.listFiles(f -> {
			String n = f.getName().toLowerCase(Locale.ROOT);
			return f.isFile() && (n.endsWith(".png") || n.endsWith(".jpg"));
		});
		if (files == null)
			return List.of();
		return Arrays.stream(files).sorted(Comparator.comparingLong(File::lastModified).reversed()).limit(12).toList();
	}

	private void renderShotPicker(DrawContext ctx, int mouseX, int mouseY, int x0) {
		List<File> shots = screenshots();
		int cols = 4, tw = 64, th = 36, gap = 4;
		int rows = Math.max(1, (shots.size() + cols - 1) / cols);
		int w = cols * (tw + gap) + gap, h = rows * (th + gap) + gap + 14;
		int bx = x0 + 8, y1 = inputY() - 4, y0 = Math.max(msgTop() + 2, y1 - h);
		Glass.panel(ctx, bx, y0, bx + w, y1, POPUP);
		Glass.edge(ctx, bx, y0, bx + w, y1, BORDER);
		ctx.drawText(textRenderer, shots.isEmpty() ? "No screenshots yet (F2)" : "Recent screenshots - click to attach", bx + 4, y0 + 4, MUTED, false);
		int scale = RemoteImages.guiScale();
		for (int i = 0; i < shots.size(); i++) {
			int cx = bx + gap + (i % cols) * (tw + gap), cy = y0 + 14 + (i / cols) * (th + gap);
			if (cy + th > y1)
				break;
			File f = shots.get(i);
			RemoteImages.Loaded tex = RemoteImages.getFile(f, tw * scale, th * scale);
			ctx.fill(cx, cy, cx + tw, cy + th, 0xFF1E1F22);
			if (tex != null) {
				int dw = tex.width() / scale, dh = tex.height() / scale;
				ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex.id(), cx + (tw - dw) / 2, cy + (th - dh) / 2, 0f, 0f, dw, dh, tex.width(), tex.height(), tex.width(), tex.height());
			}
			if (mouseX >= cx && mouseX < cx + tw && mouseY >= cy && mouseY < cy + th) {
				outline(ctx, cx, cy, cx + tw, cy + th, BLURPLE);
				buttons.add(new Btn(cx, cy, cx + tw, cy + th, () -> attachFile(f)));
			}
		}
	}

	private void attachFile(File f) {
		shotPicker = false;
		attachmentStatus = "Preparing picture...";
		attachment = null;
		CompletableFuture.supplyAsync(() -> PastedImage.fromFile(f)).thenAccept(p -> MinecraftClient.getInstance().execute(() -> {
			attachment = p;
			attachmentStatus = p == null ? "Couldn't read that picture" : null;
			setFocused(input);
		}));
	}

	private void pasteImage() {
		attachmentStatus = "Pasting picture...";
		attachment = null;
		CompletableFuture.supplyAsync(PastedImage::fromClipboard).thenAccept(p -> MinecraftClient.getInstance().execute(() -> {
			attachment = p;
			attachmentStatus = p == null ? "Couldn't paste that picture" : null;
		}));
	}

	private void sendCurrent() {
		if (open == null)
			return;
		if (!canSendHere())
			return;
		String text = Emojis.fromShortcodes(applyMentions(input.getText().trim()));
		if (text.isEmpty() && attachment == null)
			return;
		PastedImage img = attachment;
		discord.send(open, text, img == null ? null : img.bytes(), img == null ? null : img.filename());
		input.setText("");
		chosenMentions.clear();
		suggestions.clear();
		attachment = null;
		attachmentStatus = null;
		emojiPicker = shotPicker = false;
		chatScroll = 0;
	}

	private void renderImageViewer(DrawContext ctx) {
		ctx.fill(0, 0, width, height, 0xE0000000);
		int scale = RemoteImages.guiScale();
		int maxW = width - 40, maxH = height - 50;
		DMessage.Image img = viewingImage;
		RemoteImages.Loaded tex = RemoteImages.get(sized(img.url(), maxW * scale, maxH * scale), maxW * scale, maxH * scale);
		if (tex != null) {
			int w = tex.width() / scale, h = tex.height() / scale;
			ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex.id(), (width - w) / 2, (height - h) / 2 - 6, 0f, 0f, w, h, tex.width(), tex.height(), tex.width(), tex.height());
		} else {
			center(ctx, "Loading...", width / 2, height / 2, MUTED);
		}
		center(ctx, "Click anywhere to close", width / 2, height - 16, MUTED);
		buttons.clear();
		buttons.add(new Btn(0, 0, width, height, () -> viewingImage = null));
	}

	// ---------------------------------------------------------------- small drawing helpers

	private void drawAvatar(DrawContext ctx, String url, int x, int y, int size, int scale, int fallback) {
		RemoteImages.Loaded tex = url == null ? null : RemoteImages.get(url, size * scale, size * scale);
		if (tex != null)
			ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex.id(), x, y, 0f, 0f, size, size, tex.width(), tex.height(), tex.width(), tex.height());
		else
			ctx.fill(x, y, x + size, y + size, fallback);
	}

	private void center(DrawContext ctx, String s, int cx, int y, int color) {
		ctx.drawText(textRenderer, s, cx - textRenderer.getWidth(s) / 2, y, color, false);
	}

	private static void glassPanel(DrawContext ctx, int x0, int y0, int x1, int y1) {
		Glass.panel(ctx, x0, y0, x1, y1, BG);
		ctx.fillGradient(x0 + 1, y0 + 1, x1 - 1, y0 + 30, 0x10FFFFFF, 0x00FFFFFF);
		Glass.edge(ctx, x0, y0, x1, y1, BORDER);
	}

	private static void outline(DrawContext ctx, int x0, int y0, int x1, int y1, int color) {
		ctx.fill(x0, y0, x1, y0 + 1, color);
		ctx.fill(x0, y1 - 1, x1, y1, color);
		ctx.fill(x0, y0, x0 + 1, y1, color);
		ctx.fill(x1 - 1, y0, x1, y1, color);
	}

	private void button(DrawContext ctx, int x0, int y0, int x1, int y1, String label, int mx, int my, Runnable action) {
		boolean over = mx >= x0 && mx < x1 && my >= y0 && my < y1;
		Glass.panel(ctx, x0, y0, x1, y1, over ? 0xFF6D79F6 : BLURPLE);
		ctx.fillGradient(x0 + 1, y0 + 1, x1 - 1, (y0 + y1) / 2, 0x20FFFFFF, 0x00FFFFFF);
		center(ctx, label, (x0 + x1) / 2, y0 + (y1 - y0 - 8) / 2, WHITE);
		buttons.add(new Btn(x0, y0, x1, y1, action));
	}

	private void smallButton(DrawContext ctx, int x, int y, String label, int mx, int my, Runnable action) {
		int w = textRenderer.getWidth(label) + 6;
		boolean over = mx >= x && mx < x + w && my >= y && my < y + 11;
		Glass.panel(ctx, x, y, x + w, y + 11, over ? 0x40FFFFFF : 0x20FFFFFF);
		ctx.drawText(textRenderer, label, x + 3, y + 2, over ? WHITE : TEXT, false);
		buttons.add(new Btn(x, y, x + w, y + 11, action));
	}

	private void iconButton(DrawContext ctx, int x, int y, String label, int mx, int my, Runnable action) {
		boolean over = mx >= x && mx < x + 14 && my >= y && my < y + 14;
		Glass.panel(ctx, x, y, x + 14, y + 14, over ? 0x60FFFFFF : 0x30FFFFFF);
		center(ctx, label, x + 7, y + 3, WHITE);
		buttons.add(new Btn(x, y, x + 14, y + 14, action));
	}

	// ---------------------------------------------------------------- input

	@Override
	public boolean mouseClicked(Click click, boolean doubled) {
		double mx = click.x(), my = click.y();
		// Newest first: things drawn on top (pop-ups, the profile card) get the click.
		if (click.button() == 0)
			for (int i = buttons.size() - 1; i >= 0; i--) {
				Btn b = buttons.get(i);
				if (b.over(mx, my)) {
					b.action().run();
					return true;
				}
			}
		if (viewingImage != null) {
			viewingImage = null;
			return true;
		}
		// Click outside a picker closes it.
		if (emojiPicker || shotPicker || settingsOpen) {
			emojiPicker = shotPicker = settingsOpen = false;
		}
		return super.mouseClicked(click, doubled);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
		if (profileUser != null)
			return true;
		if (mouseX < railX1())
			railScroll -= verticalAmount * 24;
		else if (mouseX < chatX0())
			listScroll -= verticalAmount * (guild != null ? CH_ROW * 2 : ROW);
		else if (membersVisible() && mouseX >= chatX1())
			memberScroll -= verticalAmount * 20;
		else if (mentionsOpen)
			mentionsScroll -= verticalAmount * LINE * 3;
		else
			chatScroll += verticalAmount * LINE * 3;
		return true;
	}

	private boolean ctrlDown() {
		long w = MinecraftClient.getInstance().getWindow().getHandle();
		return GLFW.glfwGetKey(w, GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS || GLFW.glfwGetKey(w, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS;
	}

	private boolean altDown() {
		long w = MinecraftClient.getInstance().getWindow().getHandle();
		return GLFW.glfwGetKey(w, GLFW.GLFW_KEY_LEFT_ALT) == GLFW.GLFW_PRESS || GLFW.glfwGetKey(w, GLFW.GLFW_KEY_RIGHT_ALT) == GLFW.GLFW_PRESS;
	}

	@Override
	public boolean keyPressed(KeyInput input) {
		int key = input.key();
		if (viewingImage != null && key == GLFW.GLFW_KEY_ESCAPE) {
			viewingImage = null;
			return true;
		}
		if ((emojiPicker || shotPicker || settingsOpen) && key == GLFW.GLFW_KEY_ESCAPE) {
			emojiPicker = shotPicker = settingsOpen = false;
			return true;
		}
		if (profileUser != null && key == GLFW.GLFW_KEY_ESCAPE) {
			profileUser = null;
			return true;
		}
		// @ suggestions: arrows to pick, Tab / Enter to insert, Esc to hide.
		if (!suggestions.isEmpty() && loggedIn()) {
			switch (key) {
				case GLFW.GLFW_KEY_UP -> {
					sugIndex = Math.floorMod(sugIndex - 1, suggestions.size());
					return true;
				}
				case GLFW.GLFW_KEY_DOWN -> {
					sugIndex = Math.floorMod(sugIndex + 1, suggestions.size());
					return true;
				}
				case GLFW.GLFW_KEY_TAB, GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
					applySuggestion(suggestions.get(sugIndex));
					return true;
				}
				case GLFW.GLFW_KEY_ESCAPE -> {
					sugDismissedAt = sugStart;
					suggestions.clear();
					return true;
				}
				default -> {
				}
			}
		}
		if (mentionsOpen && key == GLFW.GLFW_KEY_ESCAPE && loggedIn()) {
			toggleMentions();
			return true;
		}
		// Alt+Up / Alt+Down: previous / next chat in the list.
		if (loggedIn() && altDown() && (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN)) {
			stepChat(key == GLFW.GLFW_KEY_UP ? -1 : 1);
			return true;
		}
		if (!loggedIn()) {
			if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
				doLogin();
				return true;
			}
			return super.keyPressed(input);
		}
		if (open != null && !mentionsOpen) {
			if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
				sendCurrent();
				return true;
			}
			// Ctrl+V with a picture on the clipboard (e.g. Screenshot Fixer's copy) attaches it.
			if (key == GLFW.GLFW_KEY_V && ctrlDown() && PastedImage.clipboardHasImage()) {
				pasteImage();
				return true;
			}
			if (key == GLFW.GLFW_KEY_PAGE_UP) {
				chatScroll += (msgBottom() - msgTop()) * 0.8;
				return true;
			}
			if (key == GLFW.GLFW_KEY_PAGE_DOWN) {
				chatScroll -= (msgBottom() - msgTop()) * 0.8;
				return true;
			}
		}
		// The open key closes the window again (unless you're typing).
		if (dev.adyzs0.igdiscord.IgDiscord.openKey.matchesKey(input) && (open == null || this.input.getText().isEmpty())) {
			close();
			return true;
		}
		return super.keyPressed(input);
	}
}
