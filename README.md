# In-Game Discord

Your Discord DMs and group chats inside Minecraft (Fabric 1.21.11). Lightweight: one connection to Discord using
Java's built-in networking - no browser, no extra libraries.

- **U** opens / closes the chat (change it in Controls → In-Game Discord).
- DMs and group chats on the left, unread dot, newest first.
- Read and send messages; emojis show as pictures (click the 😀 button or type `:fire:`).
- **Ctrl+V** pastes a picture (what Screenshot Fixer copies, or any copied picture / file), or press **+** to pick a
  recent screenshot. Big pictures are turned into JPG to fit Discord's 10 MB limit.
- Pop-up + quiet ding when someone messages you while the chat is closed (can be turned off).
- Incoming calls show a pop-up - calls themselves aren't supported (see below).

## Login

Paste your Discord token once. It's saved in `config/igdiscord/token.dat`, locked with Windows' own encryption
(DPAPI) so the file only works on your Windows account. It's only ever sent to Discord. "Log out" deletes it.

## Note

Using an unofficial app with your account is against Discord's terms, so there's a small risk to the account even
when you only chat normally. Calls aren't supported: since March 2026 Discord only allows calls from apps with its
end-to-end encryption (DAVE).
