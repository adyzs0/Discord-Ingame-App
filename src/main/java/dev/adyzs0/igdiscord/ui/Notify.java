package dev.adyzs0.igdiscord.ui;

import dev.adyzs0.igdiscord.Config;
import dev.adyzs0.igdiscord.net.DChannel;
import dev.adyzs0.igdiscord.net.DMessage;
import dev.adyzs0.igdiscord.util.RemoteImages;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.toast.Toast;
import net.minecraft.client.toast.ToastManager;

/** Glass pop-ups in the corner: a new message, or an incoming call. */
public final class Notify implements Toast {
	private static final int W = 220, H = 38, SHOW_MS = 5000;

	private final String title, text, iconUrl;
	private final int accent;
	private long start = -1, shown;
	private Visibility visibility = Visibility.SHOW;
	private float progress = 1f;

	private Notify(String title, String text, String iconUrl, int accent) {
		this.title = title;
		this.text = text;
		this.iconUrl = iconUrl;
		this.accent = accent;
	}

	public static void message(DChannel c, DMessage m) {
		if (!Config.get().notifications)
			return;
		String who = m.author == null ? "Someone" : m.author.name();
		String title = c.isGuild() ? who + " in #" + c.title() : c.isGroup() ? who + " in " + c.title() : who;
		String body = m.systemText() != null ? m.systemText() : m.content.isEmpty() && !m.images.isEmpty() ? "sent a picture" : m.content;
		show(new Notify(title, body, m.author != null ? m.author.avatarUrl() : c.iconUrl(), 0xFF5865F2));
	}

	public static void call(DChannel c) {
		show(new Notify("Incoming call", c.title() + " is calling - answer on your phone or PC", c.iconUrl(), 0xFF23A55A));
	}

	private static void show(Notify n) {
		MinecraftClient mc = MinecraftClient.getInstance();
		mc.getToastManager().add(n);
		Chime.play();
	}

	@Override
	public int getWidth() {
		return W;
	}

	@Override
	public int getHeight() {
		return H;
	}

	@Override
	public Visibility getVisibility() {
		return visibility;
	}

	@Override
	public void update(ToastManager manager, long time) {
		if (start < 0)
			start = time;
		double total = SHOW_MS * manager.getNotificationDisplayTimeMultiplier();
		shown = time - start;
		visibility = shown < total ? Visibility.SHOW : Visibility.HIDE;
		progress = (float) Math.max(0, Math.min(1, 1 - shown / total));
	}

	@Override
	public void draw(DrawContext ctx, TextRenderer tr, long startTime) {
		// Dark glass card: rounded corners, faint light edge, soft top sheen, accent strip.
		Glass.panel(ctx, 0, 0, W, H, 0xE0101115);
		ctx.fillGradient(1, 1, W - 1, H / 2, 0x14FFFFFF, 0x00FFFFFF);
		Glass.edge(ctx, 0, 0, W, H, 0x30FFFFFF);
		ctx.fill(2, 4, 4, H - 4, accent);
		int size = 24, scale = RemoteImages.guiScale(), ix = 9, iy = (H - size) / 2;
		RemoteImages.Loaded icon = RemoteImages.get(iconUrl, size * scale, size * scale);
		if (icon != null)
			ctx.drawTexture(RenderPipelines.GUI_TEXTURED, icon.id(), ix, iy, 0f, 0f, size, size, icon.width(), icon.height(), icon.width(), icon.height());
		else
			Glass.panel(ctx, ix, iy, ix + size, iy + size, 0xFF2B2D31);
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
