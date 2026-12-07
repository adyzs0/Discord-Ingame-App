package dev.adyzs0.igdiscord.ui;

import net.minecraft.client.gui.DrawContext;

/** Drawing bits for the dark glass look: rounded translucent panels with a faint light edge. */
final class Glass {
	private Glass() {
	}

	/** Filled rectangle with 1px rounded corners. */
	static void panel(DrawContext ctx, int x0, int y0, int x1, int y1, int color) {
		ctx.fill(x0 + 1, y0, x1 - 1, y1, color);
		ctx.fill(x0, y0 + 1, x0 + 1, y1 - 1, color);
		ctx.fill(x1 - 1, y0 + 1, x1, y1 - 1, color);
	}

	/** 1px outline that skips the corner pixels (matches {@link #panel}). */
	static void edge(DrawContext ctx, int x0, int y0, int x1, int y1, int color) {
		ctx.fill(x0 + 1, y0, x1 - 1, y0 + 1, color);
		ctx.fill(x0 + 1, y1 - 1, x1 - 1, y1, color);
		ctx.fill(x0, y0 + 1, x0 + 1, y1 - 1, color);
		ctx.fill(x1 - 1, y0 + 1, x1, y1 - 1, color);
	}

	/** Paints the corner pixels of a square picture with the background colour, so it looks rounded. */
	static void roundCorners(DrawContext ctx, int x0, int y0, int x1, int y1, int bg) {
		ctx.fill(x0, y0, x0 + 2, y0 + 1, bg);
		ctx.fill(x0, y0 + 1, x0 + 1, y0 + 2, bg);
		ctx.fill(x1 - 2, y0, x1, y0 + 1, bg);
		ctx.fill(x1 - 1, y0 + 1, x1, y0 + 2, bg);
		ctx.fill(x0, y1 - 1, x0 + 2, y1, bg);
		ctx.fill(x0, y1 - 2, x0 + 1, y1 - 1, bg);
		ctx.fill(x1 - 2, y1 - 1, x1, y1, bg);
		ctx.fill(x1 - 1, y1 - 2, x1, y1 - 1, bg);
	}
}
