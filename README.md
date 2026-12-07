# In-Game Discord

Your Discord DMs, group chats and servers inside Minecraft (Fabric 1.21.11). Lightweight: one connection to Discord
using Java's built-in networking - no browser, no extra libraries.

- **U** opens / closes the chat (change it in Controls → In-Game Discord). It reopens where you left off.
- Far left: **DM** (your DMs), **@** (messages that mention you) and all your servers with their icons - hover one
  to see its name. White pill = unread, red number = mentions.
- Click a server to see its categories and text channels (click a category to fold it). Channels you can't see are
  hidden, and the box is locked in channels where you can't talk. The server remembers the channel you were in.
- DMs and group chats in the list with unread counts, newest first.
- **Members** button (group chats and server channels) opens the member list on the right.
- Click a name or picture (in messages or the member list) for their profile: name, username, roles, when they
  joined Discord, plus Message / Mention / Copy name.
- Type **@** for suggestions with names and pictures: arrows + Tab/Enter to pick, Esc to hide.
- **Alt+Up / Alt+Down** jumps to the previous / next chat in the list.
- Read and send messages; emojis show as pictures (click the 😀 button or type `:fire:`).
- **Ctrl+V** pastes a picture (what Screenshot Fixer copies, or any copied picture / file), or press **+** to pick a
  recent screenshot. Big pictures are turned into JPG to fit Discord's 10 MB limit.
- Pop-up + quiet ding when someone messages you while the chat is closed (can be turned off).
- Incoming calls show a pop-up - calls themselves aren't supported (see below).
- Server messages only pop up when they mention you. Voice channels, forums and threads aren't shown.

## Login

Paste your Discord token once. It's saved in `config/igdiscord/token.dat`, locked with Windows' own encryption
(DPAPI) so the file only works on your Windows account. It's only ever sent to Discord. "Log out" deletes it.

## Note

Using an unofficial app with your account is against Discord's terms, so there's a small risk to the account even
when you only chat normally. Calls aren't supported: since March 2026 Discord only allows calls from apps with its
end-to-end encryption (DAVE).
