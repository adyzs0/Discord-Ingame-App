package dev.adyzs0.igdiscord.ui;

import dev.adyzs0.igdiscord.Config;
import dev.adyzs0.igdiscord.net.DChannel;
import dev.adyzs0.igdiscord.net.DGuild;
import dev.adyzs0.igdiscord.net.DMessage;
import dev.adyzs0.igdiscord.net.Discord;
import dev.adyzs0.igdiscord.util.RemoteImages;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;

import java.util.ArrayList;
import java.util.List;

/**
 * Glass pop-ups for new messages and calls, drawn by the mod itself (over the game and over menus) so you can pick
 * the corner and how long they stay (Settings -> Notifications). Up to 3 at once; newer ones push older ones along.
 */
public final class Notify {
	private static final int W = 220, H = 38, MAX = 3, SLIDE_MS = 180;
	private static final List<Notify> ACTIVE = new ArrayList<>();

	private final String title, text, iconUrl;
	private final int accent;
	private final long start = System.currentTimeMillis();

	private Notify(String title, String text, String iconUrl, int accent) {
		this.title = title;
		this.text = text;
		this.iconUrl = iconUrl;
		this.accent = accent;
	}

	/** A new message: only if pop-ups are on for that kind of chat and the chat isn't muted. */
	public static void message(DChannel c, DMessage m) {
		Config cfg = Config.get();
		if (!cfg.notifications || c.muted)
			return;
		if (c.isGuild()) {
			if (!cfg.notifyServers) // server messages only arrive here when they mention you
				return;
		} else if (c.isGroup()) {
			if (!cfg.notifyGroups)
				return;
			if (cfg.groupMentionsOnly) {
				var me = Discord.INSTANCE.store.me;
				if (me == null || !(m.content.contains("<@" + me.id + ">") || m.content.contains("<@!" + me.id + ">")))
					return;
			}
		} else if (!cfg.notifyDMs) {
			return;
		}
		DGuild g = c.isGuild() ? Discord.INSTANCE.store.guilds.get(c.guildId) : null;
		String who = m.author == null ? "Someone" : g != null ? g.nameOf(m.author) : m.author.name();
		String title = c.isGuild() ? who + " in #" + c.title() : c.isGroup() ? who + " in " + c.title() : who;
		String body = m.systemText() != null ? m.systemText() : m.content.isEmpty() && !m.images.isEmpty() ? "sent a picture"
				: m.content.isEmpty() && !m.files.isEmpty() ? "sent a file" : m.content;
		show(new Notify(title, body, m.author != null ? m.author.avatarUrl() : c.iconUrl(), 0xFF5865F2));
	}

	public static void call(DChannel c) {
		if (c.muted)
			return;
		show(new Notify("Incoming call", c.title() + " is calling - answer on your phone or PC", c.iconUrl(), 0xFF23A55A));
	}

	/** Settings -> "Test pop-up". */
	public static void test() {
		show(new Notify("In-Game Discord", "This is how pop-ups look here", null, 0xFF5865F2));
	}

	private static void show(Notify n) {
		ACTIVE.add(0, n);
		while (ACTIVE.size() > MAX)
			ACTIVE.remove(ACTIVE.size() - 1);
		Chime.play();
	}

	/** Draws the pop-ups in the chosen corner. Called for the in-game HUD and after any menu is drawn. */
	public static void renderAll(DrawContext ctx) {
		if (ACTIVE.isEmpty())
			return;
		MinecraftClient mc = MinecraftClient.getInstance();
		Config cfg = Config.get();
		long now = System.currentTimeMillis(), life = Math.max(2, Math.min(30, cfg.hudSeconds)) * 1000L;
		ACTIVE.removeIf(n -> now - n.start > life + SLIDE_MS);
		int sw = mc.getWindow().getScaledWidth(), sh = mc.getWindow().getScaledHeight();
		int corner = Math.floorMod(cfg.hudCorner, 4); // 0 top right, 1 top left, 2 bottom right, 3 bottom left
		boolean right = corner == 0 || corner == 2, bottom = corner >= 2;
		TextRenderer tr = mc.textRenderer;
		int slot = 0;
		for (Notify n : new ArrayList<>(ACTIVE)) {
			long age = now - n.start;
			// Slide in from the side, slide out at the end.
			float in = Math.min(1f, age / (float) SLIDE_MS), out = Math.min(1f, Math.max(0f, (life + SLIDE_MS - age) / (float) SLIDE_MS));
			float t = Math.min(in, out);
			t = 1 - (1 - t) * (1 - t);
			int hidden = Math.round((W + 8) * (1 - t));
			int x = right ? sw - W - 6 + hidden : 6 - hidden;
			int y = bottom ? sh - 6 - H - slot * (H + 4) : 6 + slot * (H + 4);
			float progress = (float) Math.max(0, Math.min(1, 1 - age / (double) life));
			ctx.getMatrices().pushMatrix();
			ctx.getMatrices().translate(x, y);
			n.draw(ctx, tr, progress);
			ctx.getMatrices().popMatrix();
			slot++;
		}
	}

	private void draw(DrawContext ctx, TextRenderer tr, float progress) {
		// Dark glass card: rounded corners, faint light edge, soft top sheen, accent strip.
		Glass.panel(ctx, 0, 0, W, H, 0xE0101115);
		ctx.fillGradient(1, 1, W - 1, H / 2, 0x14FFFFFF, 0x00FFFFFF);
		Glass.edge(ctx, 0, 0, W, H, 0x30FFFFFF);
		ctx.fill(2, 4, 4, H - 4, accent);
		int size = 24, scale = RemoteImages.guiScale(), ix = 9, iy = (H - size) / 2;
		RemoteImages.Loaded icon = iconUrl == null ? null : RemoteImages.get(iconUrl, size * scale, size * scale);
		if (icon != null)
			ctx.drawTexture(RenderPipelines.GUI_TEXTURED, icon.id(), ix, iy, 0f, 0f, size, size, icon.width(), icon.height(), icon.width(), icon.height());
		else
			Glass.panel(ctx, ix, iy, ix + size, iy + size, accent);
		Glass.roundCorners(ctx, ix, iy, ix + size, iy + size, 0xE0101115);
		int tx = ix + size + 7, max = W - tx - 8;
		String when = "now";
		int ww = tr.getWidth(when);
		ctx.drawText(tr, tr.trimToWidth(title, max - ww - 6), tx, 8, 0xFFFFFFFF, false);
		ctx.drawText(tr, when, W - 8 - ww, 8, 0xFF80848E, false);
		String body = text.replace('\n', ' ');
		if (tr.getWidth(body) > max)
			body = tr.trimToWidth(body, max - tr.getWidth("...")) + "...";
		ctx.drawText(tr, body, tx, 21, 0xFFB5BAC1, false);
		// Time left
		ctx.fill(6, H - 3, W - 6, H - 2, 0x18FFFFFF);
		ctx.fill(6, H - 3, 6 + Math.round((W - 12) * progress), H - 2, (accent & 0x00FFFFFF) | 0xA0000000);
	}
}
