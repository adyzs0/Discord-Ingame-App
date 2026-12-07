package dev.adyzs0.igdiscord.util;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.win32.StdCallLibrary;
import net.minecraft.util.Util;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.Locale;

/**
 * A picture ready to send: from the clipboard (Ctrl+V - what Screenshot Fixer copies, or a picture / file copied
 * anywhere in Windows) or a screenshot file. Big pictures are turned into JPG so they fit Discord's 10 MB limit.
 */
public record PastedImage(byte[] bytes, String filename, int width, int height) {
	private static final int LIMIT = 9_500_000;

	/** Quick check (no reading): is there a picture or file on the clipboard? */
	public static boolean clipboardHasImage() {
		if (Util.getOperatingSystem() != Util.OperatingSystem.WINDOWS)
			return false;
		try {
			return User32.I.IsClipboardFormatAvailable(CF_DIB) || User32.I.IsClipboardFormatAvailable(CF_HDROP);
		} catch (Throwable t) {
			return false;
		}
	}

	/** The picture on the clipboard, or null if there isn't one (Windows only). */
	public static PastedImage fromClipboard() {
		if (Util.getOperatingSystem() != Util.OperatingSystem.WINDOWS)
			return null;
		try {
			if (!User32.I.OpenClipboard(null))
				return null;
			try {
				if (User32.I.IsClipboardFormatAvailable(CF_DIB)) {
					BufferedImage img = readDib(User32.I.GetClipboardData(CF_DIB));
					if (img != null)
						return encode(img, "screenshot");
				}
				if (User32.I.IsClipboardFormatAvailable(CF_HDROP)) {
					Pointer drop = User32.I.GetClipboardData(CF_HDROP);
					if (drop != null && Shell32.I.DragQueryFileW(drop, 0xFFFFFFFF, null, 0) > 0) {
						char[] buf = new char[1024];
						int len = Shell32.I.DragQueryFileW(drop, 0, buf, buf.length);
						if (len > 0)
							return fromFile(new File(new String(buf, 0, len)));
					}
				}
			} finally {
				User32.I.CloseClipboard();
			}
		} catch (Throwable ignored) {
		}
		return null;
	}

	/** A picture file (e.g. from the screenshots folder), or null if it isn't a readable picture. */
	public static PastedImage fromFile(File file) {
		try {
			String name = file.getName();
			String lower = name.toLowerCase(Locale.ROOT);
			if (!(lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".gif")))
				return null;
			byte[] bytes = Files.readAllBytes(file.toPath());
			BufferedImage img = ImageIO.read(file);
			if (img == null)
				return null;
			if (bytes.length <= LIMIT)
				return new PastedImage(bytes, name, img.getWidth(), img.getHeight());
			return encode(img, name.replaceAll("\\.[^.]+$", ""));
		} catch (Throwable t) {
			return null;
		}
	}

	/**
	 * Any file chosen with "Browse files": pictures as above, anything else as it is (width / height 0). Null if it
	 * can't be read or is over Discord's 10 MB limit.
	 */
	public static PastedImage anyFile(File file) {
		PastedImage img = fromFile(file);
		if (img != null)
			return img;
		try {
			if (!file.isFile() || file.length() > FileTools.MAX_UPLOAD)
				return null;
			return new PastedImage(Files.readAllBytes(file.toPath()), file.getName(), 0, 0);
		} catch (Throwable t) {
			return null;
		}
	}

	public boolean isPicture() {
		return width > 0 && height > 0;
	}

	private static PastedImage encode(BufferedImage img, String baseName) throws Exception {
		ByteArrayOutputStream png = new ByteArrayOutputStream();
		ImageIO.write(img, "png", png);
		if (png.size() <= LIMIT)
			return new PastedImage(png.toByteArray(), baseName + ".png", img.getWidth(), img.getHeight());
		// Too big for Discord: high quality JPG instead.
		BufferedImage rgb = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
		rgb.getGraphics().drawImage(img, 0, 0, null);
		ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
		ByteArrayOutputStream jpg = new ByteArrayOutputStream();
		try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(jpg)) {
			writer.setOutput(out);
			ImageWriteParam p = writer.getDefaultWriteParam();
			p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			p.setCompressionQuality(0.9f);
			writer.write(null, new IIOImage(rgb, null, null), p);
		} finally {
			writer.dispose();
		}
		return new PastedImage(jpg.toByteArray(), baseName + ".jpg", img.getWidth(), img.getHeight());
	}

	// ---------------------------------------------------------------- Windows clipboard

	private static final int CF_DIB = 8, CF_HDROP = 15;

	private interface User32 extends StdCallLibrary {
		User32 I = Native.load("user32", User32.class);

		boolean OpenClipboard(Pointer owner);

		boolean CloseClipboard();

		boolean IsClipboardFormatAvailable(int format);

		Pointer GetClipboardData(int format);
	}

	private interface Kernel32 extends StdCallLibrary {
		Kernel32 I = Native.load("kernel32", Kernel32.class);

		Pointer GlobalLock(Pointer mem);

		boolean GlobalUnlock(Pointer mem);

		long GlobalSize(Pointer mem);
	}

	private interface Shell32 extends StdCallLibrary {
		Shell32 I = Native.load("shell32", Shell32.class);

		int DragQueryFileW(Pointer drop, int index, char[] buffer, int size);
	}

	/** Reads a DIB (BITMAPINFOHEADER + pixels) - 24 or 32 bit, top-down or bottom-up. */
	private static BufferedImage readDib(Pointer handle) {
		if (handle == null)
			return null;
		Pointer p = Kernel32.I.GlobalLock(handle);
		if (p == null)
			return null;
		try {
			long size = Kernel32.I.GlobalSize(handle);
			int headerSize = p.getInt(0);
			int w = p.getInt(4), hRaw = p.getInt(8);
			int bits = p.getShort(14) & 0xFFFF;
			int compression = p.getInt(16);
			int colors = p.getInt(32);
			if (w <= 0 || hRaw == 0 || (bits != 24 && bits != 32) || w > 16384 || Math.abs(hRaw) > 16384)
				return null;
			boolean bottomUp = hRaw > 0;
			int h = Math.abs(hRaw);
			int offset = headerSize + (compression == 3 && headerSize == 40 ? 12 : 0) + colors * 4;
			int stride = ((w * bits + 31) / 32) * 4;
			if (offset + (long) stride * h > size)
				return null;
			byte[] data = p.getByteArray(offset, stride * h);
			BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
			int bpp = bits / 8;
			int[] row = new int[w];
			for (int y = 0; y < h; y++) {
				int src = (bottomUp ? h - 1 - y : y) * stride;
				for (int x = 0; x < w; x++) {
					int i = src + x * bpp;
					row[x] = (data[i + 2] & 255) << 16 | (data[i + 1] & 255) << 8 | (data[i] & 255);
				}
				img.setRGB(0, y, w, 1, row, 0, w);
			}
			return img;
		} finally {
			Kernel32.I.GlobalUnlock(handle);
		}
	}
}
