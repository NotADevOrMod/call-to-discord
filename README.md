# Calendar to Discord

Android app: pick calendars, tap Send, schedule posts to a Discord webhook.

## Build the APK
**GitHub (no Android Studio):** make a repo, upload this folder, open Actions > Build APK > Run workflow, download the `CalToDiscord-apk` artifact, unzip, install app-debug.apk (allow "install unknown apps").
**Android Studio:** File > Open this folder > Build > Build APK(s).

## Use
1. Paste your Discord webhook URL (Channel settings > Integrations > Webhooks).
2. Tap "Allow calendar access", tick the calendars to include. Samsung's local calendars and any Google account synced on the phone are listed separately.
3. For a Google calendar not on the phone: Google Calendar on web > calendar settings > "Secret address in iCal format", paste into "Calendar links". Treat it like a password.
4. Pick a range, tap Send to Discord.

Limits: recurrence supports DAILY/WEEKLY/MONTHLY/YEARLY with INTERVAL, BYDAY (weekly), UNTIL, EXDATE. COUNT and "2nd Tuesday" style rules are not handled for links.

## Profiles & auto-send
- Profiles: each has its own webhook, calendars, links, range and schedule. Switch with the chips at the top.
- Auto-send: Off / 30 min / 1 h / 3 h / 6 h / Daily at a chosen time. Runs through Android's JobScheduler, so timing is approximate.
- "Update one message" edits the previously posted message (Discord webhooks can edit their own messages). "Post new each time" sends a fresh message.
