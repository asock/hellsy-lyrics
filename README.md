# hellsy-lyrics

Transparent floating lyrics overlay for Android. Auto-detects the currently playing track, fetches from free APIs, caches compressed offline, and self-updates via a background learning loop.

---

## Architecture

```
MediaSession (now playing)
    │
    ▼
MediaSessionListener (NotificationListenerService)
    │  broadcasts NowPlaying via Intent
    ▼
LyricsOverlayService (WindowManager overlay)
    │  requests lyrics
    ▼
LyricsRepository
    ├─ Room cache (GZIP-compressed blobs) ──► instant return if fresh
    └─ LyricsApiClient (on miss / stale)
           ├─ LRCLIB  (primary — synced LRC + plain, no auth)
           └─ lyrics.ovh (fallback — plain only)

WorkManager (every 12h)
    ├─ Re-fetch stale popular tracks
    └─ Prune cold entries
```

## Data compression

Lyrics are stored as GZIP-compressed BLOB columns in Room. Average savings: **~65%** on plain UTF-8 lyric text. A DB with 500 songs takes ~400KB instead of ~1.1MB.

---

## Requirements

- Android 8.0+ (API 26)
- Android Studio Hedgehog or newer
- JDK 17

---

## Build

```bash
git clone https://github.com/hellsy-net/hellsy-lyrics
cd hellsy-lyrics
./gradlew assembleDebug
```

Install:
```bash
adb install app/build/outputs/apk/debug/app-debug.apk
```

---

## Permissions (first launch)

1. **Notification access** — tap "Grant Notification Access" → enable *hellsy lyrics* in the system list. This is what lets the app see what's playing in any music app.

2. **Overlay / Draw over other apps** — granted automatically when you flip the toggle the first time. System settings page opens if not yet granted.

---

## API sources

| Source | Auth | Synced LRC | Endpoint |
|--------|------|-----------|----------|
| [LRCLIB](https://lrclib.net) | None | ✅ | `https://lrclib.net/api/get` |
| [lyrics.ovh](https://api.lyrics.ovh) | None | ❌ | `https://api.lyrics.ovh/v1/{artist}/{title}` |

LRCLIB is preferred — it returns timestamped LRC data which enables the line-by-line highlight scroll. lyrics.ovh is plain-text fallback only.

---

## Offline learning

The `LyricsWorker` (WorkManager, periodic 12h) does three things:

1. **Refetch** tracks with `play_count >= 3` whose lyrics are >30 days old
2. **Prune** tracks with `play_count < 2` not played in 90 days
3. **Log** compressed DB size for debugging

Runs only when: network connected + battery not low.

---

## File structure

```
app/src/main/kotlin/net/hellsy/lyrics/
├── HellsyApp.kt              Application class, lazy DB/repo init
├── MainActivity.kt           Permissions screen + overlay toggle
├── BootReceiver.kt           (in HellsyApp.kt) Re-start overlay after reboot
├── data/
│   ├── LrcParser.kt          Parses [mm:ss.xx] LRC lines → List<LrcLine>
│   ├── api/
│   │   └── LyricsApiClient.kt  LRCLIB primary + lyrics.ovh fallback
│   ├── db/
│   │   └── LyricsDatabase.kt   Room entity, DAO, GZIP helpers, DB singleton
│   └── repository/
│       └── LyricsRepository.kt Cache-first fetch, play recording
├── media/
│   ├── MediaSessionListener.kt NotificationListenerService → now-playing detection
│   └── NowPlayingParcel.kt     @Parcelize NowPlaying model
├── overlay/
│   ├── LyricsOverlayService.kt WindowManager foreground service + drag logic
│   └── LyricsOverlayView.kt    Compose UI: synced scroll, plain fallback, loading
└── learning/
    └── LyricsWorker.kt         WorkManager periodic refetch + prune
```

---

## hellsy.net

Part of the [hellsy.net](https://hellsy.net) network of self-hosted tools.
