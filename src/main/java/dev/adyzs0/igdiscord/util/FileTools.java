package dev.adyzs0.igdiscord.util;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.win32.StdCallLibrary;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Util;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Files in and out: pick a file to send (Windows' own "Open" window), save a picture from Discord to your Downloads
 * folder, and put a picture on the clipboard so you can paste it anywhere.
 */
public final class FileTools {
	/** Discord's upload limit without Nitro. */
	public static final long MAX_UPLOAD = 10L * 1024 * 1024;

	private FileTools() {
	}

	/** Opens the "Open" window and returns the chosen file, or null. Blocks: call it off the game thread. */
	public static File pickFile() {
		try {
			String start = System.getProperty("user.home", ".") + File.separator;
			String path = TinyFileDialogs.tinyfd_openFileDialog("Send a file to Discord", start, null, null, false);
			return path == null || path.isBlank() ? null : new File(path);
		} catch (Throwable t) {
			return null;
		}
	}

	/** Downloads folder (falls back to the game folder's "downloads"). */
	public static Path downloads() {
		Path home = Path.of(System.getProperty("user.home", "."), "Downloads");
		if (Files.isDirectory(home))
			return home;
		return MinecraftClient.getInstance().runDirectory.toPath().resolve("downloads");
	}

	/** Saves bytes under a free name in Downloads; returns where, or null. */
	public static Path save(byte[] bytes, String name) {
		try {
			Path dir = downloads();
			Files.createDirectories(dir);
			String clean = name == null || name.isBlank() ? "discord-picture.png" : name.replaceAll("[\\\\/:*?\"<>|]", "_");
			String base = clean.contains(".") ? clean.substring(0, clean.lastIndexOf('.')) : clean;
			String ext = clean.contains(".") ? clean.substring(clean.lastIndexOf('.')) : "";
			Path f = dir.resolve(clean);
			for (int i = 1; Files.exists(f) && i < 1000; i++)
				f = dir.resolve(base + " (" + i + ")" + ext);
			Files.write(f, bytes);
			return f;
		} catch (Throwable t) {
			return null;
		}
	}

	/** Puts a picture on the Windows clipboard (paste it in Discord, Paint, ...). Windows only. */
	public static boolean copyImage(byte[] bytes) {
		if (Util.getOperatingSystem() != Util.OperatingSystem.WINDOWS || bytes == null)
			return false;
		try {
			BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes));
			if (img == null)
				return false;
			int w = img.getWidth(), h = img.getHeight();
			int size = 40 + w * h * 4;
			Pointer mem = Kernel32.I.GlobalAlloc(0x0002, size); // GMEM_MOVEABLE
			if (mem == null)
				return false;
			Pointer p = Kernel32.I.GlobalLock(mem);
			// BITMAPINFOHEADER, 32 bit, bottom-up rows
			Memory head = new Memory(40);
			head.clear();
			head.setInt(0, 40);
			head.setInt(4, w);
			head.setInt(8, h);
			head.setShort(12, (short) 1);
			head.setShort(14, (short) 32);
			head.setInt(20, w * h * 4);
			p.write(0, head.getByteArray(0, 40), 0, 40);
			byte[] row = new byte[w * 4];
			int[] argb = new int[w];
			for (int y = 0; y < h; y++) {
				img.getRGB(0, h - 1 - y, w, 1, argb, 0, w);
				for (int x = 0; x < w; x++) {
					int c = argb[x];
					row[x * 4] = (byte) c;
					row[x * 4 + 1] = (byte) (c >> 8);
					row[x * 4 + 2] = (byte) (c >> 16);
					row[x * 4 + 3] = (byte) (c >> 24);
				}
				p.write(40 + (long) y * w * 4, row, 0, row.length);
			}
			Kernel32.I.GlobalUnlock(mem);
			if (!User32.I.OpenClipboard(null))
				return false;
			try {
				User32.I.EmptyClipboard();
				return User32.I.SetClipboardData(8, mem) != null; // CF_DIB; Windows owns the memory now
			} finally {
				User32.I.CloseClipboard();
			}
		} catch (Throwable t) {
			return false;
		}
	}

	private interface User32 extends StdCallLibrary {
		User32 I = Native.load("user32", User32.class);

		boolean OpenClipboard(Pointer owner);

		boolean CloseClipboard();

		boolean EmptyClipboard();

		Pointer SetClipboardData(int format, Pointer mem);
	}

	private interface Kernel32 extends StdCallLibrary {
		Kernel32 I = Native.load("kernel32", Kernel32.class);

		Pointer GlobalAlloc(int flags, long bytes);

		Pointer GlobalLock(Pointer mem);

		boolean GlobalUnlock(Pointer mem);
	}
}
