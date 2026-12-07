package dev.adyzs0.igdiscord.ui;

import dev.adyzs0.igdiscord.Config;
import dev.adyzs0.igdiscord.net.DChannel;
import dev.adyzs0.igdiscord.net.DMessage;
import dev.adyzs0.igdiscord.util.RemoteImages;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.toast.Toast;
import net.minecraft.client.toast.ToastManager;
import net.minecraft.sound.SoundEvents;

/** Small pop-ups in the corner: a new message, or an incoming call. */
public final class Notify implements Toast {
	private static final int W = 200, H = 34;

	private final String title, text, iconUrl;
	private final int accent;
	private long start = -1;
	private Visibility visibility = Visibility.SHOW;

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
		if (Config.get().sound)
			mc.getSoundManager().play(PositionedSoundInstance.ui(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 1.8f, 0.35f));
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
		visibility = time - start < 5000 * manager.getNotificationDisplayTimeMultiplier() ? Visibility.SHOW : Visibility.HIDE;
	}

	@Override
	public void draw(DrawContext ctx, TextRenderer tr, long startTime) {
		ctx.fill(0, 0, W, H, 0xF0111214);
		ctx.fill(0, 0, 2, H, accent);
		int size = 22, scale = RemoteImages.guiScale();
		RemoteImages.Loaded icon = RemoteImages.get(iconUrl, size * scale, size * scale);
		if (icon != null)
			ctx.drawTexture(RenderPipelines.GUI_TEXTURED, icon.id(), 7, 6, 0f, 0f, size, size, icon.width(), icon.height(), icon.width(), icon.height());
		else
			ctx.fill(7, 6, 7 + size, 6 + size, 0xFF2B2D31);
		int tx = 7 + size + 6, max = W - tx - 6;
		ctx.drawText(tr, tr.trimToWidth(title, max), tx, 7, 0xFFFFFFFF, false);
		String body = text.replace('\n', ' ');
		if (tr.getWidth(body) > max)
			body = tr.trimToWidth(body, max - tr.getWidth("...")) + "...";
		ctx.drawText(tr, body, tx, 19, 0xFFB5BAC1, false);
	}
}
