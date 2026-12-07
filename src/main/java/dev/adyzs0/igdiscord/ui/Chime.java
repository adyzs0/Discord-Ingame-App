package dev.adyzs0.igdiscord.ui;

import dev.adyzs0.igdiscord.Config;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.util.Identifier;

import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.LineEvent;
import java.io.BufferedInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The message sound: the mod's own chime, played through the game's sound system (so it follows the master volume),
 * or your own {@code config/igdiscord/notification.wav} if you put one there.
 */
public final class Chime {
	private static final SoundEvent NOTIFY = SoundEvent.of(Identifier.of("igdiscord", "notify"));
	private static long last;

	private Chime() {
	}

	public static void play() {
		if (!Config.get().sound)
			return;
		long now = System.currentTimeMillis();
		if (now - last < 600)
			return; // a burst of messages: one sound
		last = now;
		preview();
	}

	/** Plays the sound now (also used by the settings to try the volume). */
	public static void preview() {
		Config cfg = Config.get();
		float vol = Math.max(0f, Math.min(1f, cfg.soundVolume));
		Path custom = Config.dir().resolve("notification.wav");
		if (Files.isRegularFile(custom)) {
			float master = MinecraftClient.getInstance().options.getSoundVolume(SoundCategory.MASTER);
			Thread t = new Thread(() -> playWav(custom, vol * master), "Sound playback");
			t.setDaemon(true);
			t.start();
			return;
		}
		MinecraftClient.getInstance().getSoundManager().play(PositionedSoundInstance.ui(NOTIFY, 1f, vol));
	}

	private static void playWav(Path file, float volume) {
		try (InputStream in = new BufferedInputStream(Files.newInputStream(file));
			 AudioInputStream audio = AudioSystem.getAudioInputStream(in)) {
			Clip clip = AudioSystem.getClip();
			clip.open(audio);
			if (clip.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
				FloatControl gain = (FloatControl) clip.getControl(FloatControl.Type.MASTER_GAIN);
				float db = volume <= 0.0001f ? gain.getMinimum() : (float) (20 * Math.log10(volume));
				gain.setValue(Math.max(gain.getMinimum(), Math.min(gain.getMaximum(), db)));
			}
			clip.addLineListener(e -> {
				if (e.getType() == LineEvent.Type.STOP)
					clip.close();
			});
			clip.start();
		} catch (Throwable ignored) {
			// Unreadable file: fall back to the built-in chime.
			MinecraftClient mc = MinecraftClient.getInstance();
			mc.execute(() -> mc.getSoundManager().play(PositionedSoundInstance.ui(NOTIFY, 1f, volume)));
		}
	}
}
