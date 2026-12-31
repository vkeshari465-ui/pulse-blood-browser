# Pulse AI

A Chrome-style Android browser built on the system WebView (Android 9.0+).

## Pulse Search
The address bar uses Pulse Search, not Google. It asks Marginalia (an independent web index), Wikipedia, Stack Overflow and Hacker News, adds your own history, and ranks everything with the Blood code in `core/`.
- **Deep search** (✦): reads the top pages and quotes the matching sentences. It picks sentences; it is not a chatbot.
- **Self-healing:** retries, rests a broken source, shows saved results, reopens a crashed page.
- **Query repair:** if nothing is found, searches again with fewer words.

Your query is sent to those four services, and deep search visits the result pages. It does not crawl the whole web, and the free Marginalia key is often rate limited.

## My index
Menu > **Index this site** crawls up to 60 pages of the open site (same host, one per second, obeying robots.txt). Deep search also adds the pages it reads. The index (up to 1500 pages) stays on the phone, and Blood picks links and searches it. It is not an index of the whole web.

## Browser
Tabs, incognito, bookmarks, history, downloads, find in page, desktop site, dark red and green theme. Android 9.0+; 64-bit ARM phones.
Blood (`core/`) decides: address bar, ranking, result pages, deep search, query repair, self-healing rules, link safety, tab choice and update check. Java does the screen, network and storage; Android WebView shows web pages.

Not included: sync, extensions, password manager, ad blocking, website access to location, camera or microphone.

## Get the APK
- Any branch: **Actions** > latest **Build APK** run > **PulseAI-apk** (a zip).
- `main`: **Releases** > `PulseAI.apk`.

These are debug-signed test builds. If Android refuses an update, uninstall the old one first (this erases bookmarks and history).
