# In-Game Discord

Your Discord, right inside Minecraft.

A lightweight Discord client for Minecraft 1.21.11 (Fabric). Access your DMs, group chats, friends, servers, and channels without opening a browser.

✨ Features

- DMs & Friends — Chat with friends, manage requests, and access group chats.
- Servers & Channels — Browse servers, categories, text channels, and voice channel members.
- User Profiles — View avatars, statuses, bios, activities, and roles.
- Messaging — Send, edit, delete, reply to, pin, and react to messages.
- Mentions — User autocomplete with profile pictures and mention notifications.
- Search — Find messages by keywords or user across channels and servers.
- Attachments — Send and receive images and files, paste screenshots, and preview links.
- Emoji Support — Emoji picker, server emojis, recent emojis, and shortcuts.
- Notifications — Customizable pop-ups, sounds, and mention alerts.
- Customization — Adjustable window size, position, appearance, and notification settings.
- Rich Presence — Display Minecraft activity and optionally your current server.

⌨️ Controls

Action | Control
--- | ---
Open / Close Discord| "U" (customizable)
Switch chats| "Alt + ↑ / ↓"
Edit last message| "↑" in an empty chat box
Paste image or file| "Ctrl + V"
Mention someone| Type "@"
Hide window| "_" button

The window can be dragged and resized. Your drafts and last interface position are preserved.

🔑 Login

Two login options are available:

- QR Code — Scan using Discord mobile's Settings → Scan QR Code.
- Token — Manually enter your Discord account token.

On Windows, stored tokens are protected using DPAPI. Logging out deletes the saved token.

> Never share your token or QR login information.

🎮 Rich Presence Setup (Optional)

1. Open the "Discord Developer Portal" (https://discord.com/developers/applications).
2. Select your application.
3. Go to Rich Presence → Art Assets.
4. Upload an image named "minecraft".
5. Copy your Application ID.
6. Paste it into Settings → Discord Status.

You can also enable server information in your Discord status. Server icons are retrieved through "api.mcsrvstat.us", which receives the server address.

⚠️ Limitations & Disclaimer

- This is an unofficial third-party Discord client and is not affiliated with Discord.
- Using unofficial APIs with a personal Discord account carries a risk of account enforcement, even for private use.
- Some features rely on private Discord APIs and may break when Discord changes its services.
- CAPTCHA-required actions may need to be completed in the official Discord app.
- Voice calls are not supported.
- Forums and threads are not currently displayed.

📋 Requirements

- Minecraft: 1.21.11
- Mod Loader: Fabric

---

<p align="center">
  <b>Lightweight. No browser. No extra networking libraries.</b>
</p>
