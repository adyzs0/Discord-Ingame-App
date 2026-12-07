package dev.adyzs0.igdiscord.ui;

import dev.adyzs0.igdiscord.Config;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.widget.TextIconButtonWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.util.List;

/**
 * A small chat-bubble button on the title screen and the pause menu, just left of the main button column (next to
 * the top button). Opens the Discord window; closing it brings you back to the menu.
 */
public final class MenuButton {
	private static final Identifier ICON = Identifier.of("igdiscord", "icon/discord");

	private MenuButton() {
	}

	public static void register() {
		ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
			if (!Config.get().menuButton || !(screen instanceof TitleScreen || screen instanceof GameMenuScreen))
				return;
			TextIconButtonWidget button = TextIconButtonWidget.builder(Text.literal("Discord"),
					b -> MinecraftClient.getInstance().setScreen(new DiscordScreen(screen)), true)
					.texture(ICON, 15, 15).dimension(20, 20).useTextAsTooltip().build();
			List<ClickableWidget> buttons = Screens.getButtons(screen);
			buttons.add(button);
			place(screen, buttons, button);
			// Other mods can move the menu buttons after init: follow them.
			ScreenEvents.beforeRender(screen).register((s, ctx, mx, my, delta) -> place(s, Screens.getButtons(s), button));
		});
	}

	/** Left of the top main button; moves down a row if something already sits there. */
	private static void place(Screen screen, List<ClickableWidget> buttons, TextIconButtonWidget button) {
		int left = Integer.MAX_VALUE, top = Integer.MAX_VALUE, center = screen.width / 2;
		for (ClickableWidget w : buttons) {
			if (w == button || !w.visible || w.getHeight() != 20 || w.getWidth() < 98)
				continue;
			// Main column: wide buttons starting just left of the middle of the screen.
			if (w.getX() > center || w.getX() < center - 120)
				continue;
			left = Math.min(left, w.getX());
			top = Math.min(top, w.getY());
		}
		if (left == Integer.MAX_VALUE) {
			button.visible = false; // pause menu hidden (F3+Esc) or no main buttons
			return;
		}
		button.visible = true;
		int x = left - 24, y = top;
		for (int i = 0; i < 8 && occupied(buttons, button, x, y); i++)
			y += 24;
		button.setPosition(x, y);
	}

	private static boolean occupied(List<ClickableWidget> buttons, ClickableWidget self, int x, int y) {
		for (ClickableWidget w : buttons) {
			if (w == self || !w.visible)
				continue;
			if (x < w.getX() + w.getWidth() && x + 20 > w.getX() && y < w.getY() + w.getHeight() && y + 20 > w.getY())
				return true;
		}
		return false;
	}
}
