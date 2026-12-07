package dev.adyzs0.igdiscord.util;

import dev.adyzs0.igdiscord.net.Discord;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Avatars, emojis and pictures from Discord. Downloaded only when they're on screen, shrunk to the size they're
 * shown at (sharp, and small in memory), and at most {@link #MAX} kept - the oldest unused ones are freed.
 */
public final class RemoteImages {
	public record Loaded(Identifier id, int width, int height) {
	}

	private static final int MAX = 120;
	private static final Object FAILED = new Object(), LOADING = new Object();
	private static final Map<String, Object> CACHE = new LinkedHashMap<>(64, 0.75f, true);
	private static final ExecutorService DECODE = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "IGD images");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		return t;
	});
	private static final AtomicInteger COUNTER = new AtomicInteger();

	private RemoteImages() {
	}

	/**
	 * The picture at {@code url} shrunk to fit {@code maxW x maxH} real pixels, or null while it's loading / if it
	 * can't be shown. Game thread only.
	 */
	public static Loaded get(String url, int maxW, int maxH) {
		if (url == null)
			return null;
		String key = url + "#" + maxW + "x" + maxH;
		Object v = CACHE.get(key);
		if (v instanceof Loaded l)
			return l;
		if (v != null)
			return null;
		CACHE.put(key, LOADING);
		Discord.INSTANCE.download(url).whenComplete((bytes, err) -> {
			if (bytes == null) {
				MinecraftClient.getInstance().execute(() -> CACHE.put(key, FAILED));
				return;
			}
			DECODE.execute(() -> {
				NativeImage img = decode(bytes, maxW, maxH);
				MinecraftClient.getInstance().execute(() -> {
					if (img == null) {
						CACHE.put(key, FAILED);
						return;
					}
					Identifier id = Identifier.of("igdiscord", "remote_" + COUNTER.incrementAndGet());
					MinecraftClient.getInstance().getTextureManager().registerTexture(id, new NativeImageBackedTexture(id::toString, img));
					CACHE.put(key, new Loaded(id, img.getWidth(), img.getHeight()));
					trim();
				});
			});
		});
		return null;
	}

	private static void trim() {
		Iterator<Map.Entry<String, Object>> it = CACHE.entrySet().iterator();
		while (CACHE.size() > MAX && it.hasNext()) {
			Map.Entry<String, Object> e = it.next();
			if (e.getValue() == LOADING)
				continue;
			if (e.getValue() instanceof Loaded l)
				MinecraftClient.getInstance().getTextureManager().destroyTexture(l.id());
			it.remove();
		}
	}

	/** Frees the big pictures (when the chat closes, so they don't sit in memory while you play). Avatars stay. */
	public static void clearLarge() {
		CACHE.entrySet().removeIf(e -> {
			if (e.getValue() instanceof Loaded l && l.width() * l.height() > 128 * 128) {
				MinecraftClient.getInstance().getTextureManager().destroyTexture(l.id());
				return true;
			}
			return e.getValue() == FAILED;
		});
	}

	/** A local picture file (screenshots), shrunk like {@link #get}. */
	public static Loaded getFile(java.io.File file, int maxW, int maxH) {
		String key = "file:" + file.getAbsolutePath() + "@" + file.lastModified() + "#" + maxW + "x" + maxH;
		Object v = CACHE.get(key);
		if (v instanceof Loaded l)
			return l;
		if (v != null)
			return null;
		CACHE.put(key, LOADING);
		DECODE.execute(() -> {
			NativeImage img;
			try {
				img = decode(java.nio.file.Files.readAllBytes(file.toPath()), maxW, maxH);
			} catch (Throwable t) {
				img = null;
			}
			NativeImage done = img;
			MinecraftClient.getInstance().execute(() -> {
				if (done == null) {
					CACHE.put(key, FAILED);
					return;
				}
				Identifier id = Identifier.of("igdiscord", "remote_" + COUNTER.incrementAndGet());
				MinecraftClient.getInstance().getTextureManager().registerTexture(id, new NativeImageBackedTexture(id::toString, done));
				CACHE.put(key, new Loaded(id, done.getWidth(), done.getHeight()));
				trim();
			});
		});
		return null;
	}

	public static NativeImage decode(byte[] bytes, int maxW, int maxH) {
		try {
			BufferedImage src = ImageIO.read(new ByteArrayInputStream(bytes));
			if (src == null)
				return null;
			return shrink(src, maxW, maxH);
		} catch (Throwable t) {
			return null;
		}
	}

	/** Box-filter downscale (every output pixel = average of what it covers): sharp, not jaggy. */
	public static NativeImage shrink(BufferedImage src, int maxW, int maxH) {
		int sw = src.getWidth(), sh = src.getHeight();
		float s = Math.min(1f, Math.min(maxW / (float) sw, maxH / (float) sh));
		int w = Math.max(1, Math.round(sw * s)), h = Math.max(1, Math.round(sh * s));
		int[] px = src.getRGB(0, 0, sw, sh, null, 0, sw);
		boolean alpha = src.getColorModel().hasAlpha();
		NativeImage out = new NativeImage(w, h, false);
		double fx = sw / (double) w, fy = sh / (double) h;
		for (int y = 0; y < h; y++) {
			double y0 = y * fy, y1 = y0 + fy;
			int iy0 = (int) y0, iy1 = Math.min(sh, (int) Math.ceil(y1));
			for (int x = 0; x < w; x++) {
				double x0 = x * fx, x1 = x0 + fx;
				int ix0 = (int) x0, ix1 = Math.min(sw, (int) Math.ceil(x1));
				double a = 0, r = 0, g = 0, b = 0, total = 0;
				for (int sy = iy0; sy < iy1; sy++) {
					double wy = Math.min(sy + 1, y1) - Math.max(sy, y0);
					if (wy <= 0)
						continue;
					for (int sx = ix0; sx < ix1; sx++) {
						double wx = Math.min(sx + 1, x1) - Math.max(sx, x0);
						if (wx <= 0)
							continue;
						double wt = wx * wy;
						int c = px[sy * sw + sx];
						double ca = alpha ? ((c >>> 24) & 255) / 255.0 : 1;
						a += ca * wt;
						r += ((c >> 16) & 255) * ca * wt;
						g += ((c >> 8) & 255) * ca * wt;
						b += (c & 255) * ca * wt;
						total += wt;
					}
				}
				if (total <= 0 || a <= 0) {
					out.setColorArgb(x, y, 0);
					continue;
				}
				int oa = (int) Math.round(a / total * 255);
				out.setColorArgb(x, y, oa << 24 | (int) Math.round(r / a) << 16 | (int) Math.round(g / a) << 8 | (int) Math.round(b / a));
			}
		}
		return out;
	}

	public static int guiScale() {
		return Math.max(1, MinecraftClient.getInstance().getWindow().getScaleFactor());
	}
}
