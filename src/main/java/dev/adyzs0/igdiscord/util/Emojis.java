package dev.adyzs0.igdiscord.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Emojis: Minecraft's font has no colour emojis, so they're drawn as small pictures (Twemoji for normal emojis,
 * Discord's CDN for server emojis). Typing {@code :name:} turns into the emoji when you send.
 */
public final class Emojis {
	/** A piece of a message: plain text, or an emoji picture. */
	public record Piece(String text, String emojiUrl) {
		public boolean isEmoji() {
			return emojiUrl != null;
		}
	}

	/** Shortcode -> emoji. Also the order of the emoji picker. */
	public static final Map<String, String> CODES = new LinkedHashMap<>();

	static {
		String[] list = {
				"joy", "😂", "skull", "💀", "sob", "😭", "fire", "🔥", "heart", "❤️", "thumbsup", "👍", "thumbsdown", "👎",
				"rofl", "🤣", "smile", "😄", "grin", "😁", "sweat_smile", "😅", "laughing", "😆", "wink", "😉", "blush", "😊",
				"slight_smile", "🙂", "upside_down", "🙃", "heart_eyes", "😍", "kissing_heart", "😘", "yum", "😋",
				"sunglasses", "😎", "nerd", "🤓", "thinking", "🤔", "face_with_raised_eyebrow", "🤨", "neutral_face", "😐",
				"expressionless", "😑", "unamused", "😒", "rolling_eyes", "🙄", "grimacing", "😬", "smirk", "😏",
				"pensive", "😔", "cry", "😢", "pleading_face", "🥺", "flushed", "😳", "scream", "😱", "angry", "😠",
				"rage", "😡", "exploding_head", "🤯", "cold_face", "🥶", "hot_face", "🥵", "sleeping", "😴", "zany_face", "🤪",
				"shushing_face", "🤫", "face_with_hand_over_mouth", "🤭", "salute", "🫡", "melting_face", "🫠", "clown", "🤡",
				"cowboy", "🤠", "ghost", "👻", "alien", "👽", "robot", "🤖", "poop", "💩", "eyes", "👀", "pray", "🙏",
				"clap", "👏", "wave", "👋", "ok_hand", "👌", "muscle", "💪", "point_up", "☝️", "v", "✌️", "fingers_crossed", "🤞",
				"middle_finger", "🖕", "handshake", "🤝", "raised_hands", "🙌", "100", "💯", "sparkles", "✨", "star", "⭐",
				"tada", "🎉", "gift", "🎁", "trophy", "🏆", "crown", "👑", "gem", "💎", "moneybag", "💰", "boom", "💥",
				"zap", "⚡", "sweat_drops", "💦", "broken_heart", "💔", "purple_heart", "💜", "blue_heart", "💙",
				"green_heart", "💚", "yellow_heart", "💛", "black_heart", "🖤", "white_heart", "🤍", "white_check_mark", "✅",
				"x", "❌", "warning", "⚠️", "question", "❓", "exclamation", "❗", "speech_balloon", "💬", "zzz", "💤",
				"crossed_swords", "⚔️", "shield", "🛡️", "bow_and_arrow", "🏹", "pick", "⛏️", "axe", "🪓", "bomb", "💣",
				"gun", "🔫", "dagger", "🗡️", "goat", "🐐", "cat", "🐱", "dog", "🐶", "pig", "🐷", "snake", "🐍",
				"apple", "🍎", "cookie", "🍪", "pizza", "🍕", "doughnut", "🍩", "cake", "🍰", "beer", "🍺",
				"video_game", "🎮", "headphones", "🎧", "camera", "📷", "phone", "📱", "computer", "💻", "rocket", "🚀",
				"earth", "🌍", "sun", "☀️", "moon", "🌙", "rainbow", "🌈", "snowflake", "❄️", "ice_cube", "🧊"
		};
		for (int i = 0; i + 1 < list.length; i += 2)
			CODES.put(list[i], list[i + 1]);
	}

	private static final Pattern SHORTCODE = Pattern.compile(":([a-z0-9_+\\-]{1,40}):");
	private static final Pattern CUSTOM = Pattern.compile("<(a?):([A-Za-z0-9_~]{1,32}):(\\d{5,25})>");

	private Emojis() {
	}

	/** {@code :fire:} -> 🔥 (unknown codes stay as typed). */
	public static String fromShortcodes(String text) {
		Matcher m = SHORTCODE.matcher(text);
		StringBuilder out = new StringBuilder();
		while (m.find()) {
			String e = CODES.get(m.group(1));
			m.appendReplacement(out, Matcher.quoteReplacement(e != null ? e : m.group()));
		}
		m.appendTail(out);
		return out.toString();
	}

	/** Twemoji picture for one emoji (e.g. "1f525"). */
	public static String twemojiUrl(String emoji) {
		boolean zwj = emoji.indexOf('‍') >= 0;
		StringBuilder code = new StringBuilder();
		emoji.codePoints().forEach(cp -> {
			if (cp == 0xFE0F && !zwj)
				return;
			if (code.length() > 0)
				code.append('-');
			code.append(Integer.toHexString(cp));
		});
		return "https://cdn.jsdelivr.net/gh/jdecked/twemoji@15.1.0/assets/72x72/" + code + ".png";
	}

	/** Splits text into plain text and emoji pictures. */
	public static List<Piece> split(String text) {
		List<Piece> out = new ArrayList<>();
		StringBuilder plain = new StringBuilder();
		int i = 0, n = text.length();
		while (i < n) {
			// Server emoji <:name:id> / <a:name:id>
			if (text.charAt(i) == '<') {
				Matcher m = CUSTOM.matcher(text).region(i, n);
				if (m.lookingAt()) {
					flush(out, plain);
					out.add(new Piece(":" + m.group(2) + ":", "https://cdn.discordapp.com/emojis/" + m.group(3) + ".png?size=48"));
					i = m.end();
					continue;
				}
			}
			int len = emojiLength(text, i);
			if (len > 0) {
				flush(out, plain);
				String e = text.substring(i, i + len);
				out.add(new Piece(e, twemojiUrl(e)));
				i += len;
				continue;
			}
			plain.append(text.charAt(i));
			i++;
		}
		flush(out, plain);
		return out;
	}

	private static void flush(List<Piece> out, StringBuilder plain) {
		if (plain.length() > 0) {
			out.add(new Piece(plain.toString(), null));
			plain.setLength(0);
		}
	}

	private static boolean isPictographic(int cp) {
		return (cp >= 0x1F300 && cp <= 0x1FAFF) || (cp >= 0x1F000 && cp <= 0x1F2FF) || (cp >= 0x2600 && cp <= 0x27BF)
				|| (cp >= 0x2B00 && cp <= 0x2BFF) || (cp >= 0x2300 && cp <= 0x23FF) || cp == 0x203C || cp == 0x2049
				|| cp == 0x2122 || cp == 0x2139 || (cp >= 0x2194 && cp <= 0x21AA) || cp == 0x3030 || cp == 0x303D
				|| cp == 0x3297 || cp == 0x3299 || cp == 0x00A9 || cp == 0x00AE;
	}

	/** Length (in chars) of the emoji starting at {@code i}, or 0 if there's none. */
	private static int emojiLength(String s, int i) {
		int n = s.length();
		int cp = s.codePointAt(i);
		int j = i + Character.charCount(cp);
		// Keycaps: 1️⃣ #️⃣
		if ((cp >= '0' && cp <= '9') || cp == '#' || cp == '*') {
			int k = j;
			if (k < n && s.charAt(k) == '️')
				k++;
			return k < n && s.charAt(k) == '⃣' ? k + 1 - i : 0;
		}
		// Flags: two regional indicator letters
		if (cp >= 0x1F1E6 && cp <= 0x1F1FF) {
			if (j < n) {
				int cp2 = s.codePointAt(j);
				if (cp2 >= 0x1F1E6 && cp2 <= 0x1F1FF)
					return j + Character.charCount(cp2) - i;
			}
			return 0;
		}
		if (!isPictographic(cp))
			return 0;
		// Old symbols (★, ©, arrows ...) are only emojis when followed by the emoji marker FE0F.
		if (cp < 0x1F000 && !(j < n && s.charAt(j) == '️'))
			return 0;
		while (j < n) {
			int next = s.codePointAt(j);
			if (next == 0xFE0F || next == 0x20E3 || (next >= 0x1F3FB && next <= 0x1F3FF)) {
				j += Character.charCount(next);
			} else if (next == 0x200D && j + 1 < n) { // joined emoji (👨‍👩‍👧, 🏳️‍🌈 ...)
				int after = s.codePointAt(j + 1);
				if (!isPictographic(after))
					break;
				j += 1 + Character.charCount(after);
			} else {
				break;
			}
		}
		return j - i;
	}
}
