# In-Game Discord

Your Discord DMs, group chats, servers and friends inside Minecraft (Fabric 1.21.11). Lightweight: one connection to
Discord using Java's built-in networking - no browser, no extra libraries.

- **U** opens / closes the chat (change it in Controls → In-Game Discord). It reopens where you left off.
- **Move** the window by dragging its top bar, **resize** it from the bottom-right corner. Every list has a scroll
  bar with ▴ ▾ buttons (no mouse wheel needed).
- Far left: **DM** (DMs + friends), **@** (messages that mention you), **⌕** (find a server by name) and your servers
  in the same order and folders as in Discord. Click a folder to open it. White pill = unread, red number = mentions.
- **Right click a server** (or click its name at the top of the channel list) for its info - members, owner, when
  it was made, your nickname and roles - and Mark As Read, Mute, Pin To Top, Copy Server ID and Leave Server
  (asks twice).
- Click a server to see its categories, text channels and voice channels with who's in them (click a category to
  fold it). Channels you can't see are hidden, and the box is locked where you can't talk.
- **Friends** (top of your DM list): online, all, pending requests (accept / ignore / cancel) and Add Friend by
  username.
- **Members** button (group chats and server channels) opens the member list on the right.
- Click a name or picture for their profile: status, custom status, what they're playing / listening to, bio,
  pronouns, roles, plus Message / Add Friend / Mention / Copy.
- **Messages:** hover one and press **...** (or right click it) for Edit, Reply, Add Reaction, Pin, Copy Text, Mark
  Unread, Mention and Delete, plus Save Picture. Click a reaction to add / remove yours, right click it to see who
  reacted. Click a reply's preview to jump to the original message.
- **Chat ... menu** (top right of a chat): Search Messages (words and/or `from:username`, this channel or the whole
  server; click a result to jump there), Pinned Messages, Mute / Unmute, Mark As Read.
- Links are clickable (Minecraft asks before opening them) and show previews; files show their type and size - click
  to save them to Downloads. Date lines between days, a red **NEW** line where your unread messages start, "... is
  typing", and what you were typing is kept per chat. A message that couldn't be sent gets **Retry Send** and **Delete (unsend)** in the same
  menu. **Up arrow** in an empty box edits your last message. Replies show what they answer; the @ ON / OFF button
  picks whether the person is pinged.
- Type **@** for suggestions with names and pictures: arrows + Tab/Enter to pick, Esc to hide.
- **Alt+Up / Alt+Down** jumps to the previous / next chat in the list.
- Emojis show as pictures (click the 😀 button or type `:fire:`).
- **Ctrl+V** pastes a picture (what Screenshot Fixer copies, or any copied picture / file), or press **+** to pick a
  recent screenshot or **Browse files...** for any file up to 10 MB. Big pictures are turned into JPG to fit.
- Click a picture to view it big, with **Copy picture** (paste it anywhere), **Save to Downloads** and **Copy link**.
- Glass pop-ups + chime for DMs, group chats and server mentions - pick which ones, the corner and how long they
  stay in Settings → Notifications. Muted chats stay quiet. Your own sound: put `notification.wav` in
  `config/igdiscord/`. The **_** button (top right) hides the window; you stay connected.
- **Emoji picker** with search, your recent emojis and the server's own emojis; type `:fi` in the box for suggestions.
- **@ Mentions** has **Read all pings**.
- **Settings** (bottom left), in sections: Notifications (pop-ups, sound, volume, which chats, corner, duration),
  Appearance (accent colour, background, compact chat, blur, menu button), Window (reset), Discord Status, Account.
- Discord button on the title screen and pause menu (left of the top button), besides the U key.
- Incoming calls show a pop-up - joining calls isn't supported (see below).
- Your Discord status shows **Playing Minecraft**. "Show server name and address" adds where you play.
- Server messages only pop up when they mention you. Forums and threads aren't shown.

## Status picture (optional)

1. In the Discord Developer Portal open your app → **Rich Presence** → **Art Assets** and upload a picture named
   `minecraft`.
2. Put the app's **Application ID** in Settings → Discord status (Paste button). Never a token - the mod doesn't need
   one.

With the server shown in your status, the server's own icon is used (looked up on api.mcsrvstat.us, which then
sees the server address).

## Login

**Easiest: "Log in with QR code"** - scan the code with the Discord app on your phone (Settings → Scan QR Code) and
confirm there. No token to copy, no password typed in the game; the code only works for this PC (it's encrypted to
a key made just for it). Or paste your Discord token once. It's saved in `config/igdiscord/token.dat`, locked with Windows' own encryption
(DPAPI) so the file only works on your Windows account. It's only ever sent to Discord. "Log out" deletes it.

## Note

Using an unofficial app with your account is against Discord's terms, so there's a risk to the account even when
you only chat normally; servers, friend requests and member lists use more of Discord's private API than DMs. Friend
requests and new DMs sometimes need a captcha - then do them in the Discord app. Joining calls isn't supported:
since March 2026 Discord only allows calls from apps with its end-to-end encryption (DAVE).
