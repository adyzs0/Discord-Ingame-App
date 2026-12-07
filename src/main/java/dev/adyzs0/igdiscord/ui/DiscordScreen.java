package dev.adyzs0.igdiscord.ui;

import dev.adyzs0.igdiscord.Config;
import dev.adyzs0.igdiscord.net.DChannel;
import dev.adyzs0.igdiscord.net.DMessage;
import dev.adyzs0.igdiscord.net.DUser;
import dev.adyzs0.igdiscord.net.Discord;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The chat window: your DMs / group chats on the left, the open chat on the right, a message box at the bottom with
 * emojis and pictures (Ctrl+V pastes what Screenshot Fixer copied, or pick a recent screenshot).
 */
public final class DiscordScreen extends Screen {
	// Dark glass: translucent panels over a blurred game, faint light edges, blurple accents.
	private static final int BG = 0xB4141519, SIDEBAR = 0x50000000, HEADER = 0x38000000, INPUT_BG = 0x48000000,
			HOVER = 0x16FFFFFF, SELECTED = 0x385865F2, TEXT = 0xFFDBDEE1, MUTED = 0xFF949BA4, WHITE = 0xFFFFFFFF,
			BLURPLE = 0xFF5865F2, RED = 0xFFF23F43, GREEN = 0xFF23A55A, YELLOW = 0xFFF0B232, BORDER = 0x30FFFFFF,
			DIVIDER = 0x14FFFFFF, POPUP = 0xEC111215;
	private static final int ROW = 24, HEAD = 20, INPUT_H = 22, EMOJI = 9, LINE = 11;
	private static final Pattern MENTION = Pattern.compile("<@!?(\\d+)>");
	private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");
	private static final DateTimeFormatter DMHM = DateTimeFormatter.ofPattern("dd/MM HH:mm");

	private final Screen parent;
	private final Discord discord = Discord.INSTANCE;
	private final Store store = discord.store;

	private TextFieldWidget input, tokenField;
	private DChannel open;
	private double listScroll, chatScroll;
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
		return Math.max(8, width / 2 - 260);
	}

	private int px1() {
		return Math.min(width - 8, width / 2 + 260);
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
		return px0() + sideW();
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
		updateFocus();
		if (open != null)
			store.viewing = open.id;
	}

	private void updateFocus() {
		boolean login = !loggedIn();
		input.visible = !login && open != null;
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
		if (tokenField.visible != login || input.visible != (!login && open != null))
			updateFocus();
		if (login)
			renderLogin(ctx, mouseX, mouseY);
		else
			renderChat(ctx, mouseX, mouseY);
		super.render(ctx, mouseX, mouseY, delta);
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
		int x0 = px0(), y0 = py0(), x1 = px1(), y1 = py1(), sx1 = chatX0();
		Glass.panel(ctx, x0, y0, x1, y1, BG);
		ctx.fill(x0 + 1, y0, sx1, y1, SIDEBAR);
		ctx.fill(x0, y0 + 1, x0 + 1, y1 - 1, SIDEBAR);
		ctx.fillGradient(x0 + 1, y0 + 1, x1 - 1, y0 + 40, 0x10FFFFFF, 0x00FFFFFF);
		ctx.fill(sx1, y0, sx1 + 1, y1, DIVIDER);
		Glass.edge(ctx, x0, y0, x1, y1, BORDER);

		// Sidebar header + status
		ctx.fill(x0 + 1, y0 + HEAD - 1, sx1, y0 + HEAD, DIVIDER);
		int dot = switch (discord.status()) {
			case ONLINE -> store.me != null ? GREEN : YELLOW;
			case CONNECTING -> YELLOW;
			default -> RED;
		};
		ctx.fill(x0 + 6, y0 + 8, x0 + 10, y0 + 12, dot);
		String head = discord.status() == Discord.Status.ONLINE ? (store.me != null ? store.me.name() : "Loading...") : discord.status() == Discord.Status.CONNECTING ? "Connecting..." : "Offline";
		ctx.drawText(textRenderer, textRenderer.trimToWidth(head, sx1 - x0 - 18), x0 + 14, y0 + 6, WHITE, false);

		renderList(ctx, mouseX, mouseY, x0, y0 + HEAD, sx1, y1 - 16);

		// Sidebar footer: settings + log out
		int fy = y1 - 16;
		ctx.fill(x0 + 1, fy, sx1, y1 - 1, HEADER);
		ctx.fill(x0 + 1, fy, sx1, fy + 1, DIVIDER);
		smallButton(ctx, x0 + 4, fy + 3, "Settings", mouseX, mouseY, () -> settingsOpen = !settingsOpen);
		smallButton(ctx, sx1 - 4 - textRenderer.getWidth("Log out") - 6, fy + 3, "Log out", mouseX, mouseY, () -> {
			TokenStore.delete();
			discord.logout();
			open = null;
			updateFocus();
		});

		// Chat header
		ctx.fill(sx1 + 1, y0 + HEAD - 1, x1 - 1, y0 + HEAD, DIVIDER);
		if (open == null) {
			center(ctx, store.me == null ? "Loading your chats..." : "Pick a chat on the left", (sx1 + x1) / 2, (y0 + y1) / 2 - 4, MUTED);
			if (settingsOpen)
				renderSettings(ctx, mouseX, mouseY, x0, fy);
			return;
		}
		ctx.drawText(textRenderer, textRenderer.trimToWidth((open.isGroup() ? "# " : "@ ") + open.title(), x1 - sx1 - 12), sx1 + 8, y0 + 6, WHITE, false);

		renderMessages(ctx, mouseX, mouseY, sx1, msgTop(), x1, msgBottom());
		renderInput(ctx, mouseX, mouseY, sx1, x1);
		if (emojiPicker)
			renderEmojiPicker(ctx, mouseX, mouseY, x1);
		if (shotPicker)
			renderShotPicker(ctx, mouseX, mouseY, sx1);
		if (settingsOpen)
			renderSettings(ctx, mouseX, mouseY, x0, fy);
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
		};
		Runnable[] actions = {
				() -> cfg.notifications = !cfg.notifications,
				() -> cfg.sound = !cfg.sound,
				() -> cfg.soundVolume = cfg.soundVolume >= 0.99f ? 0.1f : Math.min(1f, Math.round(cfg.soundVolume * 10 + 1) / 10f),
				() -> cfg.blur = !cfg.blur,
				() -> cfg.menuButton = !cfg.menuButton,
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
			int nameMax = x1 - x0 - 32 - (unread ? 10 : 0);
			ctx.drawText(textRenderer, textRenderer.trimToWidth(c.title(), nameMax), x0 + 28, y + 8, unread ? WHITE : MUTED, false);
			if (unread)
				ctx.fill(x1 - 11, y + 10, x1 - 6, y + 15, RED);
			if (hover)
				buttons.add(new Btn(x0, Math.max(y, top), x1, Math.min(y + ROW, bottom), () -> openChat(c)));
		}
		ctx.disableScissor();
		if (list.isEmpty() && store.me != null)
			ctx.drawText(textRenderer, "No DMs yet", x0 + 8, top + 8, MUTED, false);
	}

	private void openChat(DChannel c) {
		open = c;
		store.viewing = c.id;
		chatScroll = 0;
		emojiPicker = shotPicker = false;
		if (!c.historyLoaded)
			discord.loadHistory(c, false);
		discord.markRead(c);
		updateFocus();
	}

	// ---------------------------------------------------------------- messages

	private void renderMessages(DrawContext ctx, int mouseX, int mouseY, int x0, int top, int x1, int bottom) {
		DChannel c = open;
		int textX = x0 + 30, textW = x1 - textX - 10;
		if (!c.historyLoaded) {
			center(ctx, "Loading messages...", (x0 + x1) / 2, (top + bottom) / 2, MUTED);
			return;
		}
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
				String name = m.author == null ? "Unknown" : m.author.name();
				ctx.drawText(textRenderer, name, textX, ty, WHITE, false);
				ctx.drawText(textRenderer, time(m), textX + textRenderer.getWidth(name) + 6, ty, 0xFF80848E, false);
				ty += LINE + 1;
			}
			Layout l = layout(m, textW);
			int color = m.failed ? RED : m.pending ? MUTED : m.systemText() != null ? MUTED : TEXT;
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
		ctx.disableScissor();
		if (c.messages.isEmpty())
			center(ctx, "No messages yet - say hi!", (x0 + x1) / 2, (top + bottom) / 2, MUTED);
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
		Matcher mm = MENTION.matcher(m.content);
		StringBuilder b = new StringBuilder();
		while (mm.find()) {
			DUser u = store.users.get(mm.group(1));
			mm.appendReplacement(b, Matcher.quoteReplacement("@" + (u != null ? u.name() : "someone")));
		}
		mm.appendTail(b);
		return b.toString();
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
		String text = Emojis.fromShortcodes(input.getText().trim());
		if (text.isEmpty() && attachment == null)
			return;
		PastedImage img = attachment;
		discord.send(open, text, img == null ? null : img.bytes(), img == null ? null : img.filename());
		input.setText("");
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
		if (click.button() == 0)
			for (Btn b : new ArrayList<>(buttons))
				if (b.over(mx, my)) {
					b.action().run();
					return true;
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
		if (mouseX < chatX0())
			listScroll -= verticalAmount * ROW;
		else
			chatScroll += verticalAmount * LINE * 3;
		return true;
	}

	private boolean ctrlDown() {
		long w = MinecraftClient.getInstance().getWindow().getHandle();
		return GLFW.glfwGetKey(w, GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS || GLFW.glfwGetKey(w, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS;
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
		if (!loggedIn()) {
			if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
				doLogin();
				return true;
			}
			return super.keyPressed(input);
		}
		if (open != null) {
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
