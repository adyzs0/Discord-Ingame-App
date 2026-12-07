package dev.adyzs0.igdiscord;

import dev.adyzs0.igdiscord.net.DChannel;
import dev.adyzs0.igdiscord.net.DMessage;
import dev.adyzs0.igdiscord.net.Discord;
import dev.adyzs0.igdiscord.ui.DiscordScreen;
import dev.adyzs0.igdiscord.ui.MenuButton;
import dev.adyzs0.igdiscord.ui.Notify;
import dev.adyzs0.igdiscord.util.TokenStore;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

/**
 * In-Game Discord: your DMs and group chats in a window over the game (default key: U). Lightweight - one
 * connection to Discord, no browser.
 */
public final class IgDiscord implements ClientModInitializer {
	public static KeyBinding openKey;

	@Override
	public void onInitializeClient() {
		Config cfg = Config.get();
		openKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.igdiscord.open", InputUtil.Type.KEYSYM,
				GLFW.GLFW_KEY_U, KeyBinding.Category.create(Identifier.of("igdiscord", "main"))));

		MenuButton.register();
		// Pop-ups: on the in-game HUD, and on top of any menu that's open.
		net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.addLast(Identifier.of("igdiscord", "notifications"), (ctx, tick) -> {
			if (MinecraftClient.getInstance().currentScreen == null)
				Notify.renderAll(ctx);
		});
		net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.AFTER_INIT.register((client, screen, w, h) ->
				net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.afterRender(screen).register((s, ctx, mx, my, delta) -> Notify.renderAll(ctx)));
		Discord.INSTANCE.store.listeners.add(IgDiscord::onMessage);
		if (cfg.connectOnStart) {
			String saved = TokenStore.load();
			if (saved != null)
				Discord.INSTANCE.login(saved);
		}

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			Presence.tick(client);
			while (openKey.wasPressed()) {
				if (client.currentScreen == null || !(client.currentScreen instanceof DiscordScreen))
					client.setScreen(new DiscordScreen(client.currentScreen));
			}
		});
	}

	private static void onMessage(DChannel c, DMessage m, boolean fromMe) {
		if (fromMe)
			return;
		MinecraftClient mc = MinecraftClient.getInstance();
		// Chat open on that conversation: no pop-up needed.
		if (mc.currentScreen instanceof DiscordScreen s && s.isViewing(c))
			return;
		Notify.message(c, m);
	}
}
