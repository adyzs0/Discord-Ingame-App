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
	private static final int SIDEBAR = 0x50000000, HEADER = 0x38000000, INPUT_BG = 0x48000000,
			HOVER = 0x16FFFFFF, TEXT = 0xFFDBDEE1, MUTED = 0xFF949BA4, WHITE = 0xFFFFFFFF,
			RED = 0xFFF23F43, GREEN = 0xFF23A55A, YELLOW = 0xFFF0B232, BORDER = 0x30FFFFFF,
			DIVIDER = 0x14FFFFFF, POPUP = 0xEC111215;
	/** Accent colours you can pick in Settings (first one is Discord's blurple). */
	static final int[] ACCENTS = {0xFF5865F2, 0xFF23A55A, 0xFFEB459E, 0xFFF0883E, 0xFF1ABC9C, 0xFFED4245, 0xFF9B59B6};
	static final String[] ACCENT_NAMES = {"Blurple", "Green", "Pink", "Orange", "Teal", "Red", "Purple"};
	/** Window background strength: Light glass / Glass / Solid. */
	static final int[] OPACITY = {0x80, 0xB4, 0xEC};
	static final String[] OPACITY_NAMES = {"Light glass", "Glass", "Solid"};
	// Set from Settings every frame (accent colour, background strength).
	private static int BG = 0xB4141519, SELECTED = 0x385865F2, BLURPLE = 0xFF5865F2;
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
	private static final DateTimeFormatter DMHM = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

	private final Screen parent;
	private final Discord discord = Discord.INSTANCE;
	private final Store store = discord.store;

	private TextFieldWidget input, tokenField;
	private DChannel open;
	/** Server shown in the sidebar, or null for your DMs. */
	private DGuild guild;
	/** What the big right part shows: the open chat, your mentions, settings or friends. */
	private enum Pane {CHAT, MENTIONS, SETTINGS, FRIENDS, SEARCH, PINS}

	private Pane pane = Pane.CHAT;
	// Server search, friends' "Add" box
	private TextFieldWidget searchField, friendField, msgSearchField;
	/** Unsent text per chat (kept while the game runs). */
	private static final Map<String, String> DRAFTS = new HashMap<>();
	private String lastTypedText = "";
	private boolean searchOpen;
	/** Friends tab: 0 online, 1 all, 2 pending, 3 add. */
	private int friendTab;
	private String friendMsg;
	private boolean friendMsgOk;
	// Message menu (right click or the ... button), editing, replying
	private record MsgMenu(DMessage m, DChannel c, int x, int y) {
	}

	private MsgMenu messageMenu;
	private boolean deleteArmed;
	private DMessage editing, replyingTo;
	private boolean replyPing = true;
	private String savedDraft;
	private String actionError;
	private boolean membersOpen, restored;
	private double listScroll, chatScroll, railScroll, memberScroll, mentionsScroll, paneScroll;
	// Moving / resizing the window and dragging scroll bars (tracked in render while the button is held).
	private enum Drag {NONE, MOVE, RESIZE, SCROLL, SLIDER}

	private Drag drag = Drag.NONE;
	private int dragX, dragY, dragW, dragH;
	private ScrollRef dragScroll;
	private double dragScrollStart, dragScrollScale;
	/** Window position and size this frame. */
	private int wx0, wy0, wx1, wy1;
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
	private boolean emojiPicker, shotPicker;
	private DMessage.Image viewingImage;
	private final List<Btn> buttons = new ArrayList<>();
	private final Map<DMessage, Layout> layouts = new HashMap<>();
	private int chatContentHeight;

	private record Btn(int x0, int y0, int x1, int y1, Runnable action, Runnable right) {
		Btn(int x0, int y0, int x1, int y1, Runnable action) {
			this(x0, y0, x1, y1, action, null);
		}

		boolean over(double x, double y) {
			return x >= x0 && x < x1 && y >= y0 && y < y1;
		}
	}

	/** A scroll position the scroll bars can read and change. */
	private interface ScrollRef {
		double get();

		void set(double v);
	}

	/** A piece of a laid-out line: text, an emoji picture, or a link, at x. */
	private record Seg(int x, String text, String emojiUrl, String url) {
	}

	/** One line of a link preview (url set = clickable title). */
	private record EmbedLine(String text, int color, String url) {
	}

	private record Layout(int width, String content, String extrasKey, List<List<Seg>> lines, List<int[]> imageSizes,
						  List<EmbedLine> embedLines, int height) {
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
		return wx0;
	}

	private int px1() {
		return wx1;
	}

	private static final int MIN_W = 380, MIN_H = 210;

	/** Window rectangle: where you dragged / resized it (saved as a share of the screen), or centred. */
	private void layoutWindow() {
		Config cfg = Config.get();
		int w = cfg.winW > 0 ? Math.round(cfg.winW * width) : 560, h = cfg.winH > 0 ? Math.round(cfg.winH * height) : 300;
		w = Math.max(Math.min(MIN_W, width - 16), Math.min(w, width - 16));
		h = Math.max(Math.min(MIN_H, height - 16), Math.min(h, height - 16));
		int x = cfg.winX >= 0 ? Math.round(cfg.winX * width) : (width - w) / 2;
		int y = cfg.winY >= 0 ? Math.round(cfg.winY * height) : (height - h) / 2;
		x = Math.max(4, Math.min(x, width - w - 4));
		y = Math.max(4, Math.min(y, height - h - 4));
		wx0 = x;
		wy0 = y;
		wx1 = x + w;
		wy1 = y + h;
	}

	/** Accent colour and background strength from Settings. */
	private static void applyTheme() {
		Config cfg = Config.get();
		BLURPLE = ACCENTS[Math.floorMod(cfg.accent, ACCENTS.length)];
		SELECTED = 0x38000000 | (BLURPLE & 0xFFFFFF);
		BG = (OPACITY[Math.floorMod(cfg.opacity, OPACITY.length)] << 24) | 0x141519;
	}

	private boolean chatShown() {
		return pane == Pane.CHAT;
	}

	private int railX1() {
		return px0() + RAIL;
	}

	private int py0() {
		return wy0;
	}

	private int py1() {
		return wy1;
	}

	private int sideW() {
		return Math.max(100, Math.min(150, (px1() - px0()) / 3));
	}

	private int chatX0() {
		return railX1() + sideW();
	}

	/** Member list showing on the right? */
	private boolean membersVisible() {
		return membersOpen && chatShown() && open != null && (open.isGroup() || open.isGuild());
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
		return inputY() - (attachment != null || attachmentStatus != null ? 44 : 4) - (editing != null || replyingTo != null ? 14 : 0) - 9;
	}

	private boolean loggedIn() {
		return discord.hasToken() && discord.status() != Discord.Status.BAD_TOKEN;
	}

	@Override
	protected void init() {
		applyTheme();
		layoutWindow();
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
		String oldSearch = searchField == null ? "" : searchField.getText(), oldFriend = friendField == null ? "" : friendField.getText();
		searchField = new TextFieldWidget(textRenderer, 0, 0, 180, 10, Text.empty());
		searchField.setMaxLength(100);
		searchField.setDrawsBackground(false);
		searchField.setPlaceholder(Text.literal("Find a server"));
		searchField.setText(oldSearch);
		addDrawableChild(searchField);
		friendField = new TextFieldWidget(textRenderer, 0, 0, 180, 10, Text.empty());
		friendField.setMaxLength(40);
		friendField.setDrawsBackground(false);
		friendField.setPlaceholder(Text.literal("Their username"));
		friendField.setText(oldFriend);
		addDrawableChild(friendField);
		String oldMsgSearch = msgSearchField == null ? "" : msgSearchField.getText();
		msgSearchField = new TextFieldWidget(textRenderer, 0, 0, 180, 10, Text.empty());
		msgSearchField.setMaxLength(200);
		msgSearchField.setDrawsBackground(false);
		msgSearchField.setPlaceholder(Text.literal("Search messages"));
		msgSearchField.setText(oldMsgSearch);
		addDrawableChild(msgSearchField);
		String oldEmoji = emojiField == null ? "" : emojiField.getText();
		emojiField = new TextFieldWidget(textRenderer, 0, 0, 140, 10, Text.empty());
		emojiField.setMaxLength(40);
		emojiField.setDrawsBackground(false);
		emojiField.setPlaceholder(Text.literal("Find an emoji"));
		emojiField.setText(oldEmoji);
		addDrawableChild(emojiField);
		if (!restored) { // bring back the server / chat you had open last time
			restored = true;
			membersOpen = navMembersOpen;
			guild = navGuildId == null ? null : store.guilds.get(navGuildId);
			DChannel last = store.find(navOpenId);
			if (last != null && (guild == null ? !last.isGuild() : guild.id.equals(last.guildId)))
				openChat(last);
		}
		updateFocus();
		if (open != null && chatShown())
			store.viewing = open.id;
	}

	private void updateFocus() {
		boolean login = !loggedIn();
		input.visible = !login && open != null && chatShown();
		input.active = input.visible;
		tokenField.visible = login && qr == null;
		tokenField.active = tokenField.visible;
		boolean friendsAdd = !login && pane == Pane.FRIENDS && friendTab == 3;
		friendField.visible = friendField.active = friendsAdd;
		searchField.visible = searchField.active = !login && searchOpen;
		msgSearchField.visible = msgSearchField.active = !login && pane == Pane.SEARCH && !searchOpen;
		emojiField.visible = emojiField.active = !login && emojiPicker && (reactTarget != null || (chatShown() && open != null));
		setFocused(login ? tokenField : searchOpen ? searchField : emojiField.visible ? emojiField : friendsAdd ? friendField
				: msgSearchField.visible ? msgSearchField : input);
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
		if (qr != null) { // closing the window stops the QR login
			qr.cancel();
			qr = null;
		}
		store.viewing = null;
		RemoteImages.clearLarge();
		layouts.clear();
	}

	// ---------------------------------------------------------------- render

	@Override
	public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
		buttons.clear();
		applyTheme();
		layoutWindow();
		trackDrag(mouseX, mouseY);
		boolean login = !loggedIn();
		railTip = null;
		if (tokenField.visible != (login && qr == null) || input.visible != (!login && open != null && chatShown())
				|| searchField.visible != (!login && searchOpen) || friendField.visible != (!login && pane == Pane.FRIENDS && friendTab == 3)
				|| msgSearchField.visible != (!login && pane == Pane.SEARCH && !searchOpen)
				|| emojiField.visible != (!login && emojiPicker && (reactTarget != null || (chatShown() && open != null))))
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
			updateEmojiSuggestions();
			input.setY(inputY() + 7);
			String typed = input.getText();
			if (open != null && chatShown() && editing == null && !typed.isEmpty() && !typed.equals(lastTypedText) && canSendHere())
				discord.typing(open);
			lastTypedText = typed;
		}
		if (login && qr != null)
			renderQrLogin(ctx, mouseX, mouseY);
		else if (login)
			renderLogin(ctx, mouseX, mouseY);
		else {
			renderChat(ctx, mouseX, mouseY);
			if (searchOpen)
				renderSearch(ctx, mouseX, mouseY);
		}
		super.render(ctx, mouseX, mouseY, delta);
		if (!login) {
			renderRailTip(ctx);
			if (messageMenu != null)
				renderMessageMenu(ctx, mouseX, mouseY);
			if (guildMenu != null)
				renderGuildMenu(ctx, mouseX, mouseY);
			if (convMenu)
				renderConvMenu(ctx, mouseX, mouseY);
			if (reactPopup != null)
				renderReactors(ctx);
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
		// Other way in: scan a QR code with the Discord app (no token to copy).
		String qrLabel = "Log in with QR code instead";
		int qw = textRenderer.getWidth(qrLabel) + 14;
		boolean over = mouseX >= cx - qw / 2 && mouseX < cx + qw / 2 && mouseY >= y1 + 6 && mouseY < y1 + 20;
		Glass.panel(ctx, cx - qw / 2, y1 + 6, cx + qw / 2, y1 + 20, over ? 0x60000000 | (BLURPLE & 0xFFFFFF) : 0x40000000);
		Glass.edge(ctx, cx - qw / 2, y1 + 6, cx + qw / 2, y1 + 20, BLURPLE);
		center(ctx, qrLabel, cx, y1 + 9, WHITE);
		buttons.add(new Btn(cx - qw / 2, y1 + 6, cx + qw / 2, y1 + 20, this::startQr));
	}

	// ---------------------------------------------------------------- QR code login

	private dev.adyzs0.igdiscord.net.QrLogin qr;
	private String qrMatrixFor;
	private com.google.zxing.common.BitMatrix qrMatrix;

	private void startQr() {
		if (qr != null)
			qr.cancel();
		qr = new dev.adyzs0.igdiscord.net.QrLogin(token -> {
			TokenStore.save(token);
			discord.login(token);
			qr = null;
			updateFocus();
		});
		qr.start();
		updateFocus();
	}

	private void stopQr() {
		if (qr != null)
			qr.cancel();
		qr = null;
		updateFocus();
	}

	private void renderQrLogin(DrawContext ctx, int mouseX, int mouseY) {
		dev.adyzs0.igdiscord.net.QrLogin q = qr;
		int cx = width / 2, cy = height / 2;
		int x0 = cx - 130, y0 = cy - 100, x1 = cx + 130, y1 = cy + 100;
		glassPanel(ctx, x0, y0, x1, y1);
		ctx.fill(x0 + 20, y0, x1 - 20, y0 + 1, 0xA05865F2);
		center(ctx, "Log in with QR code", cx, y0 + 10, WHITE);
		int box = 120, bx = cx - box / 2, by = y0 + 26;
		switch (q.state) {
			case CONNECTING -> center(ctx, "Getting a code from Discord...", cx, by + box / 2 - 4, MUTED);
			case WAITING -> {
				drawQr(ctx, q.qrText, bx, by, box);
				center(ctx, "Discord app on your phone: Settings ->", cx, by + box + 8, TEXT);
				center(ctx, "Scan QR Code, then point it here", cx, by + box + 19, TEXT);
			}
			case SCANNED, LOGGING_IN, DONE -> {
				if (q.userAvatarUrl != null)
					drawAvatar(ctx, q.userAvatarUrl, cx - 20, by + 20, 40, RemoteImages.guiScale(), 0xFF4E5058);
				else
					ctx.fill(cx - 20, by + 20, cx + 20, by + 60, BLURPLE);
				center(ctx, q.userName != null ? q.userName : "", cx, by + 68, WHITE);
				center(ctx, q.state == dev.adyzs0.igdiscord.net.QrLogin.State.SCANNED ? "Tap \"Yes, log me in\" on your phone" : "Logging in...", cx, by + 84, TEXT);
			}
			case FAILED -> {
				for (OrderedText line : textRenderer.wrapLines(Text.literal(q.error == null ? "Something went wrong" : q.error), 220)) {
					int lw = textRenderer.getWidth(line);
					ctx.drawText(textRenderer, line, cx - lw / 2, by + 40, RED, false);
					by += LINE;
				}
				button(ctx, cx - 45, y0 + 26 + 70, cx + 45, y0 + 26 + 84, "New code", mouseX, mouseY, this::startQr);
			}
		}
		button(ctx, cx - 45, y1 - 22, cx + 45, y1 - 8, "Use a token", mouseX, mouseY, this::stopQr);
	}

	/** Black squares on white, sharp at any size. The code is made once per text. */
	private void drawQr(DrawContext ctx, String text, int x, int y, int size) {
		if (text == null)
			return;
		if (!text.equals(qrMatrixFor)) {
			try {
				java.util.Map<com.google.zxing.EncodeHintType, Object> hints = new java.util.EnumMap<>(com.google.zxing.EncodeHintType.class);
				hints.put(com.google.zxing.EncodeHintType.MARGIN, 0);
				hints.put(com.google.zxing.EncodeHintType.ERROR_CORRECTION, com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M);
				qrMatrix = new com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0, hints);
				qrMatrixFor = text;
			} catch (Exception e) {
				qrMatrix = null;
				return;
			}
		}
		com.google.zxing.common.BitMatrix m = qrMatrix;
		if (m == null)
			return;
		int n = m.getWidth(), cell = Math.max(1, (size - 8) / n), real = cell * n, ox = x + (size - real) / 2, oy = y + (size - real) / 2;
		ctx.fill(ox - 4, oy - 4, ox + real + 4, oy + real + 4, 0xFFFFFFFF); // quiet zone
		for (int r = 0; r < n; r++)
			for (int c = 0; c < n; c++)
				if (m.get(c, r))
					ctx.fill(ox + c * cell, oy + r * cell, ox + (c + 1) * cell, oy + (r + 1) * cell, 0xFF000000);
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
		if (guild != null && store.me != null) { // server name: click for the server menu
			head += " ▾";
			DGuild hg = guild;
			if (mouseX >= rx1 && mouseX < sx1 && mouseY >= y0 && mouseY < y0 + HEAD) {
				ctx.fill(rx1 + 1, y0 + 1, sx1, y0 + HEAD - 1, HOVER);
				buttons.add(new Btn(rx1, y0, sx1, y0 + HEAD, () -> openGuildMenu(hg, rx1 + 4, y0 + HEAD)));
			}
		}
		ctx.drawText(textRenderer, textRenderer.trimToWidth(head, sx1 - rx1 - 18), rx1 + 14, y0 + 6, WHITE, false);

		if (guild != null)
			renderGuildList(ctx, mouseX, mouseY, rx1, y0 + HEAD, sx1, y1 - 16);
		else
			renderList(ctx, mouseX, mouseY, rx1, y0 + HEAD, sx1, y1 - 16);

		// Sidebar footer: settings + log out
		int fy = y1 - 16;
		ctx.fill(rx1 + 1, fy, sx1, y1 - 1, HEADER);
		ctx.fill(rx1 + 1, fy, sx1, fy + 1, DIVIDER);
		smallButton(ctx, rx1 + 4, fy + 3, "Settings", mouseX, mouseY, () -> setPane(pane == Pane.SETTINGS ? Pane.CHAT : Pane.SETTINGS));
		smallButton(ctx, sx1 - 4 - textRenderer.getWidth("Log out") - 6, fy + 3, "Log out", mouseX, mouseY, () -> {
			TokenStore.delete();
			discord.logout();
			open = null;
			guild = null;
			pane = Pane.CHAT;
			profileUser = null;
			navGuildId = navOpenId = navLastDmId = null;
			updateFocus();
		});

		// Chat header (the "_" on the far right hides the window; you stay connected)
		ctx.fill(sx1 + 1, y0 + HEAD - 1, x1 - 1, y0 + HEAD, DIVIDER);
		{
			int mx0 = x1 - 18;
			boolean over = mouseX >= mx0 && mouseX < mx0 + 12 && mouseY >= y0 + 4 && mouseY < y0 + 15;
			Glass.panel(ctx, mx0, y0 + 4, mx0 + 12, y0 + 15, over ? 0x40FFFFFF : 0x18FFFFFF);
			ctx.fill(mx0 + 3, y0 + 11, mx0 + 9, y0 + 12, WHITE);
			buttons.add(new Btn(mx0, y0 + 4, mx0 + 12, y0 + 15, this::close));
			if (over) {
				railTip = "Minimize (stays connected, U opens it again)";
				railTipY = -1000;
				ctx.drawText(textRenderer, "Minimize - stays connected", mx0 - 6 - textRenderer.getWidth("Minimize - stays connected"), y0 + 6, MUTED, false);
			}
		}
		int hx1 = x1 - 22; // right edge for header buttons
		switch (pane) {
			case MENTIONS -> {
				ctx.drawText(textRenderer, "@ Mentions", sx1 + 8, y0 + 6, WHITE, false);
				int rb = hx1 - textRenderer.getWidth("Refresh") - 6;
				smallButton(ctx, rb, y0 + 4, "Refresh", mouseX, mouseY, discord::loadMentions);
				smallButton(ctx, rb - 4 - textRenderer.getWidth("Read all pings") - 6, y0 + 4, "Read all pings", mouseX, mouseY, discord::readAllPings);
				renderMentions(ctx, mouseX, mouseY, sx1, y0 + HEAD, x1, y1);
				renderResizeGrip(ctx);
				return;
			}
			case SETTINGS -> {
				ctx.drawText(textRenderer, "Settings", sx1 + 8, y0 + 6, WHITE, false);
				renderSettingsPage(ctx, mouseX, mouseY, sx1, y0 + HEAD, x1, y1);
				renderResizeGrip(ctx);
				return;
			}
			case FRIENDS -> {
				renderFriends(ctx, mouseX, mouseY, sx1, y0, x1, y1);
				renderResizeGrip(ctx);
				return;
			}
			case SEARCH -> {
				renderSearchPane(ctx, mouseX, mouseY, sx1, y0, x1, y1);
				renderResizeGrip(ctx);
				return;
			}
			case PINS -> {
				renderPinsPane(ctx, mouseX, mouseY, sx1, y0, x1, y1);
				renderResizeGrip(ctx);
				return;
			}
			default -> {
			}
		}
		if (open == null) {
			String hint = store.me == null ? "Loading your chats..." : guild != null ? "Pick a channel on the left" : "Pick a chat on the left";
			center(ctx, hint, (sx1 + x1) / 2, (y0 + y1) / 2 - 4, MUTED);
			ctx.drawText(textRenderer, "Drag this bar to move the window", sx1 + 8, y0 + 6, 0xFF6D6F78, false);
			renderResizeGrip(ctx);
			return;
		}
		// "..." chat menu: search, pins, mute, mark read
		int cmx = hx1 - 18;
		{
			boolean over = mouseX >= cmx && mouseX < cmx + 16 && mouseY >= y0 + 4 && mouseY < y0 + 15;
			Glass.panel(ctx, cmx, y0 + 4, cmx + 16, y0 + 15, over || convMenu ? 0x40FFFFFF : 0x20FFFFFF);
			center(ctx, "...", cmx + 8, y0 + 5, WHITE);
			int menuX = cmx + 16, menuY = y0 + 15;
			buttons.add(new Btn(cmx, y0 + 4, cmx + 16, y0 + 15, () -> {
				convMenu = !convMenu;
				convMenuX = menuX;
				convMenuY = menuY;
			}));
		}
		if (open.muted)
			ctx.drawText(textRenderer, "muted", cmx - 4 - textRenderer.getWidth("muted"), y0 + 6, 0xFF6D6F78, false);
		int titleMax = cmx - (open.muted ? textRenderer.getWidth("muted") + 8 : 0) - sx1 - 12;
		if (open.isGroup() || open.isGuild()) {
			String label = "Members";
			int bw = textRenderer.getWidth(label) + 6, bx = cmx - (open.muted ? textRenderer.getWidth("muted") + 8 : 0) - 4 - bw;
			smallButton(ctx, bx, y0 + 4, label, mouseX, mouseY, this::toggleMembers);
			if (membersOpen)
				outline(ctx, bx, y0 + 4, bx + bw, y0 + 15, BLURPLE);
			titleMax = bx - sx1 - 14;
		}
		String title = (open.isVoice() ? "♪ " : open.isGroup() || open.isGuild() ? "# " : "@ ") + open.title();
		String shown = textRenderer.trimToWidth(title, titleMax);
		ctx.drawText(textRenderer, shown, sx1 + 8, y0 + 6, WHITE, false);
		if (open.isVoice() && guildOf(open) != null) {
			int n = guildOf(open).inVoice(open, store.users).size();
			int tx = sx1 + 8 + textRenderer.getWidth(shown) + 8, room = sx1 + 8 + titleMax - tx;
			if (room > 20)
				ctx.drawText(textRenderer, textRenderer.trimToWidth(n + " in voice - join the call from the Discord app", room), tx, y0 + 6, 0xFF80848E, false);
		} else if (open.isGuild() && open.topic != null && !open.topic.isBlank()) {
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
		renderEmojiSuggestions(ctx, mouseX, mouseY, sx1);
		renderResizeGrip(ctx);
	}

	// ---------------------------------------------------------------- window: move, resize, scroll bars

	/** While the mouse button is held: move / resize the window or drag a scroll bar. */
	private void trackDrag(int mx, int my) {
		if (drag == Drag.NONE || client == null)
			return;
		long handle = client.getWindow().getHandle();
		Config cfg = Config.get();
		if (GLFW.glfwGetMouseButton(handle, GLFW.GLFW_MOUSE_BUTTON_LEFT) != GLFW.GLFW_PRESS) {
			if (drag == Drag.SLIDER && sliderChime && cfg.sound)
				Chime.preview(); // hear the new volume
			if (drag != Drag.SCROLL)
				cfg.save();
			sliderSet = null;
			drag = Drag.NONE;
			dragScroll = null;
			return;
		}
		switch (drag) {
			case MOVE -> {
				cfg.winW = (float) (wx1 - wx0) / width;
				cfg.winH = (float) (wy1 - wy0) / height;
				cfg.winX = (float) (mx - dragX) / width;
				cfg.winY = (float) (my - dragY) / height;
			}
			case RESIZE -> {
				cfg.winX = (float) wx0 / width;
				cfg.winY = (float) wy0 / height;
				cfg.winW = (float) Math.max(MIN_W, dragW + mx - dragX) / width;
				cfg.winH = (float) Math.max(MIN_H, dragH + my - dragY) / height;
			}
			case SCROLL -> {
				if (dragScroll != null)
					dragScroll.set(dragScrollStart + (my - dragY) * dragScrollScale);
			}
			case SLIDER -> {
				if (sliderSet != null)
					sliderSet.accept(Math.max(0, Math.min(1, (mx - sliderX0) / (double) sliderW)));
			}
			default -> {
			}
		}
		layoutWindow();
	}

	private void renderResizeGrip(DrawContext ctx) {
		int c = drag == Drag.RESIZE ? BLURPLE : 0x80FFFFFF;
		for (int i = 0; i < 3; i++)
			for (int j = 0; j <= i; j++)
				ctx.fill(wx1 - 3 - j * 2, wy1 - 3 - (i - j) * 2, wx1 - 2 - j * 2, wy1 - 2 - (i - j) * 2, c);
	}

	/**
	 * Scroll bar with arrow buttons on the right edge of an area (for when the mouse wheel isn't an option). Drag the
	 * thumb, click the track to jump, or click the arrows. {@code inverted}: 0 means "at the bottom" (the chat).
	 */
	private void scrollbar(DrawContext ctx, int mx, int my, int x1, int top, int bottom, int total, ScrollRef ref, boolean inverted) {
		int view = bottom - top;
		if (total <= view || view < 30)
			return;
		double max = total - view;
		double pos = inverted ? max - ref.get() : ref.get();
		int bx0 = x1 - 7, arrow = 8, trackTop = top + arrow + 1, trackBottom = bottom - arrow - 1, trackH = trackBottom - trackTop;
		int thumbH = Math.max(10, (int) ((long) trackH * view / total));
		int thumbY = trackTop + (int) ((trackH - thumbH) * Math.max(0, Math.min(1, pos / max)));
		ctx.fill(bx0, top, x1 - 1, bottom, 0x30000000);
		boolean thumbOver = mx >= bx0 && mx < x1 && my >= thumbY && my < thumbY + thumbH;
		ctx.fill(bx0 + 2, thumbY, x1 - 3, thumbY + thumbH, thumbOver || (drag == Drag.SCROLL && dragScroll == ref) ? WHITE : 0x90FFFFFF);
		double step = Math.max(LINE * 3, view * 0.6);
		java.util.function.DoubleConsumer setPos = p -> {
			double c = Math.max(0, Math.min(max, p));
			ref.set(inverted ? max - c : c);
		};
		boolean upOver = mx >= bx0 && mx < x1 && my >= top && my < top + arrow;
		boolean downOver = mx >= bx0 && mx < x1 && my >= bottom - arrow && my < bottom;
		ctx.fill(bx0, top, x1 - 1, top + arrow, upOver ? 0x60FFFFFF : 0x30FFFFFF);
		ctx.fill(bx0, bottom - arrow, x1 - 1, bottom, downOver ? 0x60FFFFFF : 0x30FFFFFF);
		center(ctx, "▴", bx0 + 3, top, WHITE);
		center(ctx, "▾", bx0 + 3, bottom - arrow, WHITE);
		buttons.add(new Btn(bx0, top, x1, top + arrow, () -> setPos.accept(pos - step)));
		buttons.add(new Btn(bx0, bottom - arrow, x1, bottom, () -> setPos.accept(pos + step)));
		int fmy = my;
		buttons.add(new Btn(bx0, trackTop, x1, trackBottom, () -> {
			if (fmy >= thumbY && fmy < thumbY + thumbH) {
				drag = Drag.SCROLL;
				dragScroll = ref;
				dragY = fmy;
				dragScrollStart = ref.get();
				double perPixel = max / Math.max(1, trackH - thumbH);
				dragScrollScale = inverted ? -perPixel : perPixel;
			} else {
				setPos.accept(pos + (fmy < thumbY ? -view : view));
			}
		}));
	}

	// ---------------------------------------------------------------- settings page

	private static final String[] SETTINGS_SECTIONS = {"Notifications", "Appearance", "Window", "Discord Status", "Account"};
	private static final String[] SETTINGS_ICONS = {"♪", "◐", "▣", "●", "☺"};
	private static int settingsSection;
	/** Height of the settings content last frame (scrolling stops exactly at the end). */
	private int settingsContentH;
	// Volume slider drag
	private int sliderX0, sliderW;
	private java.util.function.DoubleConsumer sliderSet;
	private boolean sliderChime;

	private void renderSettingsPage(DrawContext ctx, int mx, int my, int x0, int top, int x1, int bottom) {
		Config cfg = Config.get();
		// Left: sections
		int navW = Math.min(104, (x1 - x0) / 3), nx1 = x0 + navW;
		ctx.fill(x0 + 1, top, nx1, bottom - 1, 0x26000000);
		ctx.fill(nx1, top, nx1 + 1, bottom - 1, DIVIDER);
		for (int i = 0; i < SETTINGS_SECTIONS.length; i++) {
			int ry = top + 6 + i * 18, idx = i;
			boolean sel = settingsSection == i, over = mx >= x0 && mx < nx1 && my >= ry && my < ry + 16;
			if (sel) {
				Glass.panel(ctx, x0 + 4, ry, nx1 - 4, ry + 16, SELECTED);
				ctx.fill(x0 + 4, ry + 3, x0 + 5, ry + 13, BLURPLE);
			} else if (over)
				Glass.panel(ctx, x0 + 4, ry, nx1 - 4, ry + 16, HOVER);
			ctx.drawText(textRenderer, SETTINGS_ICONS[i], x0 + 10, ry + 4, sel ? BLURPLE : MUTED, false);
			ctx.drawText(textRenderer, textRenderer.trimToWidth(SETTINGS_SECTIONS[i], navW - 30), x0 + 22, ry + 4, sel || over ? WHITE : TEXT, false);
			buttons.add(new Btn(x0 + 4, ry, nx1 - 4, ry + 16, () -> {
				settingsSection = idx;
				paneScroll = 0;
			}));
		}
		ctx.drawText(textRenderer, "In-Game Discord", x0 + 8, bottom - 22, 0xFF6D6F78, false);
		ctx.drawText(textRenderer, "v" + net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("igdiscord")
				.map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("?"), x0 + 8, bottom - 12, 0xFF6D6F78, false);

		// Right: the chosen section, in cards. Clamp the scroll first so it never goes past the end.
		int cx0 = nx1 + 10, cx1 = x1 - 12, view = bottom - top;
		paneScroll = Math.max(0, Math.min(paneScroll, Math.max(0, settingsContentH - view)));
		ctx.enableScissor(nx1 + 1, top, x1, bottom);
		int[] y = {top + 10 - (int) paneScroll};
		int start = y[0];
		ctx.drawText(textRenderer, SETTINGS_SECTIONS[settingsSection], cx0, y[0], WHITE, false);
		y[0] += 16;
		switch (settingsSection) {
			case 0 -> {
				int c = beginCard(y);
				switchRow(ctx, mx, my, cx0, cx1, y, top, bottom, "Pop-ups", "A small card in the corner when a message arrives", cfg.notifications,
						() -> cfg.notifications = !cfg.notifications);
				switchRow(ctx, mx, my, cx0, cx1, y, top, bottom, "Sound", "Chime with the pop-up (your own: notification.wav)", cfg.sound, () -> {
					cfg.sound = !cfg.sound;
					if (cfg.sound)
						Chime.preview();
				});
				sliderRow(ctx, mx, my, cx0, cx1, y, top, bottom, "Volume", cfg.soundVolume, v -> cfg.soundVolume = (float) Math.max(0.05, v));
				endCard(ctx, cx0, cx1, c, y);
				ctx.drawText(textRenderer, "WHICH CHATS POP UP", cx0, y[0], 0xFF80848E, false);
				y[0] += 10;
				int c2 = beginCard(y);
				switchRow(ctx, mx, my, cx0, cx1, y, top, bottom, "Direct messages", "Every new DM", cfg.notifyDMs, () -> cfg.notifyDMs = !cfg.notifyDMs);
				switchRow(ctx, mx, my, cx0, cx1, y, top, bottom, "Group chats", "New messages in your group chats", cfg.notifyGroups, () -> cfg.notifyGroups = !cfg.notifyGroups);
				switchRow(ctx, mx, my, cx0, cx1, y, top, bottom, "Group chats: only when mentioned", "Quiet groups unless someone @s you",
						cfg.groupMentionsOnly, () -> cfg.groupMentionsOnly = !cfg.groupMentionsOnly);
				switchRow(ctx, mx, my, cx0, cx1, y, top, bottom, "Server mentions", "When someone mentions you in a server", cfg.notifyServers,
						() -> cfg.notifyServers = !cfg.notifyServers);
				ctx.drawText(textRenderer, textRenderer.trimToWidth("Mute a single chat or channel from its ... menu.", cx1 - cx0 - 20), cx0 + 10, y[0], 0xFF6D6F78, false);
				y[0] += 12;
				endCard(ctx, cx0, cx1, c2, y);
				ctx.drawText(textRenderer, "POP-UP POSITION", cx0, y[0], 0xFF80848E, false);
				y[0] += 10;
				int c3 = beginCard(y);
				rowLabel(ctx, cx0, cx1, y, "Corner", "Where pop-ups appear while you play");
				segmented(ctx, mx, my, cx0 + 10, y[0], new String[]{"Top right", "Top left", "Bottom right", "Bottom left"}, Math.floorMod(cfg.hudCorner, 4), i -> {
					cfg.hudCorner = i;
					cfg.save();
				});
				y[0] += 20;
				sliderRow(ctx, mx, my, cx0, cx1, y, top, bottom, "Stay on screen: " + cfg.hudSeconds + " s", (cfg.hudSeconds - 2) / 13.0,
						v -> cfg.hudSeconds = 2 + (int) Math.round(v * 13));
				pillButton(ctx, mx, my, cx0 + 10, y[0], "Test pop-up", BLURPLE, Notify::test);
				y[0] += 20;
				endCard(ctx, cx0, cx1, c3, y);
			}
			case 1 -> {
				int c = beginCard(y);
				rowLabel(ctx, cx0, cx1, y, "Accent colour", ACCENT_NAMES[Math.floorMod(cfg.accent, ACCENTS.length)]);
				int sx = cx0 + 10;
				for (int i = 0; i < ACCENTS.length; i++, sx += 20) {
					int idx = i;
					boolean sel = Math.floorMod(cfg.accent, ACCENTS.length) == i;
					boolean over = mx >= sx && mx < sx + 16 && my >= y[0] && my < y[0] + 16 && my >= top && my < bottom;
					Glass.panel(ctx, sx, y[0], sx + 16, y[0] + 16, ACCENTS[i]);
					if (sel || over)
						Glass.edge(ctx, sx - 2, y[0] - 2, sx + 18, y[0] + 18, sel ? WHITE : 0x80FFFFFF);
					if (over)
						buttons.add(new Btn(sx, y[0], sx + 16, y[0] + 16, () -> {
							cfg.accent = idx;
							cfg.save();
						}));
				}
				y[0] += 24;
				divider(ctx, cx0, cx1, y);
				rowLabel(ctx, cx0, cx1, y, "Background", "How see-through the window is");
				segmented(ctx, mx, my, cx0 + 10, y[0], OPACITY_NAMES, Math.floorMod(cfg.opacity, OPACITY.length), i -> {
					cfg.opacity = i;
					cfg.save();
				});
				y[0] += 20;
				divider(ctx, cx0, cx1, y);
				switchRow(ctx, mx, my, cx0, cx1, y, top, bottom, "Compact chat", "No pictures next to names, more messages fit", cfg.compactChat,
						() -> cfg.compactChat = !cfg.compactChat);
				switchRow(ctx, mx, my, cx0, cx1, y, top, bottom, "Blur behind the window", "Turn off on a weak PC (saves GPU)", cfg.blur, () -> cfg.blur = !cfg.blur);
				switchRow(ctx, mx, my, cx0, cx1, y, top, bottom, "Discord button in menus", "On the title screen and pause menu", cfg.menuButton,
						() -> cfg.menuButton = !cfg.menuButton);
				endCard(ctx, cx0, cx1, c, y);
			}
			case 2 -> {
				int c = beginCard(y);
				rowLabel(ctx, cx0, cx1, y, "Move and resize", "Drag the top bar to move, the corner ◢ to resize");
				ctx.drawText(textRenderer, "Now: " + (wx1 - wx0) + " x " + (wy1 - wy0), cx0 + 10, y[0], MUTED, false);
				y[0] += 14;
				divider(ctx, cx0, cx1, y);
				rowLabel(ctx, cx0, cx1, y, "Reset", "Back to the middle of the screen, normal size");
				pillButton(ctx, mx, my, cx0 + 10, y[0], "Reset size and position", BLURPLE, () -> {
					cfg.winX = cfg.winY = cfg.winW = cfg.winH = -1;
					cfg.save();
				});
				y[0] += 20;
				endCard(ctx, cx0, cx1, c, y);
			}
			case 3 -> {
				int c = beginCard(y);
				switchRow(ctx, mx, my, cx0, cx1, y, top, bottom, "Show where you play", "Server name and address, or Singleplayer", cfg.showServerInStatus,
						() -> cfg.showServerInStatus = !cfg.showServerInStatus);
				switchRow(ctx, mx, my, cx0, cx1, y, top, bottom, "Status picture", "Needs your Discord app's id below", cfg.statusPicture,
						() -> cfg.statusPicture = !cfg.statusPicture);
				divider(ctx, cx0, cx1, y);
				String id = cfg.statusAppId == null || cfg.statusAppId.isBlank() ? "not set" : cfg.statusAppId;
				rowLabel(ctx, cx0, cx1, y, "Application ID", id);
				int bx = pillButton(ctx, mx, my, cx0 + 10, y[0], "Paste", BLURPLE, () -> {
					String clip = client.keyboard.getClipboard().trim();
					if (clip.matches("\\d{15,21}")) {
						cfg.statusAppId = clip;
						cfg.save();
					}
				});
				pillButton(ctx, mx, my, bx + 4, y[0], "Clear", 0xFF4E5058, () -> {
					cfg.statusAppId = "";
					cfg.save();
				});
				y[0] += 20;
				for (OrderedText line : textRenderer.wrapLines(Text.literal("Picture: the art asset named \"minecraft\" in your app's Rich Presence page. While a server is shown, its own icon is used."), cx1 - cx0 - 20)) {
					ctx.drawText(textRenderer, line, cx0 + 10, y[0], 0xFF6D6F78, false);
					y[0] += LINE;
				}
				y[0] += 4;
				endCard(ctx, cx0, cx1, c, y);
			}
			default -> {
				int c = beginCard(y);
				if (store.me != null) {
					drawAvatar(ctx, store.me.avatarUrl(), cx0 + 10, y[0], 24, RemoteImages.guiScale(), 0xFF4E5058);
					ctx.drawText(textRenderer, textRenderer.trimToWidth(store.me.name(), cx1 - cx0 - 50), cx0 + 40, y[0] + 3, WHITE, false);
					ctx.drawText(textRenderer, "@" + store.me.username, cx0 + 40, y[0] + 14, MUTED, false);
					y[0] += 32;
				}
				divider(ctx, cx0, cx1, y);
				rowLabel(ctx, cx0, cx1, y, "Log out", "Forgets the saved token on this PC");
				pillButton(ctx, mx, my, cx0 + 10, y[0], "Log out", 0xFFDA373C, () -> {
					TokenStore.delete();
					discord.logout();
					open = null;
					guild = null;
					pane = Pane.CHAT;
					navGuildId = navOpenId = navLastDmId = null;
					updateFocus();
				});
				y[0] += 20;
				endCard(ctx, cx0, cx1, c, y);
			}
		}
		ctx.disableScissor();
		settingsContentH = y[0] - start + 14;
		paneScroll = Math.max(0, Math.min(paneScroll, Math.max(0, settingsContentH - view)));
		scrollbar(ctx, mx, my, x1, top, bottom, settingsContentH, paneRef, false);
	}

	private final ScrollRef paneRef = new ScrollRef() {
		public double get() {
			return paneScroll;
		}

		public void set(double v) {
			paneScroll = v;
		}
	};

	// Card pieces: rows go between beginCard and endCard, which frames them.
	private int beginCard(int[] y) {
		y[0] += 6;
		return y[0] - 6;
	}

	private void endCard(DrawContext ctx, int x0, int x1, int cardTop, int[] y) {
		// Drawn after the rows: a faint frame (the rows' text stays readable on top of the window's glass).
		Glass.edge(ctx, x0, cardTop, x1, y[0] + 2, DIVIDER);
		ctx.fill(x0 + 1, cardTop + 1, x1 - 1, cardTop + 2, 0x10FFFFFF);
		y[0] += 12;
	}

	private void divider(DrawContext ctx, int x0, int x1, int[] y) {
		ctx.fill(x0 + 8, y[0] - 2, x1 - 8, y[0] - 1, DIVIDER);
		y[0] += 4;
	}

	private void rowLabel(DrawContext ctx, int x0, int x1, int[] y, String label, String note) {
		ctx.drawText(textRenderer, textRenderer.trimToWidth(label, x1 - x0 - 20), x0 + 10, y[0], WHITE, false);
		if (note != null)
			ctx.drawText(textRenderer, textRenderer.trimToWidth(note, x1 - x0 - 20), x0 + 10, y[0] + 10, 0xFF80848E, false);
		y[0] += note != null ? 24 : 14;
	}

	/** Label + grey note on the left, a round on / off switch on the right. The whole row is clickable. */
	private void switchRow(DrawContext ctx, int mx, int my, int x0, int x1, int[] y, int top, int bottom, String label, String note, boolean on, Runnable flip) {
		int ry = y[0] - 3, rh = 26;
		boolean over = mx >= x0 + 2 && mx < x1 - 2 && my >= ry && my < ry + rh && my >= top && my < bottom;
		if (over)
			Glass.panel(ctx, x0 + 2, ry, x1 - 2, ry + rh, HOVER);
		int sw = 24, sx = x1 - 10 - sw, sy = y[0] + 4;
		ctx.drawText(textRenderer, textRenderer.trimToWidth(label, sx - x0 - 16), x0 + 10, y[0], WHITE, false);
		ctx.drawText(textRenderer, textRenderer.trimToWidth(note, sx - x0 - 16), x0 + 10, y[0] + 10, 0xFF80848E, false);
		Glass.panel(ctx, sx, sy, sx + sw, sy + 12, on ? BLURPLE : 0xFF4E5058);
		Glass.panel(ctx, on ? sx + sw - 10 : sx + 2, sy + 2, on ? sx + sw - 2 : sx + 10, sy + 10, WHITE);
		if (over)
			buttons.add(new Btn(x0 + 2, ry, x1 - 2, ry + rh, () -> {
				flip.run();
				Config.get().save();
			}));
		y[0] += rh + 2;
	}

	/** Label, then a bar you can click or drag (0..1), with the percentage on the right. */
	private void sliderRow(DrawContext ctx, int mx, int my, int x0, int x1, int[] y, int top, int bottom, String label, double value, java.util.function.DoubleConsumer set) {
		String pct = Math.round(value * 100) + "%";
		ctx.drawText(textRenderer, label, x0 + 10, y[0], WHITE, false);
		ctx.drawText(textRenderer, pct, x1 - 10 - textRenderer.getWidth(pct), y[0], MUTED, false);
		int tx0 = x0 + 10, tx1 = x1 - 10, ty = y[0] + 16;
		ctx.fill(tx0, ty, tx1, ty + 3, 0xFF4E5058);
		int kx = tx0 + (int) Math.round((tx1 - tx0) * Math.max(0, Math.min(1, value)));
		ctx.fill(tx0, ty, kx, ty + 3, BLURPLE);
		boolean over = mx >= tx0 - 4 && mx < tx1 + 4 && my >= ty - 6 && my < ty + 9 && my >= top && my < bottom;
		Glass.panel(ctx, kx - 3, ty - 4, kx + 3, ty + 7, over || drag == Drag.SLIDER ? WHITE : 0xFFDBDEE1);
		if (over) {
			int fmx = mx;
			buttons.add(new Btn(tx0 - 4, ty - 6, tx1 + 4, ty + 9, () -> {
				sliderX0 = tx0;
				sliderW = Math.max(1, tx1 - tx0);
				sliderChime = label.equals("Volume");
				sliderSet = v -> {
					set.accept(v);
					Config.get().save();
				};
				drag = Drag.SLIDER;
				sliderSet.accept(Math.max(0, Math.min(1, (fmx - sliderX0) / (double) sliderW)));
			}));
		}
		y[0] += 28;
	}

	/** Joined buttons, one chosen (like a tab bar). */
	private void segmented(DrawContext ctx, int mx, int my, int x, int y, String[] labels, int chosen, java.util.function.IntConsumer pick) {
		int total = 0;
		for (String l : labels)
			total += textRenderer.getWidth(l) + 12;
		Glass.panel(ctx, x, y, x + total, y + 14, 0x40000000);
		int bx = x;
		for (int i = 0; i < labels.length; i++) {
			int w = textRenderer.getWidth(labels[i]) + 12, idx = i;
			boolean over = mx >= bx && mx < bx + w && my >= y && my < y + 14;
			if (i == chosen)
				Glass.panel(ctx, bx + 1, y + 1, bx + w - 1, y + 13, BLURPLE);
			else if (over)
				Glass.panel(ctx, bx + 1, y + 1, bx + w - 1, y + 13, HOVER);
			ctx.drawText(textRenderer, labels[i], bx + 6, y + 3, i == chosen || over ? WHITE : TEXT, false);
			buttons.add(new Btn(bx, y, bx + w, y + 14, () -> pick.accept(idx)));
			bx += w;
		}
	}

	/** Filled rounded button; returns its right edge. */
	private int pillButton(DrawContext ctx, int mx, int my, int x, int y, String label, int color, Runnable action) {
		int w = textRenderer.getWidth(label) + 14;
		boolean over = mx >= x && mx < x + w && my >= y && my < y + 14;
		Glass.panel(ctx, x, y, x + w, y + 14, over ? (color & 0xFFFFFF) | 0xC0000000 : color);
		if (over)
			ctx.fillGradient(x + 1, y + 1, x + w - 1, y + 7, 0x20FFFFFF, 0x00FFFFFF);
		ctx.drawText(textRenderer, label, x + 7, y + 3, WHITE, false);
		buttons.add(new Btn(x, y, x + w, y + 14, action));
		return x + w;
	}

	// ---------------------------------------------------------------- server column (far left)

	/** One entry of the server column: a server, or a Discord folder of servers. */
	private record RailEntry(DGuild guild, Store.Folder folder, List<DGuild> inFolder) {
	}

	/** Open server folders (kept while the game runs). */
	private static final Set<String> OPEN_FOLDERS = new HashSet<>();

	/** Your servers in Discord's own order and folders; pinned ones first. New servers not in your settings go on top. */
	private List<RailEntry> railEntries() {
		List<String> pins = Config.get().pinnedGuilds;
		List<RailEntry> out = new ArrayList<>();
		for (String id : pins) {
			DGuild g = store.guilds.get(id);
			if (g != null)
				out.add(new RailEntry(g, null, null));
		}
		Set<String> placed = new HashSet<>(pins);
		List<RailEntry> ordered = new ArrayList<>();
		for (Store.Folder f : store.folders) {
			List<DGuild> gs = new ArrayList<>();
			for (String id : f.guildIds()) {
				DGuild g = store.guilds.get(id);
				if (g != null && placed.add(id))
					gs.add(g);
			}
			if (gs.isEmpty())
				continue;
			if (f.id() == null)
				for (DGuild g : gs)
					ordered.add(new RailEntry(g, null, null));
			else
				ordered.add(new RailEntry(null, f, gs));
		}
		for (DGuild g : store.guilds.values())
			if (placed.add(g.id))
				out.add(new RailEntry(g, null, null));
		out.addAll(ordered);
		return out;
	}

	private void togglePin(DGuild g) {
		Config cfg = Config.get();
		if (!cfg.pinnedGuilds.remove(g.id))
			cfg.pinnedGuilds.add(g.id);
		cfg.save();
	}

	private final ScrollRef railRef = new ScrollRef() {
		public double get() {
			return railScroll;
		}

		public void set(double v) {
			railScroll = v;
		}
	};

	private void renderRail(DrawContext ctx, int mouseX, int mouseY, int x0, int y0, int y1) {
		int y = y0 + 4;
		int dmCount = store.incomingRequests();
		boolean dmUnread = dmCount > 0;
		for (DChannel c : store.channels.values())
			if (c.hasUnread() && !isViewing(c)) {
				dmUnread = true;
				dmCount += Math.max(1, c.unread);
			}
		railItem(ctx, mouseX, mouseY, x0, y, y0, y1, guild == null && (chatShown() || pane == Pane.FRIENDS), dmUnread, null, "DM", BLURPLE,
				"Direct messages & friends", dmCount, this::selectHome, null);
		y += 24;
		int mentionTotal = 0;
		for (DGuild g : store.guilds.values())
			if (!g.muted)
				mentionTotal += g.mentionCount();
		railItem(ctx, mouseX, mouseY, x0, y, y0, y1, pane == Pane.MENTIONS, false, null, "@", 0xFF313338, "Mentions", mentionTotal, this::toggleMentions, null);
		y += 24;
		railItem(ctx, mouseX, mouseY, x0, y, y0, y1, searchOpen, false, null, "⌕", 0xFF313338, "Find a server", 0, this::openSearch, null);
		y += 24;
		ctx.fill(x0 + 8, y, x0 + RAIL - 8, y + 1, 0xFF3F4147);
		int top = y + 3;
		List<RailEntry> entries = railEntries();
		int pinned = 0;
		for (RailEntry e : entries)
			if (e.guild() != null && Config.get().pinnedGuilds.contains(e.guild().id))
				pinned++;
		// Heights: 24 per row (an open folder adds one row per server).
		int total = 4 + (pinned > 0 ? 6 : 0);
		for (RailEntry e : entries)
			total += e.folder() != null && OPEN_FOLDERS.contains(e.folder().id()) ? 24 * (1 + e.inFolder().size()) : 24;
		railScroll = Math.max(0, Math.min(railScroll, Math.max(0, total - (y1 - top))));
		ctx.enableScissor(x0, top, x0 + RAIL, y1);
		int gy = top + 2 - (int) railScroll, i = 0;
		for (RailEntry e : entries) {
			if (i++ == pinned && pinned > 0) { // line under the pinned servers
				ctx.fill(x0 + 8, gy + 1, x0 + RAIL - 8, gy + 2, 0xFF3F4147);
				gy += 6;
			}
			if (e.guild() != null) {
				gy = railGuild(ctx, mouseX, mouseY, x0, gy, top, y1, e.guild());
				continue;
			}
			Store.Folder f = e.folder();
			boolean openF = OPEN_FOLDERS.contains(f.id());
			int color = f.color() != 0 ? 0xFF000000 | f.color() : BLURPLE;
			int mentions = 0;
			boolean unread = false;
			StringBuilder names = new StringBuilder();
			for (DGuild g : e.inFolder()) {
				mentions += g.muted ? 0 : g.mentionCount();
				unread |= g.hasUnread();
				if (names.length() < 60)
					names.append(names.length() == 0 ? "" : ", ").append(g.name);
			}
			String tip = f.name() != null && !f.name().isBlank() ? f.name() : names.toString();
			if (openF) {
				int h = 24 * (1 + e.inFolder().size());
				Glass.panel(ctx, x0 + 2, gy - 2, x0 + RAIL - 2, gy + h - 2, (color & 0xFFFFFF) | 0x30000000);
			}
			int fy = gy;
			if (gy + 24 >= top && gy <= y1) {
				if (openF) {
					ctx.fill(x0 + 4, fy, x0 + 24, fy + 20, (color & 0xFFFFFF) | 0x60000000);
					center(ctx, "▾", x0 + 14, fy + 6, WHITE);
				} else {
					ctx.fill(x0 + 4, fy, x0 + 24, fy + 20, (color & 0xFFFFFF) | 0x50000000);
					int k = 0;
					for (DGuild g : e.inFolder()) { // 2x2 little icons
						if (k == 4)
							break;
						int mx0 = x0 + 5 + (k % 2) * 9, my0 = fy + 1 + (k / 2) * 9;
						RemoteImages.Loaded tex = g.iconUrl() == null ? null : RemoteImages.get(g.iconUrl(), 8 * RemoteImages.guiScale(), 8 * RemoteImages.guiScale());
						if (tex != null)
							ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex.id(), mx0, my0, 0f, 0f, 8, 8, tex.width(), tex.height(), tex.width(), tex.height());
						else
							ctx.fill(mx0, my0, mx0 + 8, my0 + 8, 0xFF4E5058);
						k++;
					}
					if (unread)
						ctx.fill(x0, fy + 7, x0 + 2, fy + 13, WHITE);
					if (mentions > 0)
						badge(ctx, x0 + 25, fy + 21, mentions);
				}
				boolean over = mouseX >= x0 && mouseX < x0 + RAIL && mouseY >= fy && mouseY < fy + 22 && mouseY >= top && mouseY < y1;
				if (over) {
					railTip = tip;
					railTipY = fy + 6;
					String fid = f.id();
					buttons.add(new Btn(x0, Math.max(fy, top), x0 + RAIL, Math.min(fy + 22, y1), () -> {
						if (!OPEN_FOLDERS.remove(fid))
							OPEN_FOLDERS.add(fid);
					}));
				}
			}
			gy += 24;
			if (openF)
				for (DGuild g : e.inFolder())
					gy = railGuild(ctx, mouseX, mouseY, x0, gy, top, y1, g);
		}
		ctx.disableScissor();
		scrollbar(ctx, mouseX, mouseY, x0 + RAIL, top, y1, total, railRef, false);
	}

	/** One server button in the column; returns the next row's y. Right click pins / unpins it. */
	private int railGuild(DrawContext ctx, int mouseX, int mouseY, int x0, int gy, int top, int y1, DGuild g) {
		if (gy + 24 >= top && gy <= y1) {
			int mentions = g.muted ? 0 : g.mentionCount();
			boolean pin = Config.get().pinnedGuilds.contains(g.id);
			railItem(ctx, mouseX, mouseY, x0, gy, top, y1, guild == g && chatShown(), g.hasUnread(), g.iconUrl(), g.initials(),
					0xFF313338, g.name + (pin ? "  (pinned)" : "") + "  - right click for options", mentions, () -> selectGuild(g),
					() -> openGuildMenu(g, mouseX, mouseY));
		}
		return gy + 24;
	}

	/** One round-ish button in the server column, with Discord's white pill (selected / unread) and red count. */
	private void railItem(DrawContext ctx, int mx, int my, int x0, int y, int clipTop, int clipBottom, boolean selected,
						  boolean unread, String iconUrl, String label, int bg, String tip, int badge, Runnable action, Runnable right) {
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
			buttons.add(new Btn(x0, Math.max(y, clipTop), x0 + RAIL, Math.min(y + 22, clipBottom), action, right));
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
		if (railTip == null || railTip.isEmpty() || railTipY < 0)
			return;
		int x = railX1() + 4, w = textRenderer.getWidth(railTip) + 8;
		Glass.panel(ctx, x, railTipY - 3, x + w, railTipY + 10, POPUP);
		Glass.edge(ctx, x, railTipY - 3, x + w, railTipY + 10, BORDER);
		ctx.drawText(textRenderer, railTip, x + 4, railTipY, WHITE, false);
	}

	// ---------------------------------------------------------------- server menu (right click a server)

	private DGuild guildMenu;
	private int guildMenuX, guildMenuY;
	private boolean leaveArmed;
	private String guildMenuMsg;

	private void openGuildMenu(DGuild g, int x, int y) {
		guildMenu = g;
		guildMenuX = x;
		guildMenuY = y;
		leaveArmed = false;
		guildMenuMsg = null;
		messageMenu = null;
		profileUser = null;
	}

	/** Server info (members, owner, age, your roles) and actions: read, mute, pin, copy id, leave. */
	private void renderGuildMenu(DrawContext ctx, int mx, int my) {
		DGuild g = guildMenu;
		if (!store.guilds.containsKey(g.id)) { // you left it
			guildMenu = null;
			return;
		}
		int w = 210, tw = w - 16;
		List<String> info = new ArrayList<>();
		if (g.memberCount > 0)
			info.add(g.memberCount + " members" + (g.onlineCount > 0 ? ", " + g.onlineCount + " online" : ""));
		DUser owner = g.ownerId == null ? null : store.users.get(g.ownerId);
		if (owner != null && owner.username != null)
			info.add("Owner: " + g.nameOf(owner));
		long created = (Json.snowflake(g.id) >> 22) + 1420070400000L;
		info.add("Created " + DAY.format(java.time.Instant.ofEpochMilli(created).atZone(ZoneId.systemDefault())));
		int text = 0, voice = 0;
		for (DChannel c : g.channels)
			if (!c.isCategory() && g.canView(c)) {
				if (c.isVoice())
					voice++;
				else
					text++;
			}
		info.add(text + " text and " + voice + " voice channels you can see");
		if (g.me != null) {
			if (g.me.nick != null && !g.me.nick.isEmpty())
				info.add("Your nickname: " + g.me.nick);
			List<String> roles = g.roleNames(g.me);
			if (!roles.isEmpty())
				info.add("Your roles: " + String.join(", ", roles));
		}
		if (g.muted)
			info.add("Muted");
		List<OrderedText> lines = new ArrayList<>();
		for (String s : info)
			lines.addAll(textRenderer.wrapLines(Text.literal(s), tw));
		if (lines.size() > 9)
			lines = lines.subList(0, 9);

		boolean pinned = Config.get().pinnedGuilds.contains(g.id);
		boolean isOwner = store.me != null && store.me.id.equals(g.ownerId);
		List<String> labels = new ArrayList<>(List.of("Mark As Read", g.muted ? "Unmute Server" : "Mute Server",
				pinned ? "Unpin From Top" : "Pin To Top", "Copy Server ID"));
		if (!isOwner)
			labels.add(leaveArmed ? "Click again to leave" : "Leave Server");
		int rowH = 14;
		int h = 34 + lines.size() * LINE + 6 + labels.size() * rowH + 6 + (guildMenuMsg != null ? LINE : 0);
		int x = Math.max(4, Math.min(guildMenuX + 4, width - w - 4)), y = Math.max(4, Math.min(guildMenuY - 8, height - h - 4));
		buttons.add(new Btn(0, 0, width, height, () -> guildMenu = null));
		buttons.add(new Btn(x, y, x + w, y + h, () -> {
		}));
		Glass.panel(ctx, x, y, x + w, y + h, POPUP);
		Glass.edge(ctx, x, y, x + w, y + h, BORDER);
		int scale = RemoteImages.guiScale();
		RemoteImages.Loaded tex = g.iconUrl() == null ? null : RemoteImages.get(g.iconUrl(), 24 * scale, 24 * scale);
		if (tex != null)
			ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex.id(), x + 8, y + 6, 0f, 0f, 24, 24, tex.width(), tex.height(), tex.width(), tex.height());
		else {
			ctx.fill(x + 8, y + 6, x + 32, y + 30, BLURPLE);
			center(ctx, g.initials(), x + 20, y + 14, WHITE);
		}
		ctx.drawText(textRenderer, textRenderer.trimToWidth(g.name, w - 48), x + 38, y + 9, WHITE, false);
		ctx.drawText(textRenderer, pinned ? "Pinned" : "Server", x + 38, y + 20, MUTED, false);
		int ty = y + 34;
		for (OrderedText l : lines) {
			ctx.drawText(textRenderer, l, x + 8, ty, TEXT, false);
			ty += LINE;
		}
		ty += 3;
		ctx.fill(x + 6, ty, x + w - 6, ty + 1, DIVIDER);
		ty += 3;
		for (int i = 0; i < labels.size(); i++) {
			String label = labels.get(i);
			boolean leave = label.startsWith("Leave") || label.startsWith("Click again");
			boolean over = mx >= x && mx < x + w && my >= ty && my < ty + rowH;
			if (over)
				Glass.panel(ctx, x + 3, ty, x + w - 3, ty + rowH, leave ? 0xFFDA373C : BLURPLE);
			ctx.drawText(textRenderer, label, x + 10, ty + 3, over ? WHITE : leave ? RED : TEXT, false);
			int idx = i;
			buttons.add(new Btn(x, ty, x + w, ty + rowH, () -> guildAction(g, idx, isOwner)));
			ty += rowH;
		}
		if (guildMenuMsg != null)
			ctx.drawText(textRenderer, textRenderer.trimToWidth(guildMenuMsg, tw), x + 8, ty + 3, RED, false);
	}

	private void guildAction(DGuild g, int idx, boolean isOwner) {
		switch (idx) {
			case 0 -> {
				discord.markGuildRead(g);
				guildMenu = null;
			}
			case 1 -> discord.setGuildMuted(g, !g.muted, err -> guildMenuMsg = err);
			case 2 -> togglePin(g);
			case 3 -> {
				client.keyboard.setClipboard(g.id);
				guildMenu = null;
			}
			case 4 -> {
				if (isOwner)
					return;
				if (!leaveArmed) {
					leaveArmed = true;
					return;
				}
				discord.leaveGuild(g, err -> {
					if (err != null) {
						guildMenuMsg = "Couldn't leave: " + err;
						return;
					}
					Config cfg = Config.get();
					if (cfg.pinnedGuilds.remove(g.id))
						cfg.save();
					guildMenu = null;
					if (guild == g)
						selectHome();
				});
			}
			default -> {
			}
		}
	}

	// ---------------------------------------------------------------- server search

	private void openSearch() {
		searchOpen = !searchOpen;
		searchField.setText("");
		profileUser = null;
		messageMenu = null;
		updateFocus();
	}

	private List<DGuild> searchResults() {
		String q = searchField.getText().trim().toLowerCase(Locale.ROOT);
		List<DGuild> starts = new ArrayList<>(), contains = new ArrayList<>();
		for (RailEntry e : railEntries()) {
			List<DGuild> gs = e.guild() != null ? List.of(e.guild()) : e.inFolder();
			for (DGuild g : gs) {
				String n = g.name.toLowerCase(Locale.ROOT);
				if (q.isEmpty() || n.startsWith(q))
					starts.add(g);
				else if (n.contains(q))
					contains.add(g);
			}
		}
		starts.addAll(contains);
		return starts;
	}

	/** Search box next to the server column: type a name, click (or Enter) to go there, ★ to pin. */
	private void renderSearch(DrawContext ctx, int mx, int my) {
		int x = railX1() + 4, y = wy0 + 24, w = Math.min(220, wx1 - x - 8);
		List<DGuild> results = searchResults();
		int rows = Math.min(results.size(), Math.max(1, (wy1 - y - 40) / 18));
		int h = 26 + Math.max(1, rows) * 18 + 4;
		buttons.add(new Btn(0, 0, width, height, () -> {
			searchOpen = false;
			updateFocus();
		}));
		buttons.add(new Btn(x, y, x + w, y + h, () -> {
		}));
		Glass.panel(ctx, x, y, x + w, y + h, POPUP);
		Glass.edge(ctx, x, y, x + w, y + h, BORDER);
		Glass.panel(ctx, x + 6, y + 6, x + w - 6, y + 20, INPUT_BG);
		Glass.edge(ctx, x + 6, y + 6, x + w - 6, y + 20, 0x605865F2);
		searchField.setX(x + 10);
		searchField.setY(y + 9);
		searchField.setWidth(w - 20);
		if (results.isEmpty())
			ctx.drawText(textRenderer, "No server with that name", x + 8, y + 30, MUTED, false);
		int scale = RemoteImages.guiScale();
		for (int i = 0; i < rows; i++) {
			DGuild g = results.get(i);
			int ry = y + 26 + i * 18;
			boolean over = mx >= x && mx < x + w && my >= ry && my < ry + 18;
			if (over || i == 0 && !searchField.getText().isEmpty())
				ctx.fill(x + 3, ry, x + w - 3, ry + 18, over ? HOVER : SELECTED);
			RemoteImages.Loaded tex = g.iconUrl() == null ? null : RemoteImages.get(g.iconUrl(), 14 * scale, 14 * scale);
			if (tex != null)
				ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex.id(), x + 8, ry + 2, 0f, 0f, 14, 14, tex.width(), tex.height(), tex.width(), tex.height());
			else
				ctx.fill(x + 8, ry + 2, x + 22, ry + 16, 0xFF4E5058);
			ctx.drawText(textRenderer, textRenderer.trimToWidth(g.name, w - 46), x + 27, ry + 5, WHITE, false);
			boolean pin = Config.get().pinnedGuilds.contains(g.id);
			int sx = x + w - 16;
			boolean starOver = mx >= sx - 2 && mx < sx + 10 && my >= ry && my < ry + 18;
			ctx.drawText(textRenderer, pin ? "★" : "☆", sx, ry + 5, pin ? YELLOW : starOver ? WHITE : MUTED, false);
			if (over)
				buttons.add(new Btn(x, ry, x + w, ry + 18, () -> {
					searchOpen = false;
					selectGuild(g);
				}));
			if (starOver)
				buttons.add(new Btn(sx - 2, ry, sx + 10, ry + 18, () -> togglePin(g)));
		}
	}

	// ---------------------------------------------------------------- sidebar lists

	private final ScrollRef listRef = new ScrollRef() {
		public double get() {
			return listScroll;
		}

		public void set(double v) {
			listScroll = v;
		}
	};

	private void renderList(DrawContext ctx, int mouseX, int mouseY, int x0, int top, int x1, int bottom) {
		List<DChannel> list = store.sortedChannels();
		int total = (list.size() + 1) * ROW;
		listScroll = Math.max(0, Math.min(listScroll, Math.max(0, total - (bottom - top))));
		ctx.enableScissor(x0, top, x1, bottom);
		int scale = RemoteImages.guiScale();
		// "Friends" row first.
		{
			int y = top - (int) listScroll;
			boolean hover = mouseX >= x0 && mouseX < x1 && mouseY >= y && mouseY < y + ROW && mouseY >= top && mouseY < bottom;
			if (pane == Pane.FRIENDS) {
				Glass.panel(ctx, x0 + 3, y + 1, x1 - 3, y + ROW - 1, SELECTED);
				ctx.fill(x0 + 1, y + 6, x0 + 2, y + ROW - 6, WHITE);
			} else if (hover)
				Glass.panel(ctx, x0 + 3, y + 1, x1 - 3, y + ROW - 1, HOVER);
			ctx.fill(x0 + 7, y + 4, x0 + 23, y + 20, 0xFF4E5058);
			center(ctx, "☺", x0 + 15, y + 8, WHITE);
			ctx.drawText(textRenderer, "Friends", x0 + 28, y + 8, pane == Pane.FRIENDS ? WHITE : TEXT, false);
			int req = store.incomingRequests();
			if (req > 0)
				badge(ctx, x1 - 6, y + 16, req);
			if (hover)
				buttons.add(new Btn(x0, Math.max(y, top), x1, Math.min(y + ROW, bottom), () -> setPane(Pane.FRIENDS)));
		}
		for (int i = 0; i < list.size(); i++) {
			int y = top + (i + 1) * ROW - (int) listScroll;
			if (y + ROW < top || y > bottom)
				continue;
			DChannel c = list.get(i);
			boolean hover = mouseX >= x0 && mouseX < x1 && mouseY >= y && mouseY < y + ROW && mouseY >= top && mouseY < bottom;
			if (isViewing(c) && chatShown()) {
				Glass.panel(ctx, x0 + 3, y + 1, x1 - 3, y + ROW - 1, SELECTED);
				ctx.fill(x0 + 1, y + 6, x0 + 2, y + ROW - 6, WHITE);
			} else if (hover)
				Glass.panel(ctx, x0 + 3, y + 1, x1 - 3, y + ROW - 1, HOVER);
			drawAvatar(ctx, c.iconUrl(), x0 + 7, y + 4, 16, scale, c.isGroup() ? BLURPLE : 0xFF4E5058);
			if (!c.isGroup() && !c.recipients.isEmpty())
				statusDot(ctx, x0 + 18, y + 15, c.recipients.get(0).status);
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
			ctx.drawText(textRenderer, "No DMs yet", x0 + 8, top + ROW + 8, MUTED, false);
		scrollbar(ctx, mouseX, mouseY, x1, top, bottom, total, listRef, false);
	}

	/** Small online / idle / dnd dot (nothing if unknown or offline). */
	private void statusDot(DrawContext ctx, int x, int y, String status) {
		if (status == null || "offline".equals(status) || "invisible".equals(status))
			return;
		int c = switch (status) {
			case "online" -> GREEN;
			case "idle" -> YELLOW;
			case "dnd" -> RED;
			default -> 0xFF80848E;
		};
		ctx.fill(x - 1, y - 1, x + 6, y + 6, 0xFF1A1B1F);
		ctx.fill(x, y, x + 5, y + 5, c);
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
		int total = 6;
		for (DChannel c : rows)
			total += CH_ROW + (c.isVoice() ? g.inVoice(c, store.users).size() * 12 : 0);
		listScroll = Math.max(0, Math.min(listScroll, Math.max(0, total - (bottom - top))));
		ctx.enableScissor(x0, top, x1, bottom);
		int y = top + 3 - (int) listScroll, scale = RemoteImages.guiScale();
		for (DChannel c : rows) {
			List<DUser> voice = c.isVoice() ? g.inVoice(c, store.users) : List.of();
			int rowH = CH_ROW + voice.size() * 12;
			if (y + rowH < top || y > bottom) {
				y += rowH;
				continue;
			}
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
				y += rowH;
				continue;
			}
			boolean viewing = isViewing(c) && chatShown();
			boolean unread = !viewing && !c.muted && !c.isVoice() && c.hasUnread();
			if (viewing)
				Glass.panel(ctx, x0 + 3, y + 1, x1 - 3, y + CH_ROW - 1, SELECTED);
			else if (hover)
				Glass.panel(ctx, x0 + 3, y + 1, x1 - 3, y + CH_ROW - 1, HOVER);
			if (unread)
				ctx.fill(x0, y + 5, x0 + 2, y + 11, WHITE);
			int nameMax = x1 - x0 - 14 - (c.mentions > 0 ? 16 : 0);
			int color = viewing || unread ? WHITE : c.muted ? 0xFF5C5E66 : MUTED;
			String prefix = c.isVoice() ? "♪ " : c.type == 5 ? "» " : "# ";
			ctx.drawText(textRenderer, textRenderer.trimToWidth(prefix + c.title(), nameMax), x0 + 8, y + 4, color, false);
			if (c.mentions > 0 && !viewing)
				badge(ctx, x1 - 5, y + 13, c.mentions);
			if (hover)
				buttons.add(new Btn(x0, Math.max(y, top), x1, Math.min(y + CH_ROW, bottom), () -> openChat(c)));
			// People in this voice channel.
			int vy = y + CH_ROW;
			for (DUser u : voice) {
				drawAvatar(ctx, u.avatarUrl(), x0 + 16, vy + 1, 10, scale, 0xFF4E5058);
				ctx.drawText(textRenderer, textRenderer.trimToWidth(g.nameOf(u), x1 - x0 - 34), x0 + 30, vy + 2, MUTED, false);
				boolean over = mouseX >= x0 && mouseX < x1 && mouseY >= vy && mouseY < vy + 12 && mouseY >= top && mouseY < bottom;
				if (over) {
					int px = mouseX, py = mouseY;
					buttons.add(new Btn(x0, vy, x1, vy + 12, () -> showProfile(u, g, px, py)));
				}
				vy += 12;
			}
			y += rowH;
		}
		ctx.disableScissor();
		if (rows.isEmpty())
			ctx.drawText(textRenderer, "No channels you can see", x0 + 6, top + 8, MUTED, false);
		scrollbar(ctx, mouseX, mouseY, x1, top, bottom, total, listRef, false);
	}

	// ---------------------------------------------------------------- navigation

	private void openChat(DChannel c) {
		openChat(c, true);
	}

	/** @param load load the newest messages if they aren't yet (false when jumping to an older message). */
	private void openChat(DChannel c, boolean load) {
		if (c != open) {
			cancelEditReply();
			if (open != null) // keep what you were typing for when you come back
				DRAFTS.put(open.id, input.getText());
			input.setText(DRAFTS.getOrDefault(c.id, ""));
			lastTypedText = input.getText(); // a restored draft isn't "typing"
			chosenMentions.clear();
			// Where the red "NEW" line goes: after the last message you had read.
			newSinceId = c.hasUnread() ? c.lastReadId : null;
			newSinceChannel = c.id;
			convMenu = false;
			reactPopup = null;
		}
		open = c;
		pane = Pane.CHAT;
		profileUser = null;
		messageMenu = null;
		actionError = null;
		searchOpen = false;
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
			else
				discord.watchChannel(g, c); // so "... is typing" works here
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
		if (!c.historyLoaded && load)
			discord.loadHistory(c, false);
		discord.markRead(c);
		updateFocus();
	}

	/** Home button: back to your DMs, on the chat you had open there. */
	private void selectHome() {
		guild = null;
		pane = Pane.CHAT;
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
				if (!ch.isCategory() && !ch.isVoice()) {
					c = ch;
					break;
				}
		}
		if (c != null) {
			openChat(c);
			return;
		}
		guild = g;
		pane = Pane.CHAT;
		searchOpen = false;
		open = null;
		store.viewing = null;
		navGuildId = g.id;
		navOpenId = null;
		updateFocus();
	}

	private void toggleMentions() {
		setPane(pane == Pane.MENTIONS ? Pane.CHAT : Pane.MENTIONS);
	}

	/** Switches the right part between the chat, mentions, settings and friends. */
	private void setPane(Pane p) {
		pane = p;
		profileUser = null;
		messageMenu = null;
		mentionsScroll = paneScroll = 0;
		emojiPicker = shotPicker = false;
		reactTarget = null;
		reactChannel = null;
		convMenu = false;
		reactPopup = null;
		store.viewing = p == Pane.CHAT && open != null ? open.id : null;
		if (p == Pane.MENTIONS)
			discord.loadMentions(); // fresh list each time
		else if (p == Pane.CHAT && open != null)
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

	/** Opens the chat a mention is in and scrolls to the message. */
	private void jumpTo(DMessage m) {
		DChannel c = store.find(m.channelId);
		if (c != null)
			jumpToMessage(c, m.id);
	}

	// ---------------------------------------------------------------- messages

	private void renderMessages(DrawContext ctx, int mouseX, int mouseY, int x0, int top, int x1, int bottom) {
		DChannel c = open;
		boolean compact = Config.get().compactChat;
		int textX = x0 + (compact ? 10 : 30), textW = x1 - textX - 10;
		if (!c.historyLoaded) {
			center(ctx, "Loading messages...", (x0 + x1) / 2, (top + bottom) / 2, MUTED);
			return;
		}
		if (c.historyError != null && c.messages.isEmpty()) {
			center(ctx, c.historyError, (x0 + x1) / 2, (top + bottom) / 2, MUTED);
			return;
		}
		DGuild g = guildOf(c);
		// "You're viewing older messages" bar at the bottom after a jump.
		if (c.detached) {
			int by = bottom - 14;
			Glass.panel(ctx, x0 + 6, by, x1 - 10, bottom - 1, 0xC0000000 | (BLURPLE & 0xFFFFFF));
			ctx.drawText(textRenderer, "You're viewing older messages", x0 + 12, by + 3, WHITE, false);
			String jp = "Jump to present";
			int jx = x1 - 14 - textRenderer.getWidth(jp) - 6;
			smallButton(ctx, jx, by + 1, jp, mouseX, mouseY, () -> {
				chatScroll = 0;
				discord.loadHistory(c, false);
			});
			bottom = by - 2;
		}
		// Heights, newest at the bottom. Extra rows: date lines, the red "NEW" line, reactions.
		List<DMessage> msgs = c.messages;
		int n = msgs.size();
		int[] heights = new int[n];
		boolean[] header = new boolean[n], dateLine = new boolean[n], newLine = new boolean[n];
		int newAt = -1;
		if (newSinceId != null && c.id.equals(newSinceChannel)) {
			long since = Json.snowflake(newSinceId);
			for (int i = 0; i < n; i++) {
				DMessage m = msgs.get(i);
				if (m.id != null && Json.snowflake(m.id) > since && !mine(m)) {
					newAt = i;
					break;
				}
			}
		}
		int total = 6;
		for (int i = 0; i < n; i++) {
			DMessage m = msgs.get(i);
			dateLine[i] = m.time != null && (i == 0 || msgs.get(i - 1).time == null
					|| !day(msgs.get(i - 1)).equals(day(m)));
			newLine[i] = i == newAt;
			header[i] = i == 0 || dateLine[i] || newLine[i] || startsGroup(msgs.get(i - 1), m);
			int h = layout(m, textW).height();
			if (header[i])
				h += (compact ? LINE + 2 : LINE + 6) + (m.replyText != null ? LINE : 0);
			else
				h += 1;
			if (dateLine[i])
				h += 16;
			if (newLine[i] && !dateLine[i])
				h += 8;
			heights[i] = h;
			total += h;
		}
		chatContentHeight = total;
		int view = bottom - top;
		// Jump target: put it in the middle.
		if (scrollTarget != null) {
			for (int i = 0; i < n; i++)
				if (scrollTarget.equals(msgs.get(i).id)) {
					int below = 4;
					for (int k = i + 1; k < n; k++)
						below += heights[k];
					chatScroll = below + heights[i] / 2.0 - view / 2.0;
					break;
				}
			scrollTarget = null;
		}
		chatScroll = Math.max(0, Math.min(chatScroll, Math.max(0, total - view)));
		// Near the top: load older messages.
		if (total - view - chatScroll < 30 && !c.noMoreHistory && !c.loadingHistory && n >= 50)
			discord.loadHistory(c, true);

		ctx.enableScissor(x0, top, x1, bottom);
		int y = bottom - 4 + (int) chatScroll;
		int scale = RemoteImages.guiScale();
		boolean flash = highlightId != null && System.currentTimeMillis() < highlightUntil;
		for (int i = n - 1; i >= 0; i--) {
			y -= heights[i];
			if (y > bottom || y + heights[i] < top)
				continue;
			DMessage m = msgs.get(i);
			int ty = y;
			if (dateLine[i]) { // ---- 7 December 2026 ----
				String d = DATE_LINE.format(m.time.atZoneSameInstant(ZoneId.systemDefault()));
				int dw = textRenderer.getWidth(d), cx = (x0 + x1) / 2;
				int lineColor = newLine[i] ? RED : DIVIDER;
				ctx.fill(x0 + 10, ty + 8, cx - dw / 2 - 6, ty + 9, lineColor);
				ctx.fill(cx + dw / 2 + 6, ty + 8, x1 - 30, ty + 9, lineColor);
				ctx.drawText(textRenderer, d, cx - dw / 2, ty + 4, 0xFF80848E, false);
				if (newLine[i])
					newTag(ctx, x1 - 30, ty + 4);
				ty += 16;
			} else if (newLine[i]) { // red line before the first unread message
				ctx.fill(x0 + 10, ty + 4, x1 - 30, ty + 5, RED);
				newTag(ctx, x1 - 30, ty);
				ty += 8;
			}
			int rowTop = ty, rowH = heights[i] - (ty - y);
			// Hover: highlight + "..." button; right click anywhere on it opens the same menu.
			boolean rowOver = mouseX >= x0 && mouseX < x1 - 8 && mouseY >= rowTop && mouseY < rowTop + rowH && mouseY >= top && mouseY < bottom;
			boolean menuHere = messageMenu != null && messageMenu.m() == m;
			if (flash && m.id != null && m.id.equals(highlightId))
				ctx.fill(x0 + 2, rowTop, x1 - 8, rowTop + rowH, 0x40000000 | (YELLOW & 0xFFFFFF));
			if ((rowOver || menuHere || m == editing || m == replyingTo) && !m.pending) {
				ctx.fill(x0 + 2, rowTop, x1 - 8, rowTop + rowH, m == editing || m == replyingTo ? 0x28000000 | (BLURPLE & 0xFFFFFF) : 0x10FFFFFF);
				int mx1 = mouseX, my1 = mouseY;
				buttons.add(new Btn(x0 + 2, Math.max(rowTop, top), x1 - 8, Math.min(rowTop + rowH, bottom), null, () -> openMenu(m, c, mx1, my1)));
				if (rowOver) {
					int bx = x1 - 24, by = Math.max(top + 1, rowTop + 1);
					boolean bo = mouseX >= bx && mouseX < bx + 14 && mouseY >= by && mouseY < by + 10;
					Glass.panel(ctx, bx, by, bx + 14, by + 10, bo ? 0x60FFFFFF : 0x30FFFFFF);
					center(ctx, "...", bx + 7, by + 1, WHITE);
					buttons.add(new Btn(bx, by, bx + 14, by + 10, () -> openMenu(m, c, bx, by + 10)));
					// Time on the left of follow-up messages (like Discord).
					if (!header[i] && !compact && m.time != null)
						ctx.drawText(textRenderer, HM.format(m.time.atZoneSameInstant(ZoneId.systemDefault())), x0 + 3, rowTop + 1, 0xFF6D6F78, false);
				}
			}
			if (header[i] && m.replyText != null) { // "| @name their message" - click to jump to it
				ty += 4;
				int lx = compact ? textX - 6 : x0 + 15;
				ctx.fill(lx, ty + 4, lx + 1, ty + 10, 0xFF4E5058);
				ctx.fill(lx, ty + 4, textX - 4, ty + 5, 0xFF4E5058);
				String who = m.replyAuthor == null ? "" : "@" + (g != null ? g.nameOf(m.replyAuthor) : m.replyAuthor.name()) + " ";
				int rx = textX + textRenderer.getWidth(who);
				String preview = textRenderer.trimToWidth(m.replyText, Math.max(10, x1 - 30 - rx));
				boolean replyOver = m.replyId != null && mouseX >= textX && mouseX < rx + textRenderer.getWidth(preview)
						&& mouseY >= ty - 1 && mouseY < ty + 9 && mouseY >= top && mouseY < bottom;
				ctx.drawText(textRenderer, who, textX, ty, replyOver ? WHITE : 0xFFB5BAC1, false);
				ctx.drawText(textRenderer, preview, rx, ty, replyOver ? TEXT : 0xFF80848E, false);
				if (replyOver) {
					String rid = m.replyId;
					buttons.add(new Btn(textX, ty - 1, rx + textRenderer.getWidth(preview), ty + 9, () -> jumpToMessage(c, rid)));
				}
				ty += LINE - 4;
			}
			if (header[i]) {
				ty += compact ? 2 : 5;
				if (!compact)
					drawAvatar(ctx, m.author == null ? null : m.author.avatarUrl(), x0 + 8, ty, 16, scale, 0xFF4E5058);
				String name = g != null ? g.nameOf(m.author) : m.author == null ? "Unknown" : m.author.name();
				int nameColor = g != null && g.colorOf(m.author) != 0 ? g.colorOf(m.author) : WHITE;
				ctx.drawText(textRenderer, name, textX, ty, nameColor, false);
				ctx.drawText(textRenderer, time(m), textX + textRenderer.getWidth(name) + 6, ty, 0xFF80848E, false);
				if (m.pinned)
					ctx.drawText(textRenderer, "📌", textX + textRenderer.getWidth(name) + 10 + textRenderer.getWidth(time(m)), ty, MUTED, false);
				// Avatar and name open their profile.
				if (m.author != null && mouseY >= top && mouseY < bottom) {
					DUser who = m.author;
					int px = mouseX, py = mouseY, nx1 = textX + textRenderer.getWidth(name);
					if (!compact && mouseX >= x0 + 8 && mouseX < x0 + 24 && mouseY >= ty && mouseY < ty + 16)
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
		scrollbar(ctx, mouseX, mouseY, x1, top, bottom, total, chatRef, true);
	}

	private void newTag(DrawContext ctx, int x1, int y) {
		int w = textRenderer.getWidth("NEW") + 4;
		Glass.panel(ctx, x1 - w, y, x1, y + 9, RED);
		ctx.drawText(textRenderer, "NEW", x1 - w + 2, y + 1, WHITE, false);
	}

	private static final DateTimeFormatter DATE_LINE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

	private static LocalDate day(DMessage m) {
		return m.time.atZoneSameInstant(ZoneId.systemDefault()).toLocalDate();
	}

	// Jumping to a message (reply previews, search, pins)
	private String scrollTarget, highlightId;
	private long highlightUntil;
	/** "NEW" line: messages after this id were unread when you opened the chat. */
	private String newSinceId, newSinceChannel;

	/** Scrolls to a message, loading the part of the chat around it if needed, and flashes it. */
	private void jumpToMessage(DChannel c, String id) {
		if (c == null || id == null)
			return;
		if (c != open || !chatShown())
			openChat(c, false);
		highlightId = id;
		highlightUntil = System.currentTimeMillis() + 2500;
		if (c.historyLoaded && c.byId(id) != null) {
			scrollTarget = id;
			return;
		}
		discord.loadAround(c, id, ok -> {
			if (ok) {
				scrollTarget = id;
				highlightUntil = System.currentTimeMillis() + 2500;
			} else {
				actionError = "Couldn't load that message";
				if (!c.historyLoaded)
					discord.loadHistory(c, false);
			}
		});
	}

	private final ScrollRef chatRef = new ScrollRef() {
		public double get() {
			return chatScroll;
		}

		public void set(double v) {
			chatScroll = v;
		}
	};

	/** Text (with emojis and links), pictures, files, link previews and reactions of a message, from (textX, ty). */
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
				} else if (s.url() != null) { // clickable link
					int lx = textX + s.x(), lw = textRenderer.getWidth(s.text().stripTrailing());
					boolean over = mouseX >= lx && mouseX < lx + lw && mouseY >= ty - 1 && mouseY < ty + 9 && mouseY >= top && mouseY < bottom;
					ctx.drawText(textRenderer, s.text(), lx, ty, LINK, false);
					if (over) {
						ctx.fill(lx, ty + 8, lx + lw, ty + 9, LINK);
						String url = s.url();
						buttons.add(new Btn(lx, ty - 1, lx + lw, ty + 9, () -> openLink(url)));
					}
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
		// Files: name, type and size; click to save to Downloads.
		for (DMessage.File f : m.files) {
			String label = "📎 " + f.filename() + "  " + fileInfo(f);
			String shown = textRenderer.trimToWidth(label, textW);
			int fw = textRenderer.getWidth(shown);
			boolean over = mouseX >= textX && mouseX < textX + fw && mouseY >= ty - 1 && mouseY < ty + 9 && mouseY >= top && mouseY < bottom;
			ctx.drawText(textRenderer, shown, textX, ty, LINK, false);
			if (over) {
				ctx.fill(textX, ty + 8, textX + fw, ty + 9, LINK);
				buttons.add(new Btn(textX, ty - 1, textX + fw, ty + 9, () -> downloadFile(f)));
			}
			ty += LINE;
		}
		// Link previews: provider, title (clickable), short description, with a bar on the left.
		if (!l.embedLines().isEmpty()) {
			ty += 2;
			int ey0 = ty;
			for (EmbedLine el : l.embedLines()) {
				if (el.url() != null) {
					int lw = textRenderer.getWidth(el.text());
					boolean over = mouseX >= textX + 6 && mouseX < textX + 6 + lw && mouseY >= ty - 1 && mouseY < ty + 9 && mouseY >= top && mouseY < bottom;
					ctx.drawText(textRenderer, el.text(), textX + 6, ty, LINK, false);
					if (over) {
						ctx.fill(textX + 6, ty + 8, textX + 6 + lw, ty + 9, LINK);
						String url = el.url();
						buttons.add(new Btn(textX + 6, ty - 1, textX + 6 + lw, ty + 9, () -> openLink(url)));
					}
				} else {
					ctx.drawText(textRenderer, el.text(), textX + 6, ty, el.color(), false);
				}
				ty += LINE;
			}
			ctx.fill(textX, ey0 - 1, textX + 2, ty - 1, 0xFF4E5058);
			ty += 2;
		}
		// Reactions: click to add / remove yours, right click to see who reacted.
		if (!m.reactions.isEmpty() && m.id != null) {
			ty += 2;
			int rx = textX;
			DChannel c = store.find(m.channelId);
			for (DMessage.Reaction r : new ArrayList<>(m.reactions)) {
				String count = String.valueOf(r.count);
				int w = 4 + EMOJI + 3 + textRenderer.getWidth(count) + 4;
				if (rx + w > textX + textW && rx > textX) {
					rx = textX;
					ty += 14;
				}
				boolean over = mouseX >= rx && mouseX < rx + w && mouseY >= ty && mouseY < ty + 12 && mouseY >= top && mouseY < bottom;
				Glass.panel(ctx, rx, ty, rx + w, ty + 12, r.me ? 0x50000000 | (BLURPLE & 0xFFFFFF) : over ? 0x30FFFFFF : 0x20FFFFFF);
				if (r.me)
					Glass.edge(ctx, rx, ty, rx + w, ty + 12, BLURPLE);
				String url = r.id != null ? "https://cdn.discordapp.com/emojis/" + r.id + ".png?size=48" : Emojis.twemojiUrl(r.name);
				RemoteImages.Loaded e = RemoteImages.get(url, EMOJI * scale, EMOJI * scale);
				if (e != null)
					ctx.drawTexture(RenderPipelines.GUI_TEXTURED, e.id(), rx + 4, ty + 2, 0f, 0f, EMOJI, EMOJI, e.width(), e.height(), e.width(), e.height());
				ctx.drawText(textRenderer, count, rx + 4 + EMOJI + 3, ty + 2, r.me ? WHITE : TEXT, false);
				if (over && c != null) {
					int px = mouseX, py = mouseY;
					buttons.add(new Btn(rx, ty, rx + w, ty + 12, () -> discord.react(c, m, r.name, r.id, !r.me, err -> actionError = err),
							() -> showReactors(c, m, r, px, py)));
				}
				rx += w + 3;
			}
		}
	}

	private static final int LINK = 0xFF00A8FC;

	private static String fileInfo(DMessage.File f) {
		String type = f.type() != null ? f.type().replaceAll(";.*$", "") : f.filename().contains(".") ? f.filename().substring(f.filename().lastIndexOf('.') + 1).toUpperCase(Locale.ROOT) : "file";
		long s = f.size();
		String size = s >= 1024 * 1024 ? String.format(Locale.ROOT, "%.1f MB", s / 1048576.0) : s >= 1024 ? (s / 1024) + " KB" : s + " B";
		return "(" + type + ", " + size + ")";
	}

	/** Opens a link in your browser after Minecraft's own "Are you sure?" screen. */
	private void openLink(String url) {
		if (url == null || !(url.startsWith("https://") || url.startsWith("http://")))
			return;
		Screen self = this;
		client.setScreen(new net.minecraft.client.gui.screen.ConfirmLinkScreen(yes -> {
			if (yes)
				net.minecraft.util.Util.getOperatingSystem().open(url);
			client.setScreen(self);
		}, url, true));
	}

	/** Saves an attached file to your Downloads folder. */
	private void downloadFile(DMessage.File f) {
		actionError = "Downloading " + f.filename() + "...";
		discord.download(f.url()).whenComplete((bytes, err) -> {
			java.nio.file.Path p = bytes == null ? null : dev.adyzs0.igdiscord.util.FileTools.save(bytes, f.filename());
			MinecraftClient.getInstance().execute(() -> actionError = p == null ? "Couldn't download " + f.filename()
					: "Saved " + p.getFileName() + " to " + p.getParent().getFileName());
		});
	}

	// Who reacted (right click a reaction)
	private record ReactPopup(DMessage m, DMessage.Reaction r, int x, int y) {
	}

	private ReactPopup reactPopup;
	private List<DUser> reactors;

	private void showReactors(DChannel c, DMessage m, DMessage.Reaction r, int x, int y) {
		reactPopup = new ReactPopup(m, r, x, y);
		reactors = null;
		discord.reactionUsers(c, m, r, list -> {
			if (reactPopup != null && reactPopup.r() == r)
				reactors = list;
		});
	}

	private void renderReactors(DrawContext ctx) {
		ReactPopup rp = reactPopup;
		List<String> names = new ArrayList<>();
		if (reactors == null)
			names.add("Loading...");
		else if (reactors.isEmpty())
			names.add("Nobody (or couldn't load)");
		else
			for (DUser u : reactors)
				names.add(u.name());
		if (reactors != null && rp.r().count > reactors.size())
			names.add("and " + (rp.r().count - reactors.size()) + " more");
		int w = 40;
		for (String s : names)
			w = Math.max(w, textRenderer.getWidth(s) + 16);
		w = Math.min(w, 180);
		int h = 18 + names.size() * LINE + 4;
		int x = Math.max(4, Math.min(rp.x(), width - w - 4)), y = Math.max(4, Math.min(rp.y() - h - 4, height - h - 4));
		buttons.add(new Btn(0, 0, width, height, () -> reactPopup = null));
		buttons.add(new Btn(x, y, x + w, y + h, () -> {
		}));
		Glass.panel(ctx, x, y, x + w, y + h, POPUP);
		Glass.edge(ctx, x, y, x + w, y + h, BORDER);
		DMessage.Reaction r = rp.r();
		String url = r.id != null ? "https://cdn.discordapp.com/emojis/" + r.id + ".png?size=48" : Emojis.twemojiUrl(r.name);
		RemoteImages.Loaded e = RemoteImages.get(url, EMOJI * RemoteImages.guiScale(), EMOJI * RemoteImages.guiScale());
		if (e != null)
			ctx.drawTexture(RenderPipelines.GUI_TEXTURED, e.id(), x + 6, y + 4, 0f, 0f, EMOJI, EMOJI, e.width(), e.height(), e.width(), e.height());
		ctx.drawText(textRenderer, "Reacted (" + r.count + ")", x + 18, y + 5, WHITE, false);
		int ty = y + 18;
		for (String s : names) {
			ctx.drawText(textRenderer, textRenderer.trimToWidth(s, w - 12), x + 6, ty, TEXT, false);
			ty += LINE;
		}
	}

	private static boolean startsGroup(DMessage prev, DMessage m) {
		if (m.replyText != null)
			return true;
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
		LocalDate d = t.toLocalDate(), today = LocalDate.now();
		String when = d.equals(today) ? "Today at " + HM.format(t) : d.equals(today.minusDays(1)) ? "Yesterday at " + HM.format(t)
				: DMHM.format(t);
		return when + (m.edited ? " (edited)" : "");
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
		StringBuilder ek = new StringBuilder().append(m.images.size()).append('|').append(m.files.size()).append('|').append(m.embeds.size());
		for (DMessage.Reaction r : m.reactions)
			ek.append('|').append(r.key()).append(r.count);
		String extrasKey = ek.toString();
		Layout cached = layouts.get(m);
		if (cached != null && cached.width() == width && cached.content().equals(content) && cached.extrasKey().equals(extrasKey))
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
		List<EmbedLine> embedLines = new ArrayList<>();
		for (DMessage.Embed e : m.embeds) {
			if (e.provider() != null)
				embedLines.add(new EmbedLine(textRenderer.trimToWidth(e.provider(), width - 8), 0xFF80848E, null));
			if (e.title() != null)
				embedLines.add(new EmbedLine(textRenderer.trimToWidth(e.title(), width - 8), e.url() != null ? LINK : WHITE, e.url()));
			if (e.description() != null) {
				List<OrderedText> desc = textRenderer.wrapLines(Text.literal(e.description().replace('\n', ' ')), width - 8);
				for (int i = 0; i < Math.min(3, desc.size()); i++) {
					StringBuilder sb = new StringBuilder();
					desc.get(i).accept((idx, style, cp) -> {
						sb.appendCodePoint(cp);
						return true;
					});
					embedLines.add(new EmbedLine(sb.toString(), TEXT, null));
				}
			}
		}
		if (!embedLines.isEmpty())
			height += embedLines.size() * LINE + 4;
		if (!m.reactions.isEmpty()) { // rows of reaction chips
			int rx = 0, rows = 1;
			for (DMessage.Reaction r : m.reactions) {
				int w = 4 + EMOJI + 3 + textRenderer.getWidth(String.valueOf(r.count)) + 4;
				if (rx + w > width && rx > 0) {
					rows++;
					rx = 0;
				}
				rx += w + 3;
			}
			height += 2 + rows * 14;
		}
		Layout l = new Layout(width, content, extrasKey, lines, sizes, embedLines, Math.max(LINE, height));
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
				line.add(new Seg(x, null, p.emojiUrl(), null));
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
				String trimmed = word.trim();
				if (trimmed.startsWith("https://") || trimmed.startsWith("http://")) { // clickable link
					flush(line, run, runX);
					line.add(new Seg(x, word, null, trimmed));
					x += w;
					runX = x;
					continue;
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
			line.add(new Seg(runX, run.toString(), null, null));
			run.setLength(0);
		}
	}

	// ---------------------------------------------------------------- message menu: edit, delete, reply, copy ...

	private void openMenu(DMessage m, DChannel c, int x, int y) {
		if (m.pending || (m.id == null && !m.failed))
			return;
		messageMenu = new MsgMenu(m, c, x, y);
		deleteArmed = false;
		profileUser = null;
		emojiPicker = shotPicker = false;
	}

	private boolean mine(DMessage m) {
		return m.author != null && store.me != null && m.author.id.equals(store.me.id);
	}

	private void renderMessageMenu(DrawContext ctx, int mx, int my) {
		MsgMenu mm = messageMenu;
		DMessage m = mm.m();
		DChannel c = mm.c();
		DGuild g = guildOf(c);
		boolean canSend = g == null || g.canSend(c);
		boolean canManage = g != null && (g.permissions(c) & (1L << 13)) != 0; // Manage Messages
		boolean normal = m.type == 0 || m.type == 19;
		List<String> labels = new ArrayList<>();
		List<Runnable> actions = new ArrayList<>();
		List<Integer> colors = new ArrayList<>();
		if (m.failed) { // never reached Discord: send again, or throw it away
			labels.add("Retry Send");
			colors.add(GREEN);
			actions.add(() -> discord.retry(c, m));
			labels.add("Copy Text");
			colors.add(TEXT);
			actions.add(() -> client.keyboard.setClipboard(m.retryText == null ? "" : m.retryText));
			labels.add("Delete (unsend)");
			colors.add(RED);
			actions.add(() -> c.messages.remove(m));
		}
		if (!m.failed && mine(m) && normal) {
			labels.add("Edit Message");
			colors.add(TEXT);
			actions.add(() -> startEdit(m, c));
		}
		if (!m.failed && canSend && normal) {
			labels.add("Reply");
			colors.add(TEXT);
			actions.add(() -> startReply(m, c));
		}
		if (!m.failed) {
			labels.add("Copy Text");
			colors.add(TEXT);
			actions.add(() -> client.keyboard.setClipboard(m.content));
			for (DMessage.Image im : m.images) { // pictures in the message
				labels.add("Save Picture");
				colors.add(TEXT);
				actions.add(() -> {
					viewingImage = im;
					imageAction(im, 1);
				});
				break;
			}
			if (m.id != null && (g == null || (g.permissions(c) & (1L << 6)) != 0 || !m.reactions.isEmpty())) { // Add Reactions
				labels.add("Add Reaction");
				colors.add(TEXT);
				actions.add(() -> openEmojiPicker(m, c));
			}
			boolean canPin = g == null || (g.permissions(c) & ((1L << 13) | (1L << 51))) != 0; // Manage / Pin Messages
			if (canPin && normal) {
				labels.add(m.pinned ? "Unpin Message" : "Pin Message");
				colors.add(TEXT);
				actions.add(() -> discord.pin(c, m, !m.pinned, err -> actionError = err == null ? null : "Couldn't change the pin: " + err));
			}
			labels.add("Mark Unread");
			colors.add(TEXT);
			actions.add(() -> {
				discord.markUnread(c, m);
				store.viewing = null; // stays unread until you open the chat again
			});
			if (canSend && m.author != null && m.author.username != null && c == open && chatShown()) {
				labels.add("Mention");
				colors.add(TEXT);
				actions.add(() -> {
					chosenMentions.put(m.author.username, m.author.id);
					input.write("@" + m.author.username + " ");
					setFocused(input);
				});
			}
		}
		if (!m.failed && (mine(m) || canManage)) {
			labels.add(deleteArmed ? "Click again to delete" : "Delete Message");
			colors.add(RED);
			actions.add(() -> {
				if (!deleteArmed) {
					deleteArmed = true;
					return;
				}
				deleteArmed = false;
				discord.delete(c, m, err -> actionError = err == null ? null : "Couldn't delete: " + err);
				if (m == editing || m == replyingTo)
					cancelEditReply();
			});
		}
		int w = 0;
		for (String l : labels)
			w = Math.max(w, textRenderer.getWidth(l));
		w += 20;
		int rowH = 14, h = labels.size() * rowH + 6;
		int x = Math.max(4, Math.min(mm.x() - w, width - w - 4)), y = Math.max(4, Math.min(mm.y(), height - h - 4));
		buttons.add(new Btn(0, 0, width, height, () -> messageMenu = null));
		buttons.add(new Btn(x, y, x + w, y + h, () -> {
		}));
		Glass.panel(ctx, x, y, x + w, y + h, POPUP);
		Glass.edge(ctx, x, y, x + w, y + h, BORDER);
		for (int i = 0; i < labels.size(); i++) {
			int ry = y + 3 + i * rowH;
			boolean over = mx >= x && mx < x + w && my >= ry && my < ry + rowH;
			int col = colors.get(i);
			if (over)
				Glass.panel(ctx, x + 3, ry, x + w - 3, ry + rowH, col == RED ? 0xFFDA373C : BLURPLE);
			ctx.drawText(textRenderer, labels.get(i), x + 10, ry + 3, over ? WHITE : col, false);
			Runnable a = actions.get(i);
			boolean isDelete = col == RED;
			buttons.add(new Btn(x, ry, x + w, ry + rowH, () -> {
				a.run();
				if (!(isDelete && deleteArmed)) // first click on Delete only asks to confirm
					messageMenu = null;
			}));
		}
	}

	private void startEdit(DMessage m, DChannel c) {
		if (c != open)
			return;
		if (editing == null)
			savedDraft = input.getText();
		replyingTo = null;
		editing = m;
		input.setText(m.content);
		input.setCursorToEnd(false);
		setFocused(input);
	}

	private void startReply(DMessage m, DChannel c) {
		if (c != open)
			return;
		if (editing != null)
			cancelEditReply();
		replyingTo = m;
		setFocused(input);
	}

	private void cancelEditReply() {
		if (editing != null) {
			input.setText(savedDraft == null ? "" : savedDraft);
			savedDraft = null;
		}
		editing = null;
		replyingTo = null;
	}

	/** Up arrow in an empty box: edit your last message (like Discord). */
	private boolean editLast() {
		if (open == null || !input.getText().isEmpty() || editing != null)
			return false;
		for (int i = open.messages.size() - 1; i >= 0; i--) {
			DMessage m = open.messages.get(i);
			if (mine(m) && !m.pending && m.id != null && (m.type == 0 || m.type == 19)) {
				startEdit(m, open);
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- friends

	private static final String[] FRIEND_TABS = {"Online", "All", "Pending", "Add Friend"};

	private void sendFriendRequest() {
		String name = friendField.getText().trim();
		if (name.isEmpty())
			return;
		friendMsg = "Sending...";
		friendMsgOk = true;
		discord.addFriend(name, err -> {
			friendMsgOk = err == null;
			friendMsg = err == null ? "Friend request sent to " + name : err;
			if (err == null)
				friendField.setText("");
		});
	}

	/** Friends page: tabs for online / all / pending, and adding someone by username. */
	private void renderFriends(DrawContext ctx, int mx, int my, int x0, int y0, int x1, int y1) {
		// Header: title + tabs
		ctx.drawText(textRenderer, "Friends", x0 + 8, y0 + 6, WHITE, false);
		int tx = x0 + 14 + textRenderer.getWidth("Friends");
		for (int i = 0; i < FRIEND_TABS.length; i++) {
			int pending = store.incomingRequests();
			String label = FRIEND_TABS[i] + (i == 2 && pending > 0 ? " (" + pending + ")" : "");
			int idx = i, w = textRenderer.getWidth(label) + 6;
			if (tx + w > x1 - 24) // leave room for the minimize button
				break;
			smallButton(ctx, tx, y0 + 4, label, mx, my, () -> {
				friendTab = idx;
				friendMsg = null;
				paneScroll = 0;
				updateFocus();
			});
			if (friendTab == i)
				Glass.edge(ctx, tx, y0 + 4, tx + w, y0 + 15, idx == 3 ? GREEN : BLURPLE);
			tx += w + 4;
		}
		int top = y0 + HEAD, bottom = y1;
		if (friendTab == 3) {
			int left = x0 + 12, right = x1 - 12;
			ctx.drawText(textRenderer, "ADD FRIEND", left, top + 10, WHITE, false);
			ctx.drawText(textRenderer, textRenderer.trimToWidth("You can add friends with their Discord username.", right - left), left, top + 24, MUTED, false);
			int fy = top + 38, bw = textRenderer.getWidth("Send Request") + 6;
			Glass.panel(ctx, left, fy, right, fy + 18, INPUT_BG);
			Glass.edge(ctx, left, fy, right, fy + 18, friendField.isFocused() ? 0x805865F2 : DIVIDER);
			friendField.setX(left + 5);
			friendField.setY(fy + 5);
			friendField.setWidth(Math.max(20, right - left - bw - 16));
			smallButton(ctx, right - bw - 4, fy + 4, "Send Request", mx, my, this::sendFriendRequest);
			if (friendMsg != null)
				for (OrderedText line : textRenderer.wrapLines(Text.literal(friendMsg), right - left)) {
					fy += LINE;
					ctx.drawText(textRenderer, line, left, fy + 14, friendMsgOk ? GREEN : RED, false);
				}
			return;
		}
		// Lists
		List<DUser> people = new ArrayList<>();
		List<Integer> types = new ArrayList<>();
		if (friendTab == 2) {
			for (DUser u : store.relationshipUsers(3)) {
				people.add(u);
				types.add(3);
			}
			for (DUser u : store.relationshipUsers(4)) {
				people.add(u);
				types.add(4);
			}
		} else {
			for (DUser u : store.relationshipUsers(1))
				if (friendTab == 1 || (u.status != null && !"offline".equals(u.status) && !"invisible".equals(u.status))) {
					people.add(u);
					types.add(1);
				}
		}
		String head = (friendTab == 0 ? "ONLINE" : friendTab == 1 ? "ALL FRIENDS" : "PENDING") + " - " + people.size();
		int rowH = 26, total = 18 + people.size() * rowH;
		paneScroll = Math.max(0, Math.min(paneScroll, Math.max(0, total - (bottom - top))));
		ctx.enableScissor(x0, top, x1, bottom);
		int y = top + 4 - (int) paneScroll, scale = RemoteImages.guiScale();
		ctx.drawText(textRenderer, head, x0 + 12, y + 2, 0xFF80848E, false);
		y += 14;
		if (people.isEmpty())
			ctx.drawText(textRenderer, friendTab == 2 ? "No pending requests" : friendTab == 0 ? "No friends online right now" : "No friends yet - add some in Add Friend",
					x0 + 12, y + 8, MUTED, false);
		for (int i = 0; i < people.size(); i++, y += rowH) {
			if (y + rowH < top || y > bottom)
				continue;
			DUser u = people.get(i);
			int type = types.get(i);
			boolean over = mx >= x0 + 6 && mx < x1 - 8 && my >= y && my < y + rowH && my >= top && my < bottom;
			ctx.fill(x0 + 10, y, x1 - 12, y + 1, DIVIDER);
			if (over)
				Glass.panel(ctx, x0 + 6, y + 1, x1 - 8, y + rowH - 1, HOVER);
			drawAvatar(ctx, u.avatarUrl(), x0 + 12, y + 4, 18, scale, 0xFF4E5058);
			statusDot(ctx, x0 + 25, y + 17, u.status);
			// Buttons on the right
			List<String> labels = new ArrayList<>();
			List<Runnable> acts = new ArrayList<>();
			if (type == 1) {
				labels.add("Message");
				acts.add(() -> discord.openDm(u, this::openChat));
			} else if (type == 3) {
				labels.add("Accept");
				acts.add(() -> discord.acceptFriend(u, err -> friendMsg = err));
				labels.add("Ignore");
				acts.add(() -> discord.removeRelationship(u, err -> friendMsg = err));
			} else {
				labels.add("Cancel");
				acts.add(() -> discord.removeRelationship(u, err -> friendMsg = err));
			}
			int bx = x1 - 14;
			for (int k = labels.size() - 1; k >= 0; k--) {
				bx -= textRenderer.getWidth(labels.get(k)) + 6;
				smallButton(ctx, bx, y + 8, labels.get(k), mx, my, acts.get(k));
				bx -= 4;
			}
			int textMax = bx - (x0 + 36) - 4;
			ctx.drawText(textRenderer, textRenderer.trimToWidth(u.name(), textMax), x0 + 36, y + 4, WHITE, false);
			String sub = type == 3 ? "Incoming friend request" : type == 4 ? "Outgoing friend request"
					: u.customStatus != null ? u.customStatus : u.activity != null ? u.activity : u.status != null ? statusName(u.status) : "@" + u.username;
			ctx.drawText(textRenderer, textRenderer.trimToWidth(sub, textMax), x0 + 36, y + 15, MUTED, false);
			if (over) {
				int px = mx, py = my;
				buttons.add(new Btn(x0 + 6, y + 1, bx, y + rowH - 1, () -> showProfile(u, null, px, py)));
			}
		}
		ctx.disableScissor();
		if (friendMsg != null && friendTab != 3)
			ctx.drawText(textRenderer, textRenderer.trimToWidth(friendMsg, x1 - x0 - 20), x0 + 10, bottom - 12, RED, false);
		scrollbar(ctx, mx, my, x1, top, bottom, total, paneRef, false);
	}

	private static String statusName(String status) {
		return switch (status) {
			case "online" -> "Online";
			case "idle" -> "Idle";
			case "dnd" -> "Do Not Disturb";
			default -> "Offline";
		};
	}

	// ---------------------------------------------------------------- chat menu (the ... in the chat header)

	private boolean convMenu;
	private int convMenuX, convMenuY;

	private void renderConvMenu(DrawContext ctx, int mx, int my) {
		DChannel c = open;
		if (c == null) {
			convMenu = false;
			return;
		}
		List<String> labels = new ArrayList<>(List.of("Search Messages", "Pinned Messages", c.muted ? "Unmute" : "Mute", "Mark As Read"));
		List<Runnable> acts = List.of(
				() -> openSearchPane(c),
				() -> openPins(c),
				() -> discord.setChannelMuted(c, !c.muted, err -> actionError = err == null ? null : "Couldn't change mute: " + err),
				() -> discord.markRead(c));
		int w = 0;
		for (String l : labels)
			w = Math.max(w, textRenderer.getWidth(l));
		w += 20;
		int rowH = 14, h = labels.size() * rowH + 6;
		int x = Math.max(4, Math.min(convMenuX - w, width - w - 4)), y = Math.max(4, Math.min(convMenuY, height - h - 4));
		buttons.add(new Btn(0, 0, width, height, () -> convMenu = false));
		buttons.add(new Btn(x, y, x + w, y + h, () -> {
		}));
		Glass.panel(ctx, x, y, x + w, y + h, POPUP);
		Glass.edge(ctx, x, y, x + w, y + h, BORDER);
		for (int i = 0; i < labels.size(); i++) {
			int ry = y + 3 + i * rowH;
			boolean over = mx >= x && mx < x + w && my >= ry && my < ry + rowH;
			if (over)
				Glass.panel(ctx, x + 3, ry, x + w - 3, ry + rowH, BLURPLE);
			ctx.drawText(textRenderer, labels.get(i), x + 10, ry + 3, over ? WHITE : TEXT, false);
			Runnable a = acts.get(i);
			buttons.add(new Btn(x, ry, x + w, ry + rowH, () -> {
				convMenu = false;
				a.run();
			}));
		}
	}

	// ---------------------------------------------------------------- message search

	private DChannel searchChannel;
	private boolean searchWhole, searchLoading;
	private final List<DMessage> searchHits = new ArrayList<>();
	private int searchTotal;
	private String searchError, searchRan;

	private void openSearchPane(DChannel c) {
		searchChannel = c;
		searchHits.clear();
		searchTotal = 0;
		searchError = null;
		searchRan = null;
		searchWhole = false;
		setPane(Pane.SEARCH);
	}

	/** Runs the search: "from:name" picks the author, the rest is the text to find. */
	private void runSearch(boolean more) {
		DChannel c = searchChannel;
		if (c == null || searchLoading)
			return;
		String q = msgSearchField.getText().trim();
		String authorId = null;
		java.util.regex.Matcher fm = Pattern.compile("(?i)\\bfrom:(\\S+)").matcher(q);
		if (fm.find()) {
			String who = fm.group(1).replaceFirst("^@", "").toLowerCase(Locale.ROOT);
			DUser found = findUser(c, who);
			if (found == null) {
				searchError = "Nobody called \"" + fm.group(1) + "\" here - check the username";
				return;
			}
			authorId = found.id;
			q = (q.substring(0, fm.start()) + q.substring(fm.end())).trim();
		}
		if (q.isEmpty() && authorId == null)
			return;
		if (!more) {
			searchHits.clear();
			searchTotal = 0;
			paneScroll = 0;
		}
		searchLoading = true;
		searchError = null;
		searchRan = msgSearchField.getText().trim();
		discord.search(c, searchWhole && c.isGuild(), q, authorId, more ? searchHits.size() : 0, r -> {
			searchLoading = false;
			searchError = r.error();
			searchHits.addAll(r.messages());
			searchTotal = r.total();
		});
	}

	/** A user by username or display name among the people of a chat / server you know about. */
	private DUser findUser(DChannel c, String who) {
		List<DUser> pool = new ArrayList<>();
		if (store.me != null)
			pool.add(store.me);
		pool.addAll(c.recipients);
		DGuild g = guildOf(c);
		if (g != null)
			for (DGuild.Member m : g.members.values())
				pool.add(m.user);
		for (DMessage m : c.messages)
			if (m.author != null)
				pool.add(m.author);
		pool.addAll(store.users.values());
		for (DUser u : pool)
			if (u != null && u.username != null && u.username.equalsIgnoreCase(who))
				return u;
		for (DUser u : pool)
			if (u != null && u.username != null && (u.name().equalsIgnoreCase(who) || (g != null && g.nameOf(u).equalsIgnoreCase(who))))
				return u;
		return null;
	}

	private void renderSearchPane(DrawContext ctx, int mx, int my, int x0, int y0, int x1, int y1) {
		DChannel c = searchChannel;
		ctx.drawText(textRenderer, "Search " + (c == null ? "" : (c.isGuild() ? "#" : "") + c.title()), x0 + 8, y0 + 6, WHITE, false);
		int top = y0 + HEAD, left = x0 + 10, right = x1 - 12;
		// Search box + scope
		int fy = top + 6;
		int bw = textRenderer.getWidth("Search") + 14;
		Glass.panel(ctx, left, fy, right - bw - 4, fy + 16, INPUT_BG);
		Glass.edge(ctx, left, fy, right - bw - 4, fy + 16, msgSearchField.isFocused() ? 0x805865F2 : DIVIDER);
		msgSearchField.setX(left + 5);
		msgSearchField.setY(fy + 4);
		msgSearchField.setWidth(Math.max(20, right - bw - 14 - left));
		pillButton(ctx, mx, my, right - bw, fy + 1, "Search", BLURPLE, () -> runSearch(false));
		fy += 20;
		if (c != null && c.isGuild()) {
			segmented(ctx, mx, my, left, fy, new String[]{"This channel", "Whole server"}, searchWhole ? 1 : 0, i -> {
				searchWhole = i == 1;
				if (searchRan != null)
					runSearch(false);
			});
			fy += 18;
		}
		ctx.drawText(textRenderer, textRenderer.trimToWidth("Words to find, and/or from:username for someone's messages", right - left), left, fy, 0xFF6D6F78, false);
		fy += 12;
		String status = searchLoading ? "Searching..." : searchError != null ? searchError
				: searchRan == null ? null : searchTotal + " result" + (searchTotal == 1 ? "" : "s");
		if (status != null) {
			ctx.drawText(textRenderer, textRenderer.trimToWidth(status, right - left), left, fy, searchError != null ? RED : MUTED, false);
			fy += 12;
		}
		boolean more = !searchLoading && searchHits.size() < searchTotal && searchHits.size() < 500;
		renderMessageList(ctx, mx, my, x0, fy, x1, y1, searchHits, m -> jumpToMessage(store.find(m.channelId) != null ? store.find(m.channelId) : c, m.id),
				more ? () -> runSearch(true) : null);
	}

	// ---------------------------------------------------------------- pinned messages

	private DChannel pinsChannel;
	private List<DMessage> pinsList;
	private boolean pinsFailed;

	private void openPins(DChannel c) {
		pinsChannel = c;
		pinsList = null;
		pinsFailed = false;
		setPane(Pane.PINS);
		discord.loadPins(c, list -> {
			if (pinsChannel != c)
				return;
			pinsList = list == null ? new ArrayList<>() : list;
			pinsFailed = list == null;
		});
	}

	private void renderPinsPane(DrawContext ctx, int mx, int my, int x0, int y0, int x1, int y1) {
		DChannel c = pinsChannel;
		ctx.drawText(textRenderer, "📌 Pinned in " + (c == null ? "" : (c.isGuild() ? "#" : "") + c.title()), x0 + 8, y0 + 6, WHITE, false);
		int top = y0 + HEAD;
		if (pinsList == null) {
			center(ctx, "Loading...", (x0 + x1) / 2, (top + y1) / 2, MUTED);
			return;
		}
		if (pinsList.isEmpty()) {
			center(ctx, pinsFailed ? "Couldn't load the pins" : "No pinned messages here yet", (x0 + x1) / 2, (top + y1) / 2, MUTED);
			return;
		}
		renderMessageList(ctx, mx, my, x0, top, x1, y1, pinsList, m -> jumpToMessage(c, m.id), null);
	}

	/** A list of message cards (search results, pins): click one to jump to it; optional "More results" at the end. */
	private void renderMessageList(DrawContext ctx, int mx, int my, int x0, int top, int x1, int bottom, List<DMessage> list,
								   java.util.function.Consumer<DMessage> click, Runnable more) {
		int textX = x0 + 30, textW = x1 - textX - 14;
		int[] heights = new int[list.size()];
		int total = 4 + (more != null ? 20 : 0);
		for (int i = 0; i < list.size(); i++) {
			heights[i] = 12 + LINE + 1 + layout(list.get(i), textW).height() + 8;
			total += heights[i];
		}
		paneScroll = Math.max(0, Math.min(paneScroll, Math.max(0, total - (bottom - top))));
		ctx.enableScissor(x0, top, x1, bottom);
		int y = top + 4 - (int) paneScroll, scale = RemoteImages.guiScale();
		for (int i = 0; i < list.size(); i++) {
			DMessage m = list.get(i);
			int h = heights[i];
			if (y + h >= top && y <= bottom) {
				DChannel c = store.find(m.channelId);
				DGuild g = guildOf(c);
				boolean hover = mx >= x0 && mx < x1 - 8 && my >= y && my < y + h - 4 && my >= top && my < bottom;
				Glass.panel(ctx, x0 + 4, y, x1 - 10, y + h - 4, hover ? 0x28FFFFFF : 0x30000000);
				String where = (c != null ? (c.isGuild() ? "#" : "") + c.title() : "") + (m.time != null ? "  -  " + time(m) : "");
				ctx.drawText(textRenderer, textRenderer.trimToWidth(where, x1 - x0 - 20), x0 + 8, y + 3, 0xFF80848E, false);
				int ty = y + 14;
				drawAvatar(ctx, m.author == null ? null : m.author.avatarUrl(), x0 + 8, ty, 16, scale, 0xFF4E5058);
				String name = g != null ? g.nameOf(m.author) : m.author == null ? "Unknown" : m.author.name();
				ctx.drawText(textRenderer, name, textX, ty, WHITE, false);
				if (hover) {
					ctx.drawText(textRenderer, "Jump", x1 - 14 - textRenderer.getWidth("Jump"), ty, LINK, false);
					buttons.add(new Btn(x0 + 4, Math.max(y, top), x1 - 10, Math.min(y + h - 4, bottom), () -> click.accept(m)));
				}
				drawBody(ctx, m, layout(m, textW), textX, ty + LINE + 1, textW, TEXT, mx, my, top, bottom);
			}
			y += h;
		}
		if (more != null && y + 16 >= top && y <= bottom)
			pillButton(ctx, mx, my, x0 + 8, y + 2, "More results", 0xFF4E5058, more);
		ctx.disableScissor();
		scrollbar(ctx, mx, my, x1, top, bottom, total, paneRef, false);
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
		scrollbar(ctx, mouseX, mouseY, x1, top, bottom, total, new ScrollRef() {
			public double get() {
				return mentionsScroll;
			}

			public void set(double v) {
				mentionsScroll = v;
			}
		}, false);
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
		scrollbar(ctx, mouseX, mouseY, x1, top, bottom, total, new ScrollRef() {
			public double get() {
				return memberScroll;
			}

			public void set(double v) {
				memberScroll = v;
			}
		}, false);
	}

	// ---------------------------------------------------------------- profile card

	private void showProfile(DUser u, DGuild g, int x, int y) {
		profileUser = u;
		profileGuild = g;
		profileX = x;
		profileY = y;
		emojiPicker = shotPicker = false;
		messageMenu = null;
		discord.loadProfile(u, g == null ? null : g.id); // bio + pronouns, once
	}

	private void renderProfile(DrawContext ctx, int mouseX, int mouseY) {
		DUser u = profileUser;
		DGuild g = profileGuild;
		int w = 190, tw = w - 16;
		DGuild.Member mem = g == null ? null : g.members.get(u.id);
		String display = g != null ? g.nameOf(u) : u.name();
		String handle = "@" + (u.username != null ? u.username : u.id) + (u.pronouns != null ? "  -  " + u.pronouns : "");
		String nickNote = g != null && !display.equals(u.name()) ? "Also known as " + u.name() : null;
		long created = (Json.snowflake(u.id) >> 22) + 1420070400000L;
		String since = "On Discord since " + DAY.format(java.time.Instant.ofEpochMilli(created).atZone(ZoneId.systemDefault()));
		boolean isMe = store.me != null && store.me.id.equals(u.id);
		Integer rel = store.relationships.get(u.id);
		boolean canMention = open != null && chatShown() && canSendHere() && u.username != null;

		// Everything below the name, as lines: [text, colour]
		List<OrderedText> lines = new ArrayList<>();
		List<Integer> colors = new ArrayList<>();
		java.util.function.BiConsumer<String, Integer> add = (text, color) -> {
			for (OrderedText l : textRenderer.wrapLines(Text.literal(text), tw)) {
				lines.add(l);
				colors.add(color);
			}
		};
		java.util.function.BiConsumer<String, Integer> addCapped = (text, color) -> {
			List<OrderedText> wrapped = textRenderer.wrapLines(Text.literal(text), tw);
			for (int i = 0; i < Math.min(4, wrapped.size()); i++) {
				lines.add(wrapped.get(i));
				colors.add(color);
			}
		};
		if (u.customStatus != null)
			add.accept("\"" + u.customStatus + "\"", TEXT);
		if (u.activity != null)
			add.accept(u.activity, GREEN);
		if (u.status != null && u.customStatus == null && u.activity == null)
			add.accept(statusName(u.status), MUTED);
		if (nickNote != null)
			add.accept(nickNote, MUTED);
		if (u.bio != null) {
			add.accept("About me", WHITE);
			addCapped.accept(u.bio.replace('\n', ' '), TEXT);
		} else if (u.profileLoading) {
			add.accept("Loading profile...", 0xFF6D6F78);
		}
		if (mem != null) {
			List<String> roles = g.roleNames(mem);
			if (!roles.isEmpty()) {
				add.accept("Roles", WHITE);
				List<OrderedText> wrapped = textRenderer.wrapLines(Text.literal(String.join(", ", roles)), tw);
				for (int i = 0; i < Math.min(3, wrapped.size()); i++) {
					lines.add(wrapped.get(i));
					colors.add(TEXT);
				}
			}
		}
		add.accept(since, MUTED);
		if (rel != null && rel == 1)
			add.accept("Your friend", 0xFF6D6F78);

		// Banner: their picture if they have one, else their banner colour, else the accent colour.
		String bannerUrl = u.bannerUrl();
		int bh = bannerUrl != null ? 54 : 22, shift = bh - 22;
		int h = 48 + shift + lines.size() * LINE + 22;
		int x = Math.max(4, Math.min(profileX + 6, width - w - 4)), y = Math.max(4, Math.min(profileY - 10, height - h - 4));

		// Clicking outside closes it; clicks on the card itself don't reach what's under it.
		buttons.add(new Btn(0, 0, width, height, () -> profileUser = null));
		buttons.add(new Btn(x, y, x + w, y + h, () -> {
		}));

		Glass.panel(ctx, x, y, x + w, y + h, POPUP);
		int base = u.bannerColor != 0 ? u.bannerColor : BLURPLE & 0xFFFFFF;
		ctx.fillGradient(x + 1, y + 1, x + w - 1, y + bh, 0xA0000000 | base, 0x40000000 | base);
		if (bannerUrl != null) {
			int scale = RemoteImages.guiScale();
			RemoteImages.Loaded tex = RemoteImages.get(bannerUrl, (w - 2) * scale, (bh - 1) * scale);
			if (tex != null) {
				int bw = tex.width() / scale, bth = tex.height() / scale;
				ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex.id(), x + 1 + (w - 2 - bw) / 2, y + 1 + (bh - 1 - bth) / 2, 0f, 0f, bw, bth,
						tex.width(), tex.height(), tex.width(), tex.height());
			}
		}
		Glass.edge(ctx, x, y, x + w, y + h, BORDER);
		int ay = y + 8 + shift;
		ctx.fill(x + 7, ay - 1, x + 41, ay + 33, POPUP | 0xFF000000);
		drawAvatar(ctx, u.avatarUrl(), x + 8, ay, 32, RemoteImages.guiScale(), 0xFF4E5058);
		if (u.status != null && !"offline".equals(u.status)) {
			ctx.fill(x + 31, ay + 23, x + 42, ay + 34, POPUP | 0xFF000000);
			statusDot(ctx, x + 33, ay + 25, u.status);
		}
		ctx.drawText(textRenderer, textRenderer.trimToWidth(display, w - 52), x + 46, y + 25 + shift, WHITE, false);
		ctx.drawText(textRenderer, textRenderer.trimToWidth(handle, w - 52), x + 46, y + 35 + shift, MUTED, false);
		int ty = y + 48 + shift;
		for (int i = 0; i < lines.size(); i++) {
			ctx.drawText(textRenderer, lines.get(i), x + 8, ty, colors.get(i), false);
			ty += LINE;
		}
		int bx = x + 8, by = y + h - 16;
		if (!isMe) {
			smallButton(ctx, bx, by, "Message", mouseX, mouseY, () -> {
				profileUser = null;
				discord.openDm(u, this::openChat);
			});
			bx += textRenderer.getWidth("Message") + 10;
			String fr = rel == null || rel == 2 ? "Add Friend" : rel == 3 ? "Accept" : rel == 4 ? "Pending" : null;
			if (fr != null && !"Pending".equals(fr)) {
				boolean accept = rel != null && rel == 3;
				smallButton(ctx, bx, by, fr, mouseX, mouseY, () -> {
					if (accept)
						discord.acceptFriend(u, err -> actionError = err);
					else if (u.username != null)
						discord.addFriend(u.username, err -> actionError = err == null ? null : "Couldn't add friend: " + err);
				});
				bx += textRenderer.getWidth(fr) + 10;
			} else if ("Pending".equals(fr)) {
				ctx.drawText(textRenderer, "Pending", bx, by + 2, MUTED, false);
				bx += textRenderer.getWidth("Pending") + 10;
			}
		}
		if (canMention && bx + textRenderer.getWidth("Mention") < x + w - 4) {
			smallButton(ctx, bx, by, "Mention", mouseX, mouseY, () -> {
				chosenMentions.put(u.username, u.id);
				input.write("@" + u.username + " ");
				profileUser = null;
				setFocused(input);
			});
			bx += textRenderer.getWidth("Mention") + 10;
		}
		if (u.username != null && bx + textRenderer.getWidth("Copy") < x + w - 4)
			smallButton(ctx, bx, by, "Copy", mouseX, mouseY, () -> {
				MinecraftClient.getInstance().keyboard.setClipboard(u.username);
				profileUser = null;
			});
	}

	// ---------------------------------------------------------------- @ suggestions

	/** Looks for "@something" right before the text cursor and finds matching people. */
	private void updateSuggestions() {
		suggestions.clear();
		sugStart = -1;
		if (open == null || !chatShown() || !input.visible || !canSendHere() || editing != null)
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
		int bar = editing != null || replyingTo != null ? 14 : 0;
		if (bar > 0) {
			int by = y - 14;
			Glass.panel(ctx, x0 + 6, by, x1 - 6, y - 1, 0x60000000);
			String text;
			if (editing != null) {
				text = "Editing message  -  Enter to save, Esc to cancel";
			} else {
				DGuild g = guildOf(open);
				text = "Replying to " + (replyingTo.author == null ? "someone" : g != null ? g.nameOf(replyingTo.author) : replyingTo.author.name());
			}
			ctx.drawText(textRenderer, textRenderer.trimToWidth(text, x1 - x0 - 90), x0 + 12, by + 3, MUTED, false);
			int cx = x1 - 12 - 8;
			smallButton(ctx, cx, by + 1, "x", mouseX, mouseY, this::cancelEditReply);
			if (replyingTo != null) {
				String ping = replyPing ? "@ ON" : "@ OFF";
				int pw = textRenderer.getWidth(ping) + 6;
				smallButton(ctx, cx - pw - 4, by + 1, ping, mouseX, mouseY, () -> replyPing = !replyPing);
			}
		}
		// "... is typing" (people who typed in the last 10 seconds)
		if (open != null && !open.typing.isEmpty()) {
			long now = System.currentTimeMillis();
			open.typing.values().removeIf(t -> t < now);
			List<String> who = new ArrayList<>();
			DGuild tg = guildOf(open);
			for (String id : open.typing.keySet()) {
				DUser u = store.users.get(id);
				if (u != null)
					who.add(tg != null ? tg.nameOf(u) : u.name());
			}
			if (!who.isEmpty()) {
				String t = who.size() == 1 ? who.get(0) + " is typing..." : who.size() <= 3 ? String.join(", ", who) + " are typing..." : "Several people are typing...";
				int ty = y - bar - (attachment != null || attachmentStatus != null ? 40 : 0) - 9;
				int dots = (int) (now / 300 % 3);
				for (int k = 0; k < 3; k++)
					ctx.fill(x0 + 10 + k * 3, ty + 4, x0 + 12 + k * 3, ty + 6, k == dots ? WHITE : MUTED);
				ctx.drawText(textRenderer, textRenderer.trimToWidth(t, x1 - x0 - 40), x0 + 22, ty + 1, TEXT, false);
			}
		}
		if (actionError != null) {
			int ey = y - bar - 12;
			ctx.drawText(textRenderer, textRenderer.trimToWidth(actionError, x1 - x0 - 20), x0 + 10, ey, RED, false);
		}
		if (attachment != null || attachmentStatus != null) {
			int ay = y - 40 - bar;
			Glass.panel(ctx, x0 + 6, ay, x1 - 6, ay + 38, INPUT_BG);
			if (attachment != null) {
				String info = attachment.isPicture() ? "Picture: " + attachment.filename() + "  (" + attachment.width() + "x" + attachment.height() + ", "
						+ (attachment.bytes().length / 1024) + " KB)" : "File: " + attachment.filename() + "  (" + (attachment.bytes().length / 1024) + " KB)";
				ctx.drawText(textRenderer, textRenderer.trimToWidth(info, x1 - x0 - 70), x0 + 12, ay + 8, TEXT, false);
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
				if (emojiPicker)
					closeEmojiPicker();
				else
					openEmojiPicker(null, null);
			}));
	}

	// ---------------------------------------------------------------- emoji picker (search, recent, server emojis)

	/** An emoji you can pick: a normal one (shortcode) or a server emoji. */
	private record PickItem(String name, String url, String code) {
		boolean custom() {
			return code != null;
		}
	}

	private TextFieldWidget emojiField;
	private double emojiScroll;
	/** Reacting instead of typing: the message the picked emoji goes on. */
	private DMessage reactTarget;
	private DChannel reactChannel;
	/** ":name:" of server emojis you picked -> the real "<:name:id>" sent to Discord. */
	private final Map<String, String> customEmojiCodes = new HashMap<>();

	private void openEmojiPicker(DMessage target, DChannel c) {
		reactTarget = target;
		reactChannel = c;
		emojiPicker = true;
		shotPicker = false;
		emojiScroll = 0;
		emojiField.setText("");
		updateFocus();
	}

	private void closeEmojiPicker() {
		emojiPicker = false;
		reactTarget = null;
		reactChannel = null;
		updateFocus();
	}

	/** Every emoji the picker can show for this chat: the open server's own first, then the normal ones. */
	private List<PickItem> allEmojis() {
		List<PickItem> out = new ArrayList<>();
		DGuild g = guildOf(reactChannel != null ? reactChannel : open);
		if (g != null)
			for (DGuild.Emoji e : g.emojis)
				if (!e.animated()) // animated ones need Nitro to send
					out.add(new PickItem(e.name(), e.url(), e.code()));
		for (Map.Entry<String, String> e : Emojis.CODES.entrySet())
			out.add(new PickItem(e.getKey(), Emojis.twemojiUrl(e.getValue()), null));
		return out;
	}

	private List<PickItem> recentEmojis() {
		List<PickItem> all = allEmojis(), out = new ArrayList<>();
		for (String key : Config.get().recentEmojis)
			for (PickItem p : all)
				if (key.equals(p.custom() ? p.code() : p.name())) {
					out.add(p);
					break;
				}
		return out;
	}

	private void useEmoji(PickItem p) {
		Config cfg = Config.get();
		String key = p.custom() ? p.code() : p.name();
		cfg.recentEmojis.remove(key);
		cfg.recentEmojis.add(0, key);
		while (cfg.recentEmojis.size() > 20)
			cfg.recentEmojis.remove(cfg.recentEmojis.size() - 1);
		cfg.save();
		if (reactTarget != null) {
			DMessage m = reactTarget;
			DChannel c = reactChannel;
			String name = p.custom() ? p.name() : Emojis.CODES.get(p.name());
			String id = p.custom() ? p.code().replaceAll("^<a?:[^:]+:(\\d+)>$", "$1") : null;
			discord.react(c, m, name, id, true, err -> actionError = err == null ? null : "Couldn't react: " + err);
			closeEmojiPicker();
			return;
		}
		if (p.custom())
			customEmojiCodes.put(p.name(), p.code());
		input.write(":" + p.name() + ": ");
	}

	private void renderEmojiPicker(DrawContext ctx, int mouseX, int mouseY, int x1) {
		String q = emojiField.getText().trim().toLowerCase(Locale.ROOT).replace(":", "");
		List<PickItem> all = allEmojis();
		// Sections: Recent, this server, everything (or just the matches when searching).
		List<String> titles = new ArrayList<>();
		List<List<PickItem>> sections = new ArrayList<>();
		if (q.isEmpty()) {
			List<PickItem> recent = recentEmojis();
			if (!recent.isEmpty()) {
				titles.add("RECENT");
				sections.add(recent);
			}
			List<PickItem> server = new ArrayList<>(), normal = new ArrayList<>();
			for (PickItem p : all)
				(p.custom() ? server : normal).add(p);
			if (!server.isEmpty()) {
				DGuild g = guildOf(reactChannel != null ? reactChannel : open);
				titles.add((g != null ? g.name : "SERVER").toUpperCase(Locale.ROOT));
				sections.add(server);
			}
			titles.add("EMOJIS");
			sections.add(normal);
		} else {
			List<PickItem> found = new ArrayList<>();
			for (PickItem p : all)
				if (p.name().toLowerCase(Locale.ROOT).contains(q))
					found.add(p);
			titles.add(found.isEmpty() ? "NO MATCHES" : "MATCHES");
			sections.add(found);
		}
		int cols = 10, cell = 16;
		int w = cols * cell + 14, h = Math.min(190, inputY() - msgTop() - 8);
		int x0 = x1 - 8 - w, y1 = inputY() - 4, y0 = y1 - h;
		buttons.add(new Btn(x0, y0, x0 + w, y1, () -> {
		}));
		Glass.panel(ctx, x0, y0, x0 + w, y1, POPUP);
		Glass.edge(ctx, x0, y0, x0 + w, y1, BORDER);
		// Search box
		Glass.panel(ctx, x0 + 4, y0 + 4, x0 + w - 4, y0 + 18, INPUT_BG);
		Glass.edge(ctx, x0 + 4, y0 + 4, x0 + w - 4, y0 + 18, 0x605865F2);
		emojiField.setX(x0 + 8);
		emojiField.setY(y0 + 7);
		emojiField.setWidth(w - 16);
		if (reactTarget != null)
			ctx.drawText(textRenderer, "Pick a reaction", x0 + 6, y0 + 21, BLURPLE, false);
		int top = y0 + (reactTarget != null ? 32 : 22), bottom = y1 - 14;
		int total = 0;
		for (List<PickItem> sec : sections)
			total += 12 + ((sec.size() + cols - 1) / cols) * cell + 2;
		emojiScroll = Math.max(0, Math.min(emojiScroll, Math.max(0, total - (bottom - top))));
		int scale = RemoteImages.guiScale();
		String hoverName = null;
		ctx.enableScissor(x0, top, x0 + w, bottom);
		int y = top - (int) emojiScroll;
		for (int s = 0; s < sections.size(); s++) {
			ctx.drawText(textRenderer, textRenderer.trimToWidth(titles.get(s), w - 10), x0 + 5, y + 2, 0xFF80848E, false);
			y += 12;
			List<PickItem> sec = sections.get(s);
			for (int i = 0; i < sec.size(); i++) {
				int cx = x0 + 4 + (i % cols) * cell, cy = y + (i / cols) * cell;
				if (cy + cell < top || cy > bottom)
					continue;
				PickItem p = sec.get(i);
				boolean over = mouseX >= cx && mouseX < cx + cell && mouseY >= cy && mouseY < cy + cell && mouseY >= top && mouseY < bottom;
				if (over) {
					Glass.panel(ctx, cx, cy, cx + cell, cy + cell, HOVER);
					hoverName = ":" + p.name() + ":";
					buttons.add(new Btn(cx, cy, cx + cell, cy + cell, () -> useEmoji(p)));
				}
				RemoteImages.Loaded tex = RemoteImages.get(p.url(), 12 * scale, 12 * scale);
				if (tex != null)
					ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex.id(), cx + 2, cy + 2, 0f, 0f, 12, 12, tex.width(), tex.height(), tex.width(), tex.height());
			}
			y += ((sec.size() + cols - 1) / cols) * cell + 2;
		}
		ctx.disableScissor();
		scrollbar(ctx, mouseX, mouseY, x0 + w, top, bottom, total, new ScrollRef() {
			public double get() {
				return emojiScroll;
			}

			public void set(double v) {
				emojiScroll = v;
			}
		}, false);
		ctx.drawText(textRenderer, textRenderer.trimToWidth(hoverName != null ? hoverName : "Search, or type :name: in the box", w - 8), x0 + 4, y1 - 11, MUTED, false);
	}

	// ---------------------------------------------------------------- emoji autocomplete (":fi" in the message box)

	private final List<PickItem> emojiSugs = new ArrayList<>();
	private int eSugIndex, eSugStart = -1, eSugDismissedAt = -1;

	private void updateEmojiSuggestions() {
		emojiSugs.clear();
		eSugStart = -1;
		if (open == null || !chatShown() || !input.visible || !canSendHere() || emojiPicker)
			return;
		String text = input.getText();
		int cur = Math.min(input.getCursor(), text.length());
		int at = -1;
		for (int i = cur - 1; i >= 0 && cur - i <= 33; i--) {
			char ch = text.charAt(i);
			if (ch == ':') {
				if (i == 0 || Character.isWhitespace(text.charAt(i - 1)))
					at = i;
				break;
			}
			if (!(Character.isLetterOrDigit(ch) || ch == '_' || ch == '-' || ch == '+'))
				break;
		}
		if (at < 0 || cur - at < 3) { // at least ":xy"
			eSugDismissedAt = -1;
			return;
		}
		if (at == eSugDismissedAt)
			return;
		String q = text.substring(at + 1, cur).toLowerCase(Locale.ROOT);
		List<PickItem> starts = new ArrayList<>(), contains = new ArrayList<>();
		for (PickItem p : allEmojis()) {
			String n = p.name().toLowerCase(Locale.ROOT);
			if (n.startsWith(q))
				starts.add(p);
			else if (n.contains(q))
				contains.add(p);
		}
		starts.addAll(contains);
		for (int i = 0; i < Math.min(8, starts.size()); i++)
			emojiSugs.add(starts.get(i));
		eSugStart = at;
		eSugIndex = Math.max(0, Math.min(eSugIndex, emojiSugs.size() - 1));
	}

	private void renderEmojiSuggestions(DrawContext ctx, int mouseX, int mouseY, int x0) {
		if (emojiSugs.isEmpty())
			return;
		int w = 170, rowH = 14, h = emojiSugs.size() * rowH + 16;
		int bx = x0 + 6, y1 = msgBottom() - 2, y0 = y1 - h;
		Glass.panel(ctx, bx, y0, bx + w, y1, POPUP);
		Glass.edge(ctx, bx, y0, bx + w, y1, BORDER);
		ctx.drawText(textRenderer, "EMOJIS", bx + 5, y0 + 4, 0xFF80848E, false);
		int scale = RemoteImages.guiScale();
		for (int i = 0; i < emojiSugs.size(); i++) {
			PickItem p = emojiSugs.get(i);
			int ry = y0 + 14 + i * rowH;
			boolean over = mouseX >= bx && mouseX < bx + w && mouseY >= ry && mouseY < ry + rowH;
			if (over)
				eSugIndex = i;
			if (i == eSugIndex)
				ctx.fill(bx + 2, ry, bx + w - 2, ry + rowH, SELECTED);
			RemoteImages.Loaded tex = RemoteImages.get(p.url(), 10 * scale, 10 * scale);
			if (tex != null)
				ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex.id(), bx + 5, ry + 2, 0f, 0f, 10, 10, tex.width(), tex.height(), tex.width(), tex.height());
			ctx.drawText(textRenderer, textRenderer.trimToWidth(":" + p.name() + ":", w - 24), bx + 19, ry + 3, WHITE, false);
			if (over)
				buttons.add(new Btn(bx, ry, bx + w, ry + rowH, () -> applyEmojiSuggestion(p)));
		}
	}

	private void applyEmojiSuggestion(PickItem p) {
		String text = input.getText();
		int cur = Math.min(input.getCursor(), text.length());
		if (eSugStart < 0 || eSugStart > cur)
			return;
		String insert = ":" + p.name() + ": ";
		input.setText(text.substring(0, eSugStart) + insert + text.substring(cur));
		input.setCursor(eSugStart + insert.length(), false);
		if (p.custom())
			customEmojiCodes.put(p.name(), p.code());
		Config cfg = Config.get();
		String key = p.custom() ? p.code() : p.name();
		cfg.recentEmojis.remove(key);
		cfg.recentEmojis.add(0, key);
		while (cfg.recentEmojis.size() > 20)
			cfg.recentEmojis.remove(cfg.recentEmojis.size() - 1);
		cfg.save();
		emojiSugs.clear();
		eSugDismissedAt = -1;
		setFocused(input);
	}

	/** ":name:" of picked server emojis -> "<:name:id>". */
	private String applyCustomEmojis(String text) {
		for (Map.Entry<String, String> e : customEmojiCodes.entrySet())
			text = text.replace(":" + e.getKey() + ":", e.getValue());
		return text;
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
		ctx.drawText(textRenderer, shots.isEmpty() ? "No screenshots yet (F2)" : "Screenshots", bx + 4, y0 + 4, MUTED, false);
		String browse = "Browse files...";
		smallButton(ctx, bx + w - textRenderer.getWidth(browse) - 10, y0 + 2, browse, mouseX, mouseY, this::browseFile);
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

	/** Windows' "Open" window (runs beside the game so it doesn't freeze it). Any file up to 10 MB. */
	private void browseFile() {
		shotPicker = false;
		attachmentStatus = "Pick a file in the window that opened...";
		attachment = null;
		Thread t = new Thread(() -> {
			File f = dev.adyzs0.igdiscord.util.FileTools.pickFile();
			PastedImage p = f == null ? null : PastedImage.anyFile(f);
			MinecraftClient.getInstance().execute(() -> {
				attachment = p;
				attachmentStatus = f == null ? null : p == null ? "Couldn't read that file (10 MB max)" : null;
				setFocused(input);
			});
		}, "IGD file picker");
		t.setDaemon(true);
		t.start();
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
		String text = Emojis.fromShortcodes(applyCustomEmojis(applyMentions(input.getText().trim())));
		actionError = null;
		if (editing != null) { // save the edit
			DMessage m = editing;
			DChannel c = open;
			if (text.isEmpty()) { // empty edit = delete, like Discord
				discord.delete(c, m, err -> actionError = err == null ? null : "Couldn't delete: " + err);
			} else if (!text.equals(m.content)) {
				discord.edit(c, m, text, err -> actionError = err == null ? null : "Couldn't edit: " + err);
			}
			cancelEditReply();
			return;
		}
		if (text.isEmpty() && attachment == null)
			return;
		PastedImage img = attachment;
		discord.send(open, text, img == null ? null : img.bytes(), img == null ? null : img.filename(), replyingTo, replyPing);
		replyingTo = null;
		input.setText("");
		chosenMentions.clear();
		customEmojiCodes.clear();
		if (open != null)
			DRAFTS.remove(open.id);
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
		buttons.clear();
		buttons.add(new Btn(0, 0, width, height, () -> {
			viewingImage = null;
			viewerMsg = null;
		}));
		// Copy / Save / Copy link / Close along the bottom.
		String[] labels = {"Copy picture", "Save to Downloads", "Copy link", "Close"};
		int total = 0;
		for (String l : labels)
			total += textRenderer.getWidth(l) + 12;
		int bx = (width - total) / 2, by = height - 20;
		int mx = (int) client.mouse.getScaledX(client.getWindow()), my = (int) client.mouse.getScaledY(client.getWindow());
		for (int i = 0; i < labels.length; i++) {
			int idx = i;
			smallButton(ctx, bx, by, labels[i], mx, my, () -> imageAction(img, idx));
			bx += textRenderer.getWidth(labels[i]) + 12;
		}
		if (viewerMsg != null)
			center(ctx, viewerMsg, width / 2, by - 12, viewerMsgOk ? GREEN : RED);
	}

	private String viewerMsg;
	private boolean viewerMsgOk;

	/** 0 copy, 1 save, 2 copy link, 3 close. Copy / save download the full-size picture first. */
	private void imageAction(DMessage.Image img, int what) {
		if (what == 3) {
			viewingImage = null;
			viewerMsg = null;
			return;
		}
		if (what == 2) {
			client.keyboard.setClipboard(img.url());
			viewerMsg = "Link copied";
			viewerMsgOk = true;
			return;
		}
		viewerMsg = "Downloading...";
		viewerMsgOk = true;
		String name = img.filename() != null ? img.filename() : img.url().replaceAll("[?#].*$", "").replaceAll("^.*/", "");
		discord.download(img.url()).whenComplete((bytes, err) -> {
			String msg;
			boolean ok;
			if (bytes == null) {
				msg = "Couldn't download the picture";
				ok = false;
			} else if (what == 0) {
				ok = dev.adyzs0.igdiscord.util.FileTools.copyImage(bytes);
				msg = ok ? "Picture copied - paste it anywhere" : "Couldn't copy the picture";
			} else {
				java.nio.file.Path saved = dev.adyzs0.igdiscord.util.FileTools.save(bytes, name);
				ok = saved != null;
				msg = ok ? "Saved: " + saved.getFileName() + " (in " + saved.getParent().getFileName() + ")" : "Couldn't save the picture";
			}
			boolean fok = ok;
			MinecraftClient.getInstance().execute(() -> {
				viewerMsg = msg;
				viewerMsgOk = fok;
			});
		});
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
		boolean in = loggedIn() && viewingImage == null;
		// Bottom-right corner: resize the window.
		if (click.button() == 0 && in && mx >= wx1 - 8 && mx < wx1 && my >= wy1 - 8 && my < wy1) {
			drag = Drag.RESIZE;
			dragX = (int) mx;
			dragY = (int) my;
			dragW = wx1 - wx0;
			dragH = wy1 - wy0;
			return true;
		}
		// Newest first: things drawn on top (pop-ups, the profile card) get the click.
		if (click.button() == 0)
			for (int i = buttons.size() - 1; i >= 0; i--) {
				Btn b = buttons.get(i);
				if (b.over(mx, my) && b.action() != null) {
					b.action().run();
					return true;
				}
			}
		// Right click: menus (messages, servers).
		if (click.button() == 1 && in)
			for (int i = buttons.size() - 1; i >= 0; i--) {
				Btn b = buttons.get(i);
				if (b.over(mx, my)) {
					if (b.right() != null) {
						b.right().run();
						return true;
					}
					if (b.action() != null)
						break; // something else is on top here
				}
			}
		// Top bar of the window: drag to move it.
		if (click.button() == 0 && in && messageMenu == null && guildMenu == null && profileUser == null && !searchOpen && !convMenu && reactPopup == null
				&& mx >= wx0 && mx < wx1 && my >= wy0 && my < wy0 + HEAD) {
			drag = Drag.MOVE;
			dragX = (int) mx - wx0;
			dragY = (int) my - wy0;
			return true;
		}
		if (viewingImage != null) {
			viewingImage = null;
			return true;
		}
		// Click outside a picker closes it.
		if (emojiPicker || shotPicker) {
			shotPicker = false;
			if (emojiPicker)
				closeEmojiPicker();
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
		else if (pane == Pane.MENTIONS)
			mentionsScroll -= verticalAmount * LINE * 3;
		else if (!chatShown())
			paneScroll -= verticalAmount * LINE * 3;
		else
			chatScroll += verticalAmount * LINE * 3;
		return true;
	}

	private boolean ctrlDown() {
		long w = MinecraftClient.getInstance().getWindow().getHandle();
		return GLFW.glfwGetKey(w, GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS || GLFW.glfwGetKey(w, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS;
	}

	/** A text box (message, token, search, add friend, emoji search) is showing and has the cursor. */
	private boolean typingInBox() {
		return getFocused() instanceof TextFieldWidget box && box.visible && box.isFocused();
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
		if ((emojiPicker || shotPicker) && key == GLFW.GLFW_KEY_ESCAPE) {
			shotPicker = false;
			if (emojiPicker)
				closeEmojiPicker();
			return true;
		}
		// Emoji picker search: Enter picks the first match.
		if (emojiPicker && getFocused() == emojiField && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
			String q = emojiField.getText().trim().toLowerCase(Locale.ROOT).replace(":", "");
			for (PickItem p : allEmojis())
				if (!q.isEmpty() && p.name().toLowerCase(Locale.ROOT).contains(q)) {
					useEmoji(p);
					if (emojiPicker)
						closeEmojiPicker();
					break;
				}
			return true;
		}
		// Emoji suggestions (":fi"): arrows, Tab / Enter, Esc.
		if (!emojiSugs.isEmpty() && loggedIn()) {
			switch (key) {
				case GLFW.GLFW_KEY_UP -> {
					eSugIndex = Math.floorMod(eSugIndex - 1, emojiSugs.size());
					return true;
				}
				case GLFW.GLFW_KEY_DOWN -> {
					eSugIndex = Math.floorMod(eSugIndex + 1, emojiSugs.size());
					return true;
				}
				case GLFW.GLFW_KEY_TAB, GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
					applyEmojiSuggestion(emojiSugs.get(eSugIndex));
					return true;
				}
				case GLFW.GLFW_KEY_ESCAPE -> {
					eSugDismissedAt = eSugStart;
					emojiSugs.clear();
					return true;
				}
				default -> {
				}
			}
		}
		if (profileUser != null && key == GLFW.GLFW_KEY_ESCAPE) {
			profileUser = null;
			return true;
		}
		if (messageMenu != null && key == GLFW.GLFW_KEY_ESCAPE) {
			messageMenu = null;
			return true;
		}
		if (guildMenu != null && key == GLFW.GLFW_KEY_ESCAPE) {
			guildMenu = null;
			return true;
		}
		if ((convMenu || reactPopup != null) && key == GLFW.GLFW_KEY_ESCAPE) {
			convMenu = false;
			reactPopup = null;
			return true;
		}
		// Message search: Enter searches.
		if (pane == Pane.SEARCH && loggedIn() && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
			runSearch(false);
			return true;
		}
		// Server search: Enter goes to the first match, Esc closes it.
		if (searchOpen && loggedIn()) {
			if (key == GLFW.GLFW_KEY_ESCAPE) {
				searchOpen = false;
				updateFocus();
				return true;
			}
			if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
				List<DGuild> r = searchResults();
				searchOpen = false;
				if (!r.isEmpty())
					selectGuild(r.get(0));
				updateFocus();
				return true;
			}
			return super.keyPressed(input);
		}
		// Friends -> Add: Enter sends the request.
		if (pane == Pane.FRIENDS && friendTab == 3 && loggedIn() && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
			sendFriendRequest();
			return true;
		}
		if ((editing != null || replyingTo != null) && key == GLFW.GLFW_KEY_ESCAPE && suggestions.isEmpty()) {
			cancelEditReply();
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
		if (!chatShown() && key == GLFW.GLFW_KEY_ESCAPE && loggedIn()) {
			setPane(Pane.CHAT);
			return true;
		}
		// Alt+Up / Alt+Down: previous / next chat in the list.
		if (loggedIn() && altDown() && (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN)) {
			stepChat(key == GLFW.GLFW_KEY_UP ? -1 : 1);
			return true;
		}
		if (!loggedIn()) {
			if (qr != null && key == GLFW.GLFW_KEY_ESCAPE) { // back to the token box
				stopQr();
				return true;
			}
			if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
				doLogin();
				return true;
			}
			return super.keyPressed(input);
		}
		if (open != null && chatShown()) {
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
			if (key == GLFW.GLFW_KEY_UP && !altDown() && editLast())
				return true;
			if (key == GLFW.GLFW_KEY_PAGE_DOWN) {
				chatScroll -= (msgBottom() - msgTop()) * 0.8;
				return true;
			}
		}
		// The open key closes the window again - but only when you're not typing in a box (then it's just a letter).
		if (dev.adyzs0.igdiscord.IgDiscord.openKey.matchesKey(input) && !typingInBox()) {
			close();
			return true;
		}
		return super.keyPressed(input);
	}
}
