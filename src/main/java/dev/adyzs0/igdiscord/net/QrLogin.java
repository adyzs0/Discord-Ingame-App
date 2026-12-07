package dev.adyzs0.igdiscord.net;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.MinecraftClient;

import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.spec.MGF1ParameterSpec;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * "Log in with QR code" - the same thing discord.com's login page does. A fresh RSA key is made for each code; you
 * scan the code with the Discord app on your phone and confirm there; Discord then sends the login token to this PC,
 * encrypted so only this key can read it. No password or token is typed anywhere.
 */
public final class QrLogin {
	public enum State {CONNECTING, WAITING, SCANNED, LOGGING_IN, DONE, FAILED}

	private static final String GATEWAY = "wss://remote-auth-gateway.discord.gg/?v=2";
	private static final String API = "https://discord.com/api/v10";

	public volatile State state = State.CONNECTING;
	/** Text the QR code holds (https://discord.com/ra/...), once ready. */
	public volatile String qrText;
	/** Who scanned it (shown while you confirm on your phone). */
	public volatile String userName, userAvatarUrl;
	public volatile String error;

	private final Consumer<String> onToken;
	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
	private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "IGD QR login");
		t.setDaemon(true);
		return t;
	});
	private KeyPair keys;
	private WebSocket socket;
	private ScheduledFuture<?> heartbeat;
	private volatile boolean acked = true, closed;

	/** {@code onToken} runs on the game thread with the token when the login worked. */
	public QrLogin(Consumer<String> onToken) {
		this.onToken = onToken;
	}

	public void start() {
		try {
			KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
			gen.initialize(2048);
			keys = gen.generateKeyPair();
		} catch (Exception e) {
			fail("Couldn't make a key");
			return;
		}
		http.newWebSocketBuilder()
				.header("Origin", "https://discord.com")
				.connectTimeout(Duration.ofSeconds(15))
				.buildAsync(URI.create(GATEWAY), new Listener())
				.whenComplete((ws, err) -> {
					if (err != null)
						fail("Can't reach Discord");
					else
						socket = ws;
				});
	}

	/** Stops everything (the code on screen stops working). */
	public void cancel() {
		closed = true;
		if (heartbeat != null)
			heartbeat.cancel(false);
		if (socket != null)
			try {
				socket.abort();
			} catch (Exception ignored) {
			}
		timer.shutdownNow();
	}

	private void fail(String why) {
		if (state == State.DONE)
			return;
		error = why;
		state = State.FAILED;
		cancel();
	}

	private void send(String json) {
		WebSocket ws = socket;
		if (ws != null && !closed)
			synchronized (this) {
				try {
					ws.sendText(json, true).get(5, TimeUnit.SECONDS);
				} catch (Exception ignored) {
				}
			}
	}

	private byte[] decrypt(String base64) throws Exception {
		Cipher c = Cipher.getInstance("RSA/ECB/OAEPPadding");
		c.init(Cipher.DECRYPT_MODE, keys.getPrivate(),
				new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));
		return c.doFinal(Base64.getDecoder().decode(base64));
	}

	private static String b64url(byte[] b) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
	}

	private void handle(JsonObject o) throws Exception {
		String op = Json.str(o, "op");
		if (op == null)
			return;
		switch (op) {
			case "hello" -> {
				long interval = o.get("heartbeat_interval").getAsLong();
				heartbeat = timer.scheduleAtFixedRate(() -> {
					if (!acked) {
						fail("Lost the connection - try again");
						return;
					}
					acked = false;
					send("{\"op\":\"heartbeat\"}");
				}, (long) (interval * Math.random()), interval, TimeUnit.MILLISECONDS);
				JsonObject init = new JsonObject();
				init.addProperty("op", "init");
				init.addProperty("encoded_public_key", Base64.getEncoder().encodeToString(keys.getPublic().getEncoded()));
				sendWhenReady(init.toString());
			}
			case "heartbeat_ack" -> acked = true;
			case "nonce_proof" -> {
				JsonObject proof = new JsonObject();
				proof.addProperty("op", "nonce_proof");
				proof.addProperty("nonce", b64url(decrypt(Json.str(o, "encrypted_nonce"))));
				send(proof.toString());
			}
			case "pending_remote_init" -> {
				String fp = Json.str(o, "fingerprint");
				String mine = b64url(MessageDigest.getInstance("SHA-256").digest(keys.getPublic().getEncoded()));
				if (fp == null || !fp.equals(mine)) {
					fail("Discord sent an unexpected code - try again");
					return;
				}
				qrText = "https://discord.com/ra/" + fp;
				state = State.WAITING;
			}
			case "pending_ticket" -> {
				String[] p = new String(decrypt(Json.str(o, "encrypted_user_payload")), StandardCharsets.UTF_8).split(":", 4);
				if (p.length == 4) {
					userName = p[3];
					userAvatarUrl = "0".equals(p[2]) ? null : "https://cdn.discordapp.com/avatars/" + p[0] + "/" + p[2] + ".png?size=64";
				}
				state = State.SCANNED;
			}
			case "pending_login" -> {
				state = State.LOGGING_IN;
				exchange(Json.str(o, "ticket"));
			}
			case "cancel" -> fail("Login was cancelled on your phone");
			default -> {
			}
		}
	}

	/** The socket from buildAsync may arrive a moment after "hello": wait for it briefly. */
	private void sendWhenReady(String json) {
		for (int i = 0; i < 50 && socket == null && !closed; i++)
			try {
				Thread.sleep(20);
			} catch (InterruptedException e) {
				return;
			}
		send(json);
	}

	/** Swaps the one-time ticket for the (encrypted) token. */
	private void exchange(String ticket) {
		JsonObject body = new JsonObject();
		body.addProperty("ticket", ticket);
		HttpRequest req = HttpRequest.newBuilder(URI.create(API + "/users/@me/remote-auth/login"))
				.timeout(Duration.ofSeconds(20))
				.header("Content-Type", "application/json")
				.header("User-Agent", "InGameDiscord (Minecraft mod)")
				.POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
		http.sendAsync(req, HttpResponse.BodyHandlers.ofString()).whenComplete((res, err) -> {
			if (err != null) {
				fail("Can't reach Discord");
				return;
			}
			try {
				JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject();
				if (res.statusCode() >= 300 || !o.has("encrypted_token")) {
					fail(res.body().contains("captcha") ? "Discord wants a captcha for this login - use the token box instead"
							: o.has("message") ? o.get("message").getAsString() : "Discord said no (" + res.statusCode() + ")");
					return;
				}
				String token = new String(decrypt(Json.str(o, "encrypted_token")), StandardCharsets.UTF_8);
				state = State.DONE;
				cancel();
				MinecraftClient.getInstance().execute(() -> onToken.accept(token));
			} catch (Exception e) {
				fail("Couldn't read Discord's answer");
			}
		});
	}

	private final class Listener implements WebSocket.Listener {
		private final StringBuilder buffer = new StringBuilder();

		@Override
		public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
			buffer.append(data);
			if (last) {
				String msg = buffer.toString();
				buffer.setLength(0);
				if (socket == null)
					socket = ws;
				try {
					handle(JsonParser.parseString(msg).getAsJsonObject());
				} catch (Exception e) {
					fail("Something went wrong - try again");
				}
			}
			ws.request(1);
			return null;
		}

		@Override
		public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
			if (state != State.DONE && state != State.LOGGING_IN && !closed)
				fail(code == 4003 ? "The code expired" : "Discord closed the login (" + code + ")");
			return null;
		}

		@Override
		public void onError(WebSocket ws, Throwable error) {
			if (state != State.DONE && state != State.LOGGING_IN)
				fail("Lost the connection - try again");
		}
	}
}
