package dev.adyzs0.igdiscord.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import net.minecraft.client.MinecraftClient;

import java.io.ByteArrayOutputStream;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * The connection to Discord: one WebSocket (the "gateway") for live messages, plus normal web requests for loading
 * history and sending. Uses Java's built-in HTTP client, so nothing extra is bundled and it idles at almost no
 * CPU / memory. From servers only the parts the chat shows are kept (names, icons, roles, text channels); emojis,
 * stickers, presences etc. are dropped as soon as they arrive.
 */
public final class Discord {
	public enum Status {OFFLINE, CONNECTING, ONLINE, BAD_TOKEN}

	private static final String API = "https://discord.com/api/v10";
	private static final String GATEWAY = "wss://gateway.discord.gg/?v=10&encoding=json";

	public static final Discord INSTANCE = new Discord();

	public final Store store = new Store();
	private final HttpClient http = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(10))
			.executor(Executors.newFixedThreadPool(2, daemon("IGD net")))
			.build();
	private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(daemon("IGD timer"));

	private volatile Status status = Status.OFFLINE;
	private volatile String token;
	private volatile String error;
	private WebSocket socket;
	private ScheduledFuture<?> heartbeat;
	private volatile boolean acked = true;
	private volatile int seq = -1;
	private volatile String sessionId, resumeUrl;
	private volatile boolean wantOnline;
	private int retries;
	/** Bumped on every (re)connect so callbacks from an old socket are ignored. */
	private volatile int generation;

	private Discord() {
	}

	private static java.util.concurrent.ThreadFactory daemon(String name) {
		return r -> {
			Thread t = new Thread(r, name);
			t.setDaemon(true);
			t.setPriority(Thread.MIN_PRIORITY);
			return t;
		};
	}

	public Status status() {
		return status;
	}

	public String error() {
		return error;
	}

	public boolean hasToken() {
		return token != null;
	}

	// ---------------------------------------------------------------- connect / disconnect

	public synchronized void login(String newToken) {
		token = newToken == null ? null : newToken.trim().replace("\"", "");
		sessionId = null;
		seq = -1;
		retries = 0;
		connect();
	}

	public synchronized void logout() {
		wantOnline = false;
		token = null;
		close();
		status = Status.OFFLINE;
		MinecraftClient.getInstance().execute(store::clear);
	}

	private synchronized void connect() {
		if (token == null)
			return;
		wantOnline = true;
		close();
		status = Status.CONNECTING;
		error = null;
		int gen = ++generation;
		String url = sessionId != null && resumeUrl != null ? resumeUrl + "/?v=10&encoding=json" : GATEWAY;
		http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(15)).buildAsync(URI.create(url), new Listener(gen))
				.whenComplete((ws, err) -> {
					if (err != null && gen == generation) {
						error = "Can't reach Discord";
						reconnectLater();
					}
				});
	}

	private synchronized void close() {
		generation++;
		if (heartbeat != null)
			heartbeat.cancel(false);
		heartbeat = null;
		if (socket != null)
			try {
				socket.abort();
			} catch (Exception ignored) {
			}
		socket = null;
	}

	private ScheduledFuture<?> pendingReconnect;

	private synchronized void reconnectLater() {
		if (!wantOnline || token == null)
			return;
		if (pendingReconnect != null && !pendingReconnect.isDone())
			return; // already waiting to reconnect
		status = Status.CONNECTING;
		long delay = Math.min(30, 2L << Math.min(4, retries++));
		pendingReconnect = timer.schedule(this::connect, delay, TimeUnit.SECONDS);
	}

	// ---------------------------------------------------------------- gateway

	private final class Listener implements WebSocket.Listener {
		private final int gen;
		private final StringBuilder buffer = new StringBuilder();

		Listener(int gen) {
			this.gen = gen;
		}

		@Override
		public void onOpen(WebSocket ws) {
			synchronized (Discord.this) {
				if (gen != generation) {
					ws.abort();
					return;
				}
				socket = ws;
			}
			ws.request(1);
		}

		@Override
		public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
			buffer.append(data);
			if (last) {
				String msg = buffer.toString();
				buffer.setLength(0);
				if (gen == generation)
					try {
						handle(ws, msg);
					} catch (Exception ignored) {
					}
			}
			ws.request(1);
			return null;
		}

		@Override
		public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
			if (gen != generation)
				return null;
			if (code == 4004) { // wrong token
				status = Status.BAD_TOKEN;
				error = "Discord didn't accept that token";
				wantOnline = false;
				token = null;
				return null;
			}
			if (code == 4007 || code == 4009) // bad seq / session timed out: start fresh
				sessionId = null;
			reconnectLater();
			return null;
		}

		@Override
		public void onError(WebSocket ws, Throwable error) {
			if (gen == generation)
				reconnectLater();
		}
	}

	/** The last send still going out: the next one waits for it (Java's WebSocket allows only one at a time). */
	private CompletableFuture<?> lastSend = CompletableFuture.completedFuture(null);

	private synchronized void send(WebSocket ws, JsonObject payload) {
		String text = payload.toString();
		lastSend = lastSend.handle((v, e) -> null).thenCompose(v -> {
			try {
				return ws.sendText(text, true);
			} catch (Exception e) {
				return CompletableFuture.completedFuture(null);
			}
		});
	}

	private void handle(WebSocket ws, String text) throws Exception {
		JsonReader r = new JsonReader(new StringReader(text));
		r.beginObject();
		String t = null;
		int op = -1;
		JsonElement d = null;
		while (r.hasNext()) {
			String key = r.nextName();
			switch (key) {
				case "t" -> t = r.peek() == JsonToken.NULL ? skipNull(r) : r.nextString();
				case "s" -> {
					if (r.peek() == JsonToken.NULL)
						r.nextNull();
					else
						seq = r.nextInt();
				}
				case "op" -> op = r.nextInt();
				case "d" -> {
					// READY carries all your servers too - read only the parts the chat needs.
					if ("READY".equals(t)) {
						ready(r);
						d = null;
					} else if (op == 0 && t != null && !wanted(t)) {
						r.skipValue();
					} else {
						d = JsonParser.parseReader(r);
					}
				}
				default -> r.skipValue();
			}
		}
		switch (op) {
			case 10 -> hello(ws, d.getAsJsonObject());
			case 11 -> acked = true;
			case 1 -> sendHeartbeat(ws);
			case 7 -> { // Discord asks us to reconnect
				close();
				connect();
			}
			case 9 -> { // session invalid
				boolean resumable = d != null && d.isJsonPrimitive() && d.getAsBoolean();
				if (!resumable)
					sessionId = null;
				close();
				timer.schedule(this::connect, 2, TimeUnit.SECONDS);
			}
			case 0 -> {
				if ("READY".equals(t) && d != null) // "d" came before "t": read it from the full object
					ready(new JsonReader(new StringReader(d.toString())));
				else
					dispatch(t, d);
			}
			default -> {
			}
		}
	}

	private static String skipNull(JsonReader r) throws java.io.IOException {
		r.nextNull();
		return null;
	}

	private static boolean wanted(String t) {
		return switch (t) {
			case "MESSAGE_CREATE", "MESSAGE_UPDATE", "MESSAGE_DELETE", "MESSAGE_ACK", "CHANNEL_CREATE",
				 "CHANNEL_UPDATE", "CHANNEL_DELETE", "CHANNEL_RECIPIENT_ADD", "CHANNEL_RECIPIENT_REMOVE",
				 "CALL_CREATE", "RESUMED", "GUILD_CREATE", "GUILD_UPDATE", "GUILD_DELETE", "GUILD_ROLE_CREATE",
				 "GUILD_ROLE_UPDATE", "GUILD_ROLE_DELETE", "GUILD_MEMBER_UPDATE", "GUILD_MEMBERS_CHUNK",
				 "GUILD_MEMBER_LIST_UPDATE", "USER_SETTINGS_UPDATE", "RELATIONSHIP_ADD", "RELATIONSHIP_UPDATE",
				 "RELATIONSHIP_REMOVE", "PRESENCE_UPDATE", "VOICE_STATE_UPDATE", "MESSAGE_REACTION_ADD",
				 "MESSAGE_REACTION_REMOVE", "MESSAGE_REACTION_REMOVE_ALL", "MESSAGE_REACTION_REMOVE_EMOJI", "TYPING_START",
				 "USER_GUILD_SETTINGS_UPDATE", "GUILD_EMOJIS_UPDATE" -> true;
			default -> false;
		};
	}

	private void hello(WebSocket ws, JsonObject d) {
		long interval = d.get("heartbeat_interval").getAsLong();
		acked = true;
		synchronized (this) {
			if (heartbeat != null)
				heartbeat.cancel(false);
			heartbeat = timer.scheduleAtFixedRate(() -> {
				if (!acked) { // no answer to the last heartbeat: connection is dead
					close();
					reconnectLater();
					return;
				}
				sendHeartbeat(ws);
			}, (long) (interval * Math.random()), interval, TimeUnit.MILLISECONDS);
		}
		JsonObject payload = new JsonObject();
		JsonObject data = new JsonObject();
		data.addProperty("token", token);
		if (sessionId != null) {
			payload.addProperty("op", 6); // resume
			data.addProperty("session_id", sessionId);
			data.addProperty("seq", seq);
		} else {
			payload.addProperty("op", 2); // identify
			JsonObject props = new JsonObject();
			props.addProperty("os", "Windows");
			props.addProperty("browser", "InGameDiscord");
			props.addProperty("device", "");
			data.add("properties", props);
			data.addProperty("compress", false);
		}
		payload.add("d", data);
		send(ws, payload);
	}

	private void sendHeartbeat(WebSocket ws) {
		acked = false;
		JsonObject p = new JsonObject();
		p.addProperty("op", 1);
		if (seq >= 0)
			p.addProperty("d", seq);
		else
			p.add("d", com.google.gson.JsonNull.INSTANCE);
		send(ws, p);
	}

	/** Parts of a server object the chat never uses (dropped right away to save memory). */
	private static final String[] HEAVY = {"stickers", "presences", "threads",
			"activity_instances", "guild_scheduled_events", "stage_instances", "embedded_activities", "soundboard_sounds"};

	private static JsonObject slimGuild(JsonObject g) {
		for (String k : HEAVY)
			g.remove(k);
		// Emojis: keep only id / name / animated / available (for the emoji picker).
		if (g.has("emojis") && g.get("emojis").isJsonArray()) {
			JsonArray slim = new JsonArray();
			for (JsonElement e : g.getAsJsonArray("emojis")) {
				if (!e.isJsonObject())
					continue;
				JsonObject src = e.getAsJsonObject(), em = new JsonObject();
				for (String k : new String[]{"id", "name", "animated", "available"})
					if (src.has(k))
						em.add(k, src.get(k));
				slim.add(em);
			}
			g.add("emojis", slim);
		}
		return g;
	}

	private void ready(JsonReader r) throws java.io.IOException {
		JsonObject user = null;
		JsonArray users = null, privateChannels = null, mergedMembers = null, relationships = null, folders = null;
		JsonElement readState = null, guildSettings = null, presences = null;
		java.util.List<JsonObject> guilds = new java.util.ArrayList<>();
		r.beginObject();
		while (r.hasNext()) {
			switch (r.nextName()) {
				case "user" -> user = JsonParser.parseReader(r).getAsJsonObject();
				case "users" -> users = JsonParser.parseReader(r).getAsJsonArray();
				case "private_channels" -> privateChannels = JsonParser.parseReader(r).getAsJsonArray();
				case "read_state" -> readState = JsonParser.parseReader(r);
				case "guilds" -> { // one server at a time, slimmed down before the next is read
					r.beginArray();
					while (r.hasNext()) {
						JsonElement g = JsonParser.parseReader(r);
						if (g.isJsonObject())
							guilds.add(slimGuild(g.getAsJsonObject()));
					}
					r.endArray();
				}
				case "merged_members" -> mergedMembers = JsonParser.parseReader(r).getAsJsonArray();
				case "user_settings" -> { // your status (online / idle / dnd / invisible) and server folders
					JsonElement us = JsonParser.parseReader(r);
					if (us.isJsonObject() && us.getAsJsonObject().has("status"))
						presenceStatus = Json.str(us.getAsJsonObject(), "status");
					if (us.isJsonObject() && us.getAsJsonObject().has("guild_folders") && us.getAsJsonObject().get("guild_folders").isJsonArray())
						folders = us.getAsJsonObject().getAsJsonArray("guild_folders");
				}
				case "relationships" -> relationships = JsonParser.parseReader(r).getAsJsonArray();
				case "presences", "merged_presences" -> {
					JsonElement p = JsonParser.parseReader(r);
					if (presences == null || p.isJsonObject())
						presences = p;
				}
				case "user_guild_settings" -> guildSettings = JsonParser.parseReader(r);
				case "session_id" -> sessionId = r.nextString();
				case "resume_gateway_url" -> resumeUrl = r.nextString();
				default -> r.skipValue(); // settings, relationships, ...
			}
		}
		r.endObject();
		retries = 0;
		status = Status.ONLINE;
		session++; // a new session starts with no "Playing": Presence sends it again
		JsonObject fu = user;
		JsonArray fus = users, fpc = privateChannels, fmm = mergedMembers, frel = relationships, ffo = folders;
		JsonElement frs = readState, fgs = guildSettings, fpr = presences;
		MinecraftClient.getInstance().execute(() -> {
			store.ready(fu, fus, fpc, frs, guilds, fmm, fgs);
			store.folders(ffo);
			store.relationships(frel);
			store.presences(fpr);
		});
	}

	private void dispatch(String t, JsonElement d) {
		if (t == null)
			return;
		if ("RESUMED".equals(t)) {
			retries = 0;
			status = Status.ONLINE;
			return;
		}
		if (d == null || !d.isJsonObject())
			return;
		JsonObject o = d.getAsJsonObject();
		MinecraftClient.getInstance().execute(() -> {
			switch (t) {
				case "MESSAGE_CREATE" -> store.messageCreate(o);
				case "MESSAGE_UPDATE" -> store.messageUpdate(o);
				case "MESSAGE_DELETE" -> store.messageDelete(o);
				case "MESSAGE_ACK" -> store.messageAck(o);
				case "CHANNEL_CREATE", "CHANNEL_UPDATE" -> store.channel(o);
				case "CHANNEL_DELETE" -> store.channelDelete(o);
				case "GUILD_CREATE", "GUILD_UPDATE" -> store.guild(slimGuild(o));
				case "GUILD_DELETE" -> store.guildDelete(o);
				case "GUILD_ROLE_CREATE", "GUILD_ROLE_UPDATE" -> store.roleEvent(o, false);
				case "GUILD_ROLE_DELETE" -> store.roleEvent(o, true);
				case "GUILD_MEMBER_UPDATE" -> store.memberUpdate(o);
				case "GUILD_MEMBERS_CHUNK" -> store.membersChunk(o);
				case "GUILD_MEMBER_LIST_UPDATE" -> store.memberList(o);
				case "USER_SETTINGS_UPDATE" -> {
					if (o.has("status") && !o.get("status").isJsonNull())
						presenceStatus = Json.str(o, "status");
					if (o.has("guild_folders") && o.get("guild_folders").isJsonArray())
						store.folders(o.getAsJsonArray("guild_folders"));
				}
				case "RELATIONSHIP_ADD", "RELATIONSHIP_UPDATE" -> store.relationshipAdd(o);
				case "RELATIONSHIP_REMOVE" -> store.relationshipRemove(o);
				case "PRESENCE_UPDATE" -> store.presence(o);
				case "VOICE_STATE_UPDATE" -> store.voiceState(o);
				case "MESSAGE_REACTION_ADD", "MESSAGE_REACTION_REMOVE", "MESSAGE_REACTION_REMOVE_ALL", "MESSAGE_REACTION_REMOVE_EMOJI" -> store.reaction(t, o);
				case "TYPING_START" -> store.typing(o);
				case "USER_GUILD_SETTINGS_UPDATE" -> store.guildSetting(o);
				case "GUILD_EMOJIS_UPDATE" -> store.emojisUpdate(o);
				case "CHANNEL_RECIPIENT_ADD" -> {
					DChannel c = store.channels.get(Json.str(o, "channel_id"));
					if (c != null && o.has("user")) {
						DUser u = store.user(o.getAsJsonObject("user"));
						if (!c.recipients.contains(u))
							c.recipients.add(u);
					}
				}
				case "CHANNEL_RECIPIENT_REMOVE" -> {
					DChannel c = store.channels.get(Json.str(o, "channel_id"));
					if (c != null && o.has("user"))
						c.recipients.removeIf(u -> u.id.equals(Json.str(o.getAsJsonObject("user"), "id")));
				}
				case "CALL_CREATE" -> {
					DChannel c = store.channels.get(Json.str(o, "channel_id"));
					if (c != null)
						dev.adyzs0.igdiscord.ui.Notify.call(c);
				}
				default -> {
				}
			}
		});
	}

	// ---------------------------------------------------------------- web requests

	private HttpRequest.Builder request(String path) {
		return HttpRequest.newBuilder(URI.create(API + path))
				.timeout(Duration.ofSeconds(20))
				.header("Authorization", token == null ? "" : token)
				.header("User-Agent", "InGameDiscord (Minecraft mod)");
	}

	private CompletableFuture<HttpResponse<String>> call(HttpRequest req) {
		return http.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenCompose(res -> {
			if (res.statusCode() == 429) { // rate limited: wait and try once more
				double wait = 1;
				try {
					wait = JsonParser.parseString(res.body()).getAsJsonObject().get("retry_after").getAsDouble();
				} catch (Exception ignored) {
				}
				CompletableFuture<HttpResponse<String>> later = new CompletableFuture<>();
				timer.schedule(() -> http.sendAsync(req, HttpResponse.BodyHandlers.ofString())
						.whenComplete((r2, e2) -> {
							if (e2 != null)
								later.completeExceptionally(e2);
							else
								later.complete(r2);
						}), (long) (Math.min(10, wait) * 1000), TimeUnit.MILLISECONDS);
				return later;
			}
			return CompletableFuture.completedFuture(res);
		});
	}

	/** Loads the newest 50 messages of a chat, or 50 older ones. */
	public void loadHistory(DChannel c, boolean older) {
		if (c.loadingHistory || (older && c.noMoreHistory) || token == null)
			return;
		c.loadingHistory = true;
		String path = "/channels/" + c.id + "/messages?limit=50";
		if (older && !c.messages.isEmpty() && c.messages.get(0).id != null)
			path += "&before=" + c.messages.get(0).id;
		call(request(path).GET().build()).whenComplete((res, err) -> MinecraftClient.getInstance().execute(() -> {
			if (err == null && res.statusCode() == 200) {
				try {
					store.history(c, JsonParser.parseString(res.body()).getAsJsonArray(), older);
					c.historyError = null;
					return;
				} catch (Exception ignored) {
				}
			}
			c.loadingHistory = false;
			if (!older) {
				c.historyLoaded = true;
				c.historyError = err != null ? "Can't reach Discord" : res.statusCode() == 403 ? "You can't see messages in this channel" : null;
			}
		}));
	}

	/** Sends a message (and optionally one picture). Shows a "sending" copy right away. */
	public void send(DChannel c, String content, byte[] image, String filename) {
		send(c, content, image, filename, null, true);
	}

	/** Same, as a reply to {@code replyTo} (pinging its author or not). */
	public void send(DChannel c, String content, byte[] image, String filename, DMessage replyTo, boolean pingReply) {
		if (token == null || ((content == null || content.isBlank()) && image == null))
			return;
		String nonce = Json.nonce();
		DMessage local = new DMessage();
		local.channelId = c.id;
		local.author = store.me;
		local.content = content == null ? "" : content;
		local.nonce = nonce;
		local.pending = true;
		// Kept so a failed message can be sent again (Retry).
		local.retryText = content;
		local.retryImage = image;
		local.retryFilename = filename;
		local.retryReply = replyTo;
		local.retryPing = pingReply;
		local.time = java.time.OffsetDateTime.now();
		c.messages.add(local);

		JsonObject payload = new JsonObject();
		payload.addProperty("content", local.content);
		payload.addProperty("nonce", nonce);
		payload.addProperty("tts", false);
		if (replyTo != null && replyTo.id != null) {
			JsonObject ref = new JsonObject();
			ref.addProperty("message_id", replyTo.id);
			ref.addProperty("channel_id", c.id);
			if (c.guildId != null)
				ref.addProperty("guild_id", c.guildId);
			ref.addProperty("fail_if_not_exists", false);
			payload.add("message_reference", ref);
			JsonObject allowed = new JsonObject();
			JsonArray parse = new JsonArray();
			parse.add("users");
			parse.add("roles");
			parse.add("everyone");
			allowed.add("parse", parse);
			allowed.addProperty("replied_user", pingReply);
			payload.add("allowed_mentions", allowed);
			local.replyAuthor = replyTo.author;
			local.replyText = replyTo.content.isEmpty() ? "(picture or file)" : replyTo.content.replace('\n', ' ');
		}
		HttpRequest req;
		if (image == null) {
			req = request("/channels/" + c.id + "/messages")
					.header("Content-Type", "application/json")
					.POST(HttpRequest.BodyPublishers.ofString(payload.toString())).build();
		} else {
			JsonArray atts = new JsonArray();
			JsonObject a = new JsonObject();
			a.addProperty("id", 0);
			a.addProperty("filename", filename);
			atts.add(a);
			payload.add("attachments", atts);
			String boundary = "----igd" + Long.toHexString(System.nanoTime());
			ByteArrayOutputStream body = new ByteArrayOutputStream();
			String head = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"payload_json\"\r\nContent-Type: application/json\r\n\r\n"
					+ payload + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"files[0]\"; filename=\"" + filename
					+ "\"\r\nContent-Type: " + contentType(filename) + "\r\n\r\n";
			body.writeBytes(head.getBytes(StandardCharsets.UTF_8));
			body.writeBytes(image);
			body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
			req = request("/channels/" + c.id + "/messages")
					.timeout(Duration.ofSeconds(90))
					.header("Content-Type", "multipart/form-data; boundary=" + boundary)
					.POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build();
			String what = contentType(filename).startsWith("image/") ? "picture" : "file";
			local.content = local.content.isEmpty() ? "[sending " + what + "...]" : local.content + "  [+ " + what + "]";
		}
		call(req).whenComplete((res, err) -> MinecraftClient.getInstance().execute(() -> {
			if (err != null || res.statusCode() >= 300) {
				local.failed = true;
				local.pending = false;
				local.content = local.content + "   (not sent" + (res != null ? " - " + reason(res) : "") + ")";
			} else {
				local.retryImage = null; // sent: no need to keep the file
			}
		}));
	}

	/** Sends a failed message again (from its "..." menu). */
	public void retry(DChannel c, DMessage failed) {
		c.messages.remove(failed);
		send(c, failed.retryText, failed.retryImage, failed.retryFilename, failed.retryReply, failed.retryPing);
	}

	private static String contentType(String filename) {
		String f = filename == null ? "" : filename.toLowerCase(java.util.Locale.ROOT);
		if (f.endsWith(".jpg") || f.endsWith(".jpeg"))
			return "image/jpeg";
		if (f.endsWith(".png"))
			return "image/png";
		if (f.endsWith(".gif"))
			return "image/gif";
		if (f.endsWith(".webp"))
			return "image/webp";
		if (f.endsWith(".mp4"))
			return "video/mp4";
		if (f.endsWith(".txt") || f.endsWith(".log"))
			return "text/plain";
		return "application/octet-stream";
	}

	private static String reason(HttpResponse<String> res) {
		try {
			JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject();
			if (o.has("message"))
				return o.get("message").getAsString();
		} catch (Exception ignored) {
		}
		return "error " + res.statusCode();
	}

	/** Marks a chat as read on Discord too (like opening it on your PC). */
	public void markRead(DChannel c) {
		if (token == null || c.lastMessageId == null)
			return;
		c.lastReadId = c.lastMessageId;
		c.unread = 0;
		c.mentions = 0;
		call(request("/channels/" + c.id + "/messages/" + c.lastMessageId + "/ack")
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString("{\"token\":null}")).build());
	}

	// ---------------------------------------------------------------- message actions, friends, profiles

	private HttpRequest jsonRequest(String method, String path, String body) {
		return request(path).header("Content-Type", "application/json")
				.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build();
	}

	/** Runs {@code done} on the game thread with null on success, or a short reason. */
	private void act(HttpRequest req, java.util.function.Consumer<String> done) {
		call(req).whenComplete((res, err) -> MinecraftClient.getInstance().execute(() -> {
			if (done == null)
				return;
			if (err != null)
				done.accept("Can't reach Discord");
			else if (res.statusCode() >= 300)
				done.accept(res.body() != null && res.body().contains("captcha") ? "Discord wants a captcha - do this one in the Discord app" : reason(res));
			else
				done.accept(null);
		}));
	}

	/** Changes the text of your message. */
	public void edit(DChannel c, DMessage m, String content, java.util.function.Consumer<String> done) {
		if (token == null || m.id == null)
			return;
		JsonObject body = new JsonObject();
		body.addProperty("content", content);
		String old = m.content;
		m.content = content; // shown right away; Discord's MESSAGE_UPDATE confirms it
		act(jsonRequest("PATCH", "/channels/" + c.id + "/messages/" + m.id, body.toString()), err -> {
			if (err != null)
				m.content = old;
			if (done != null)
				done.accept(err);
		});
	}

	/** Deletes a message (yours, or anyone's if you can manage messages in that server). */
	public void delete(DChannel c, DMessage m, java.util.function.Consumer<String> done) {
		if (token == null || m.id == null)
			return;
		act(jsonRequest("DELETE", "/channels/" + c.id + "/messages/" + m.id, null), err -> {
			if (err == null)
				c.messages.remove(m);
			if (done != null)
				done.accept(err);
		});
	}

	/** Marks the chat unread from {@code m} on (like Discord's "Mark Unread"). */
	public void markUnread(DChannel c, DMessage m) {
		if (token == null || m.id == null)
			return;
		int i = c.messages.indexOf(m);
		String before = i > 0 && c.messages.get(i - 1).id != null ? c.messages.get(i - 1).id
				: Long.toUnsignedString(Json.snowflake(m.id) - 1);
		c.lastReadId = before;
		c.unread = Math.max(1, c.messages.size() - Math.max(0, i));
		JsonObject body = new JsonObject();
		body.addProperty("manual", true);
		body.addProperty("mention_count", c.isGuild() ? 0 : c.unread);
		act(jsonRequest("POST", "/channels/" + c.id + "/messages/" + before + "/ack", body.toString()), null);
	}

	/** Opens (or creates) your DM with someone. */
	public void openDm(DUser u, java.util.function.Consumer<DChannel> done) {
		if (token == null)
			return;
		DChannel existing = store.dmWith(u);
		if (existing != null) {
			done.accept(existing);
			return;
		}
		JsonObject body = new JsonObject();
		JsonArray rec = new JsonArray();
		rec.add(u.id);
		body.add("recipients", rec);
		call(jsonRequest("POST", "/users/@me/channels", body.toString())).whenComplete((res, err) -> MinecraftClient.getInstance().execute(() -> {
			if (err == null && res.statusCode() < 300)
				try {
					DChannel c = store.channel(JsonParser.parseString(res.body()).getAsJsonObject());
					if (c != null)
						done.accept(c);
				} catch (Exception ignored) {
				}
		}));
	}

	/** Sends a friend request by username. */
	public void addFriend(String username, java.util.function.Consumer<String> done) {
		JsonObject body = new JsonObject();
		body.addProperty("username", username.trim().replaceFirst("^@", ""));
		body.add("discriminator", com.google.gson.JsonNull.INSTANCE);
		act(jsonRequest("POST", "/users/@me/relationships", body.toString()), done);
	}

	/** Accepts a friend request. */
	public void acceptFriend(DUser u, java.util.function.Consumer<String> done) {
		act(jsonRequest("PUT", "/users/@me/relationships/" + u.id, "{}"), done);
	}

	/** Removes a friend, or declines / cancels a request. */
	public void removeRelationship(DUser u, java.util.function.Consumer<String> done) {
		act(jsonRequest("DELETE", "/users/@me/relationships/" + u.id, null), done);
	}

	/** Bio and pronouns (Discord doesn't send these with the user). */
	public void loadProfile(DUser u, String guildId) {
		if (token == null || u.profileLoading || u.profileLoaded)
			return;
		u.profileLoading = true;
		String path = "/users/" + u.id + "/profile?with_mutual_guilds=false&with_mutual_friends=false" + (guildId != null ? "&guild_id=" + guildId : "");
		call(request(path).GET().build()).whenComplete((res, err) -> MinecraftClient.getInstance().execute(() -> {
			JsonObject o = null;
			if (err == null && res.statusCode() == 200)
				try {
					o = JsonParser.parseString(res.body()).getAsJsonObject();
				} catch (Exception ignored) {
				}
			store.profile(u, o);
		}));
	}

	/**
	 * Your Discord app's art assets: name -> id. A status sent from here needs the picture's id (only Discord's own
	 * game SDK turns names into ids), so "minecraft" is looked up once. Calls back with an empty map if it fails.
	 */
	public void appAssets(String appId, java.util.function.Consumer<java.util.Map<String, String>> done) {
		call(request("/oauth2/applications/" + appId + "/assets").GET().build()).whenComplete((res, err) -> MinecraftClient.getInstance().execute(() -> {
			java.util.Map<String, String> map = new java.util.HashMap<>();
			if (err == null && res.statusCode() == 200)
				try {
					for (JsonElement e : JsonParser.parseString(res.body()).getAsJsonArray()) {
						JsonObject a = e.getAsJsonObject();
						String name = Json.str(a, "name"), id = Json.str(a, "id");
						if (name != null && id != null)
							map.put(name.toLowerCase(java.util.Locale.ROOT), id);
					}
				} catch (Exception ignored) {
				}
			done.accept(map);
		}));
	}

	/** Turns a picture link into one your status can show (through your Discord app): "mp:..." or null. */
	public void externalAsset(String appId, String url, java.util.function.Consumer<String> done) {
		JsonObject body = new JsonObject();
		JsonArray urls = new JsonArray();
		urls.add(url);
		body.add("urls", urls);
		call(jsonRequest("POST", "/applications/" + appId + "/external-assets", body.toString())).whenComplete((res, err) -> MinecraftClient.getInstance().execute(() -> {
			String path = null;
			if (err == null && res.statusCode() < 300)
				try {
					JsonArray arr = JsonParser.parseString(res.body()).getAsJsonArray();
					if (!arr.isEmpty())
						path = Json.str(arr.get(0).getAsJsonObject(), "external_asset_path");
				} catch (Exception ignored) {
				}
			done.accept(path == null ? null : "mp:" + path);
		}));
	}

	// ---------------------------------------------------------------- server actions

	/** Marks every unread channel of a server as read. */
	public void markGuildRead(DGuild g) {
		JsonArray states = new JsonArray();
		for (DChannel c : g.channels)
			if (!c.isCategory() && c.lastMessageId != null && (c.hasUnread() || c.mentions > 0)) {
				JsonObject st = new JsonObject();
				st.addProperty("channel_id", c.id);
				st.addProperty("message_id", c.lastMessageId);
				st.addProperty("read_state_type", 0);
				states.add(st);
				c.lastReadId = c.lastMessageId;
				c.unread = 0;
				c.mentions = 0;
			}
		if (states.isEmpty() || token == null)
			return;
		JsonObject body = new JsonObject();
		body.add("read_states", states);
		act(jsonRequest("POST", "/read-states/ack-bulk", body.toString()), null);
	}

	/** Mutes / unmutes a server's notifications (same setting as in Discord). */
	public void setGuildMuted(DGuild g, boolean muted, java.util.function.Consumer<String> done) {
		boolean old = g.muted;
		g.muted = muted;
		act(jsonRequest("PATCH", "/users/@me/guilds/" + g.id + "/settings", "{\"muted\":" + muted + "}"), err -> {
			if (err != null)
				g.muted = old;
			if (done != null)
				done.accept(err);
		});
	}

	/** Leaves a server (Discord then sends GUILD_DELETE, which removes it here). */
	public void leaveGuild(DGuild g, java.util.function.Consumer<String> done) {
		act(jsonRequest("DELETE", "/users/@me/guilds/" + g.id, "{\"lurking\":false}"), done);
	}

	// ---------------------------------------------------------------- reactions, pins, search, jumping, typing, muting

	private static String enc(String s) {
		return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
	}

	/** Adds or removes your reaction (shown right away; Discord's event confirms it). */
	public void react(DChannel c, DMessage m, String name, String emojiId, boolean add, java.util.function.Consumer<String> done) {
		if (token == null || m.id == null)
			return;
		DMessage.Reaction r = null;
		for (DMessage.Reaction x : m.reactions)
			if (emojiId != null ? emojiId.equals(x.id) : x.id == null && name.equals(x.name))
				r = x;
		if (add && (r == null || !r.me)) {
			if (r == null) {
				r = new DMessage.Reaction(name, emojiId, false);
				m.reactions.add(r);
			}
			r.me = true;
			r.count++;
		} else if (!add && r != null && r.me) {
			r.me = false;
			r.count--;
			if (r.count <= 0)
				m.reactions.remove(r);
		} else {
			return;
		}
		String key = enc(emojiId != null ? name + ":" + emojiId : name);
		act(jsonRequest(add ? "PUT" : "DELETE", "/channels/" + c.id + "/messages/" + m.id + "/reactions/" + key + "/@me", null), done);
	}

	/** Who reacted with one emoji (first 25). */
	public void reactionUsers(DChannel c, DMessage m, DMessage.Reaction r, java.util.function.Consumer<java.util.List<DUser>> done) {
		call(request("/channels/" + c.id + "/messages/" + m.id + "/reactions/" + enc(r.key()) + "?limit=25").GET().build())
				.whenComplete((res, err) -> MinecraftClient.getInstance().execute(() -> {
					java.util.List<DUser> out = new java.util.ArrayList<>();
					if (err == null && res.statusCode() == 200)
						try {
							for (JsonElement e : JsonParser.parseString(res.body()).getAsJsonArray())
								out.add(store.user(e.getAsJsonObject()));
						} catch (Exception ignored) {
						}
					done.accept(out);
				}));
	}

	/** Pins / unpins a message (DMs and group chats: anyone; servers: needs the pin permission). */
	public void pin(DChannel c, DMessage m, boolean pin, java.util.function.Consumer<String> done) {
		if (token == null || m.id == null)
			return;
		act(jsonRequest(pin ? "PUT" : "DELETE", "/channels/" + c.id + "/pins/" + m.id, null), err -> {
			if (err == null)
				m.pinned = pin;
			if (done != null)
				done.accept(err);
		});
	}

	/** The chat's pinned messages, newest first; null if they couldn't be loaded. */
	public void loadPins(DChannel c, java.util.function.Consumer<java.util.List<DMessage>> done) {
		call(request("/channels/" + c.id + "/pins").GET().build()).whenComplete((res, err) -> MinecraftClient.getInstance().execute(() -> {
			if (err == null && res.statusCode() == 200)
				try {
					java.util.List<DMessage> out = new java.util.ArrayList<>();
					for (JsonElement e : JsonParser.parseString(res.body()).getAsJsonArray())
						out.add(DMessage.from(e.getAsJsonObject(), store));
					done.accept(out);
					return;
				} catch (Exception ignored) {
				}
			done.accept(null);
		}));
	}

	/** Search results: the matching messages and how many there are in total, or an error. */
	public record SearchResult(java.util.List<DMessage> messages, int total, String error) {
	}

	/**
	 * Discord's message search: in one DM / group chat, or in a server (one channel or all of it). {@code text} and
	 * {@code authorId} may each be empty.
	 */
	public void search(DChannel c, boolean wholeServer, String text, String authorId, int offset, java.util.function.Consumer<SearchResult> done) {
		StringBuilder path = new StringBuilder(c.isGuild() ? "/guilds/" + c.guildId + "/messages/search?" : "/channels/" + c.id + "/messages/search?");
		if (c.isGuild() && !wholeServer)
			path.append("channel_id=").append(c.id).append('&');
		if (text != null && !text.isBlank())
			path.append("content=").append(enc(text.trim())).append('&');
		if (authorId != null)
			path.append("author_id=").append(authorId).append('&');
		path.append("offset=").append(offset);
		call(request(path.toString()).GET().build()).whenComplete((res, err) -> MinecraftClient.getInstance().execute(() -> {
			if (err != null) {
				done.accept(new SearchResult(java.util.List.of(), 0, "Can't reach Discord"));
				return;
			}
			if (res.statusCode() == 202) {
				done.accept(new SearchResult(java.util.List.of(), 0, "Discord is still preparing search here - try again in a moment"));
				return;
			}
			if (res.statusCode() != 200) {
				done.accept(new SearchResult(java.util.List.of(), 0, reason(res)));
				return;
			}
			try {
				JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject();
				java.util.List<DMessage> out = new java.util.ArrayList<>();
				for (JsonElement group : o.getAsJsonArray("messages")) {
					JsonObject hit = null;
					for (JsonElement e : group.getAsJsonArray()) // each result comes with a little context
						if (hit == null || (e.getAsJsonObject().has("hit") && e.getAsJsonObject().get("hit").getAsBoolean()))
							hit = e.getAsJsonObject();
					if (hit != null)
						out.add(DMessage.from(hit, store));
				}
				done.accept(new SearchResult(out, Json.integer(o, "total_results"), null));
			} catch (Exception e) {
				done.accept(new SearchResult(java.util.List.of(), 0, "Couldn't read the results"));
			}
		}));
	}

	/** Loads the messages around one message (to jump to it). Calls back with whether it worked. */
	public void loadAround(DChannel c, String messageId, java.util.function.Consumer<Boolean> done) {
		if (token == null)
			return;
		c.loadingHistory = true;
		call(request("/channels/" + c.id + "/messages?around=" + messageId + "&limit=50").GET().build())
				.whenComplete((res, err) -> MinecraftClient.getInstance().execute(() -> {
					c.loadingHistory = false;
					if (err == null && res.statusCode() == 200)
						try {
							store.around(c, JsonParser.parseString(res.body()).getAsJsonArray());
							done.accept(true);
							return;
						} catch (Exception ignored) {
						}
					done.accept(false);
				}));
	}

	private long lastTyping;
	private String lastTypingChannel;

	/** Shows "... is typing" to the others (at most every 8 seconds, like Discord). */
	public void typing(DChannel c) {
		long now = System.currentTimeMillis();
		if (token == null || (c.id.equals(lastTypingChannel) && now - lastTyping < 8000))
			return;
		lastTyping = now;
		lastTypingChannel = c.id;
		act(jsonRequest("POST", "/channels/" + c.id + "/typing", null), null);
	}

	/** Typing indicators for a server channel come only once you've opened it (same request as the member list). */
	public void watchChannel(DGuild g, DChannel c) {
		g.memberListChannel = null; // this list isn't shown (the member panel asks for its own)
		g.memberList.clear();
		JsonObject d = new JsonObject();
		d.addProperty("guild_id", g.id);
		d.addProperty("typing", true);
		d.addProperty("activities", false);
		d.addProperty("threads", false);
		JsonObject channels = new JsonObject();
		JsonArray ranges = new JsonArray(), range = new JsonArray();
		range.add(0);
		range.add(99);
		ranges.add(range);
		channels.add(c.id, ranges);
		d.add("channels", channels);
		gateway(14, d);
	}

	/** Mutes / unmutes one chat or channel (same setting as in Discord). */
	public void setChannelMuted(DChannel c, boolean muted, java.util.function.Consumer<String> done) {
		boolean old = c.muted;
		c.muted = muted;
		JsonObject over = new JsonObject(), ch = new JsonObject(), body = new JsonObject();
		ch.addProperty("muted", muted);
		over.add(c.id, ch);
		body.add("channel_overrides", over);
		act(jsonRequest("PATCH", "/users/@me/guilds/" + (c.isGuild() ? c.guildId : "@me") + "/settings", body.toString()), err -> {
			if (err != null)
				c.muted = old;
			if (done != null)
				done.accept(err);
		});
	}

	/** Reads every ping: all server channels with mentions and all unread DMs / group chats. */
	public void readAllPings() {
		JsonArray states = new JsonArray();
		java.util.List<DChannel> all = new java.util.ArrayList<>(store.channels.values());
		all.addAll(store.guildChannels.values());
		for (DChannel c : all)
			if (c.lastMessageId != null && (c.mentions > 0 || (!c.isGuild() && c.hasUnread()))) {
				JsonObject st = new JsonObject();
				st.addProperty("channel_id", c.id);
				st.addProperty("message_id", c.lastMessageId);
				st.addProperty("read_state_type", 0);
				states.add(st);
				c.lastReadId = c.lastMessageId;
				c.unread = 0;
				c.mentions = 0;
			}
		store.mentionFeed.clear();
		if (states.isEmpty() || token == null)
			return;
		JsonObject body = new JsonObject();
		body.add("read_states", states);
		act(jsonRequest("POST", "/read-states/ack-bulk", body.toString()), null);
	}

	/** Loads Discord's "recent mentions" list (messages that mention you, newest first). */
	public void loadMentions() {
		if (token == null || store.mentionsLoading)
			return;
		store.mentionsLoading = true;
		call(request("/users/@me/mentions?limit=25&roles=true&everyone=true").GET().build())
				.whenComplete((res, err) -> MinecraftClient.getInstance().execute(() -> {
					if (err == null && res.statusCode() == 200)
						try {
							store.mentions(JsonParser.parseString(res.body()).getAsJsonArray());
							return;
						} catch (Exception ignored) {
						}
					store.mentionsLoading = false;
					store.mentionsLoaded = true;
				}));
	}

	/** Asks for the member list of a server channel (arrives as GUILD_MEMBER_LIST_UPDATE). First 100 rows. */
	public void requestMemberList(DGuild g, DChannel c) {
		g.memberList.clear();
		g.memberListChannel = c.id;
		JsonObject d = new JsonObject();
		d.addProperty("guild_id", g.id);
		d.addProperty("typing", true);
		d.addProperty("activities", false);
		d.addProperty("threads", false);
		JsonObject channels = new JsonObject();
		JsonArray ranges = new JsonArray(), range = new JsonArray();
		range.add(0);
		range.add(99);
		ranges.add(range);
		channels.add(c.id, ranges);
		d.add("channels", channels);
		gateway(14, d);
	}

	/** Searches a server's members by name (for @ suggestions; arrives as GUILD_MEMBERS_CHUNK). */
	public void searchMembers(DGuild g, String query) {
		JsonObject d = new JsonObject();
		JsonArray ids = new JsonArray();
		ids.add(g.id);
		d.add("guild_id", ids);
		d.addProperty("query", query);
		d.addProperty("limit", 10);
		d.addProperty("presences", false);
		gateway(8, d);
	}

	private void gateway(int op, JsonObject d) {
		WebSocket ws;
		synchronized (this) {
			ws = socket;
		}
		if (ws == null || status != Status.ONLINE)
			return;
		JsonObject p = new JsonObject();
		p.addProperty("op", op);
		p.add("d", d);
		send(ws, p);
	}

	/** Your chosen status, kept as it is when "Playing Minecraft" is sent (so invisible stays invisible). */
	private volatile String presenceStatus = "online";
	private volatile int session;

	public String presenceStatus() {
		return presenceStatus;
	}

	/** Counts READYs, so the game status can be sent again after a fresh connection. */
	public int session() {
		return session;
	}

	/** Shows "Playing Minecraft" on your profile, with optional details / state lines under it. */
	public void setActivity(String details, String state, long startMs) {
		setActivity(details, state, startMs, null, null, null);
	}

	/** With your Discord app's id and pictures (large: "minecraft" or a server icon, small: shown in the corner). */
	public void setActivity(String details, String state, long startMs, String appId, String largeImage, String smallImage) {
		JsonObject act = new JsonObject();
		act.addProperty("name", "Minecraft");
		act.addProperty("type", 0); // Playing
		if (appId != null && !appId.isBlank()) {
			act.addProperty("application_id", appId);
			JsonObject assets = new JsonObject();
			if (largeImage != null) {
				assets.addProperty("large_image", largeImage);
				assets.addProperty("large_text", details != null ? cut(details) : "Minecraft");
			}
			if (smallImage != null) {
				assets.addProperty("small_image", smallImage);
				assets.addProperty("small_text", "Minecraft");
			}
			if (assets.size() > 0)
				act.add("assets", assets);
		}
		if (details != null && !details.isBlank())
			act.addProperty("details", cut(details));
		if (state != null && !state.isBlank())
			act.addProperty("state", cut(state));
		JsonObject ts = new JsonObject();
		ts.addProperty("start", startMs);
		act.add("timestamps", ts);
		JsonArray acts = new JsonArray();
		acts.add(act);
		JsonObject d = new JsonObject();
		d.addProperty("status", presenceStatus);
		d.addProperty("since", 0);
		d.add("activities", acts);
		d.addProperty("afk", false);
		gateway(3, d);
	}

	private static String cut(String s) {
		return s.length() > 128 ? s.substring(0, 128) : s;
	}

	/** Downloads raw bytes (pictures). */
	public CompletableFuture<byte[]> download(String url) {
		return http.sendAsync(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
						.header("User-Agent", "InGameDiscord (Minecraft mod)").GET().build(), HttpResponse.BodyHandlers.ofByteArray())
				.thenApply(res -> res.statusCode() == 200 ? res.body() : null);
	}
}
