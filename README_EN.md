<div align="center">

# 🌐 Language / 语言切换

| 🇨🇳 [简体中文](README.md) | 🇬🇧 [English](README_EN.md) |
|:---:|:---:|
| The same docs in Simplified Chinese | **Current page · English** |

</div>

---

# Countdown (Android Version)

A lightweight, ad-free Android countdown tool written in native Kotlin.
Once a countdown is added you can see it on the main screen, or let it float on top of other apps
so you only need to glance at it to check how much time is left.

> This file is the **English version** (README_EN.md). Tap **🇨🇳 简体中文** in the table above to
> switch to the Chinese version, and tap **🇬🇧 English** to come back.
> *This app is currently available in Simplified Chinese only — there is no English or other
> language version yet. Thank you for your understanding!*

---

## Current Version & Recent Updates (v1.0.0.125)

> Latest version: **v1.0.0.125** (versionCode 256). Download the latest APK from
> [Releases](https://github.com/baigao110/daojishi/releases/latest) and install directly.

What changed in v1.0.0.125:

- **New-user guide (with interactive demo)**: a brand-new "New User Guide" is here. A matching-style button on the About page opens it any time, and it also plays automatically once on a fresh install or when installing over an older version (it won't bother you again on the same version). It opens with an **interactive demo**: a glowing light point hops onto the on-screen target — tap it and you get instant feedback plus the next step, walking you hands-on through creating a built-in countdown (tap + → pick the built-in type → confirm delete-on-zero → save), then on to card buttons, sorting & delete, the floating window, lock-screen notifications, medicine reminders, cloud backup, the timer & videos, themes & display, and updates & settings. After that, 11 illustrated stops cover every feature of the Android app. Every step shows the app’s real screens and buttons (add/edit page, confirm dialog, floating window, About, medicine calendar, timer — all the actual UI), with the light point hopping on the real controls. It is a pure demo — it never adds or changes any countdown data, and everything stays exactly as it was when you exit. Just install over the existing version.

What changed in v1.0.0.123:

- **Unified download-page style**: when you tap **Update now** on the "new version available" page, the "Ignore this time" button from the prompt state used to linger, leaving two buttons — "Ignore this time" + "Cancel download". Starting a download from the About page, however, showed only a single **Cancel download** button, so the two download pages looked different. Both download pages now show a single **Cancel download** button with identical styling. Just install over the existing version.

What changed in v1.0.0.121:

- **Built-in countdowns can now choose whether they are deleted at zero**: the add/edit screen gains a "Delete when it reaches zero" option, styled exactly like the other options (same cyan caption + GlassSpinner dropdown) and shown only for built-in countdowns. Choose **No (keep at zero)** and nothing extra appears — the entry stays put. Choose **Yes (delete at zero)** and saving brings up a matching confirmation dialog: "Add this XX countdown as a built-in countdown; once deleted it cannot be recovered after reinstalling or installing over this version. Continue?" Tapping **Yes** deletes the countdown automatically when it hits zero and writes a no-restore mark, so neither an over-the-top install nor **Restore built-ins** brings it back; tapping **No** cancels the save. Just install over the existing version.
- **Persistent "not taken yet" reminder only from the dose time onward**: if your dose is set for 9:00 AM, the persistent reminder appears at 9:00; if set for 10:00, it appears at 10:00 — before that time (including just after midnight) nothing is shown. Once the time is due and you still haven't tapped **Today's dose taken**, the notification stays in the shade (swiping or clearing won't remove it); tap it to open the medicine calendar and tap **Today's dose taken** to dismiss, and it clears automatically at midnight. With multiple daily doses, the first dose time is used. Everything else (cloud backup/restore, video subtitles, themes) is unchanged. Just install over the existing version.

What changed in v1.0.0.119:

- **Cloud medicine records across devices and platforms**: no backup code, token, or manual address needed — every device shares the same cloud space. Tap **Backup** on one device, then tap **Restore** on another device (or after reinstalling) to see the same backup and restore it in one tap; normal / makeup flags and each entry's exact time are preserved. The existing token-free Backup / Restore / Delete flow is unchanged, and the e-ink flavor shares the same cloud. Just install over the existing version.

Earlier (v1.0.0.118):

- **Persistent "not taken yet" medicine reminder**: until you tap **Today's dose taken** in the medicine calendar, a **persistent notification** stays in the shade — swiping left/right or clearing notifications won't remove it. Tap the notification to open the medicine calendar, then tap **Today's dose taken** and the persistent notification disappears immediately. It is also cleared automatically at midnight, so yesterday's notice never carries over. Enabled by default after upgrade; you can still turn it off with the "Persistent medicine notification" switch in About. Just install over the existing version.
- **Update page layout**: the version block now reads **Current version → Release date → Latest version**, with the remote latest version shown right below the release date, so you can see at a glance which version you have and which one you are updating to. Just install over the existing version.

What changed in v1.0.0.117:

- **Word-by-word Chinese subtitles on every video**: all 39 crosstalk / sketch clips now have **real spoken-line subtitles**. The original 8 clips keep their own speech timelines; the other 35 full-length clips were transcribed from their own audio into millisecond-level timelines, with word-by-word highlighting synced to the voice. Clips downloaded after an online update also load their own matching subtitles instead of showing the show title as a fake caption, and one clip's timeline is never reused for another. Just install over the existing version.

What changed in v1.0.0.116:

- **Scrub the video timeline by hand**: ① the video playback page now has a **seek bar** at the bottom — while dragging it, a floating "current / total" label updates in real time (for the current video segment), and on release the video jumps to that position and the label disappears. Switching segments resets the bar to zero, while "resume playback" still continues from the saved second. ② **Tap the video to pause; tap again to resume**, fully in sync with the bottom "Pause / Resume" button. Just install over the existing version.

What changed in v1.0.0.115:

- **Countdown names are easy to read again**: fixed "the countdown name text is hard to read under the soft-color theme". In v113 the soft colors were used directly for the name text, which looked dim and washed out on the dark blue-black glass card at a small font size. The name / title text now uses a brighter version of the same hue — cyan, green, magenta, yellow, orange, red and gold are all clearly legible — while the large countdown digits keep the original soft tones (large area, still easy on the eyes). UI cards, the floating window and the lock-screen notification titles all update together. Just install over the existing version.

Earlier in v1.0.0.113:

- **All seven theme colors are now soft**: cyan, green, magenta, yellow, orange, red and gold have been replaced with low-saturation, easy-on-the-eye tones. The names stay the same. UI cards, the floating-window drawer, the floating countdown and the lock-screen notification all share this palette and update together.
- **Old colors migrate automatically**: you don't need to re-pick colors after upgrading. Saved bright colors are mapped to the new soft tone at the same position when settings are read, so "cyan" is still cyan — just no longer harsh.

Earlier in v1.0.0.112:

- **No more black lock screen on wake**: fixed "after expanding a floating countdown, every time you lock and wake the screen only the time/signal row is lit and everything below is black". v109 shrank the screen-on helper page to a 1dp corner window, but it still carried `showWhenLocked` and was still launched on wake, so some ROMs kept breaking Keyguard drawing. The service no longer starts any page over the lock screen; screen-on is now handled only by the foreground-service wake lock and the floating-window keep-screen-on flag, leaving the lock screen, notifications and clock to draw normally.

Earlier in v1.0.0.110:

- **Countdowns keep ticking while the update prompt is shown**: fixed "when the update/download prompt appears, every countdown in the UI stops ticking". The prompt is a translucent page, so the main screen is merely paused and still visible behind the dim overlay — the tick timer used to stop exactly at that pause, freezing the numbers. The timer now stops only when you truly leave the screen (go home / get fully covered), so countdowns keep running while the prompt is up, and don't double-speed when you return.
- **Tapping outside the prompt no longer closes it**: avoids accidentally dismissing the update reminder. Close it only through the explicit buttons — "Later" / "Ignore this version" / "Update now" on the prompt, or "Cancel download" on the download page.

Earlier in v1.0.0.109:

- **First attempt at fixing "black screen after lighting up from lock screen with a floating window expanded"**: the screen-on helper page was shrunk from full-screen to a 1dp window in the top corner. v112 found that shrinking alone was not enough — a page carrying `showWhenLocked` could still break lock-screen drawing on some ROMs — so the app no longer starts any page over the lock screen at all.

What changed in v1.0.0.108:

- **New "Every Wednesday 8 PM" countdown**: a built-in placed right after the weekly countdown and before the monthly one. Its target is 20:00 this Wednesday (tonight if it's Wednesday and before 8 PM, otherwise next Wednesday); it auto-advances a week at zero, with card / floating window / display modes identical to the other built-ins.
- **24 solar terms now sort by the current date**: all 48 terms are ordered starting right after the "This Year" countdown, leading with the term nearest to today and following the 24-term sequence; once a term hits zero and jumps to the next year, it automatically moves to the end (e.g. 2026 Start of Winter goes to the back). Chinese New Year's Eve and Lunar New Year's Day remain immediately after "This Year".
- **UI screen-on now covers the download prompt**: with "Keep UI screen on" enabled, the "new version / download app" prompt page also keeps the screen awake — including the whole APK download. With the switch off, the screen follows the system sleep timeout as before.
- **Clearer update-prompt buttons**: the "new version" page keeps "Ignore this time", while the "downloading" page button "Not now" is renamed to "Cancel download", making it explicit that it aborts the in-progress download — no more overlapping meanings.

What changed in v1.0.0.107:

- **Cleaner download progress**: the progress occupies its own first line — "downloaded X / total Y (percentage)" at a glance — with the status on the second line. The old version crammed three clip counters into one line ("7/39", "downloading 7/36", "9/39 ready") using three different denominators (queue index / batch pending count / global total), which was confusing. Now only one global counter remains: "9/39 ready · downloading《The Skit》", with no duplication.

What changed in v1.0.0.106:

- **Fixed "download progress not visible when tapping Go online"**: the progress row now always shows "downloaded X / total Y (percentage)" up front, all at once — no tapping needed to reveal the percentage. The progress text spans two lines with the status message moved after it, so a long status line can no longer push the numbers off screen.

What changed in v1.0.0.105:

- **About 12 hours of media**: the complete crosstalk/skit pool grew from 4 to 39 full-length items (3–129 minutes each, about 12 hours in total). No more 40-second excerpts.
- **Incremental download**: "Go online" now skips clips already on the device. A failure affects only that one clip; tapping again resumes the rest. Each clip is verified and atomically renamed, so an interruption never leaves a half-written file. The full library is about 2.8GB and can be downloaded in batches.
- **Full clips only for playback**: once any complete clip has been downloaded, only complete clips are queued. The built-in 40-second excerpts are used only when nothing complete is available.
- **12-hour material cycle**: timers longer than 12 hours keep looping; timers over 24 hours still display as years/months/days/hours/minutes/seconds.
- **Subtitles stay aligned**: the first four clips keep their real speech timelines and word-by-word Chinese subtitles; other complete clips have no speech timeline, so no subtitles are shown instead of reusing the wrong one.
- Update progress is still persisted and shown live on the card, and survives leaving the page or rebuilding the list.

What changed in v1.0.0.103:

- **Fixed the real cause of "cannot update media online"**: three of the four source files are faststart (moov at the beginning). The old check only looked for moov near the end of the file, so it always failed once a carrier proxy rewrote Content-Length. Validation now walks the MP4 box chain from the head and accepts both layouts, while still rejecting truncated files.
- **Progress no longer disappears mid-update**: progress state is keyed by timer id, persisted to disk, and restored after list rebuilds, returning from playback, or backgrounding the app.
- **Removed the HEAD pre-flight**: intercepted HEAD requests used to burn 24 seconds before any progress appeared. Downloads now start immediately and use the GET response length to refine the percentage.
- **No more "Preparing video" hang mid-update**: media renaming and opening now share one file lock, so the player can never open a half-renamed file.
- **No more crash on leaving the video page**: the whole teardown path is guarded and `super.onDestroy()` runs in a `finally` block.

What changed earlier in v1.0.0.102:

- Subtitle mappings were snapshotted to an on-disk transaction before swapping, so media and subtitles roll back together; status lines were added to the progress row; the resume dialog gained a close button.

What changed in v1.0.0.100:

- Self-repair and built-in copying are skipped during updates with atomic temp-file renames; MP4 structure validation (ftyp + moov) was added; update callbacks no longer touch destroyed views.

What changed in v1.0.0.99:

- Full-version check moved from HEAD to the download's Content-Length; failed updates restore subtitle mappings exactly; mid-update temp files are preserved; the player is paused before being stopped.

What changed in v1.0.0.98:

- **Update prompt drops the three boxed lines**: the orange "Release notes" heading and the two template lines at the top of the note (a lone "(6215 KB)" size and the "Countdown for Android v1.0.0.97" banner) are gone.
- **The real release notes stay**: the note body is back under a subtle gray "Release notes:" label. Release date / current version / total APK size and all three buttons are unchanged.

Earlier (v1.0.0.97):

- **Media updates are no longer partial clips**: the old-file backup is deleted right after a successful update, so reopening the video page no longer swaps a freshly downloaded full routine back to the built-in 40-second clip.
- **Stricter full-version check**: a download counts as complete only if the server reports an exact length and the downloaded bytes match it.
- **No more crash on leaving the video page**: teardown clears the player reference and all callbacks first, resume position is read from the tick cache.

What changed in v1.0.0.96:

- **Cleaner update prompt**: the "new version found" card drops the orange "Release notes" heading and text, leaving just Release date / Current version / Total APK size with bright cyan labels and bold white values.
- **Download box shows only progress**: the separate "Total APK size" line is gone; only "Downloaded X / total Y (percent)" remains, using 1000-based units.

Earlier (v1.0.0.95):

- **Total APK size shown in both places**: the download box keeps a dedicated "Total APK size" line visible from the moment it opens; the update prompt page shows the same "Total APK size" row, and the action buttons carry the size too.
- **One 1000-based formatter everywhere**: over 1000KB shows MB, over 1000MB shows GB — the update prompt, download box, buttons and live progress all use the same units ("downloaded X / total Y (percent)" uses one unit on both sides). Decimal formatting is locale-stable.
- **Unknown size gets filled in**: when an older update endpoint provides no size, the prompt page quietly asks the server in the background and fills in both the size row and the "Update now" button instead of leaving "size unknown" on screen.

What changed in v1.0.0.93:

- **Total APK size always visible in the download box**: a dedicated "total APK size" line is shown as soon as downloading starts instead of being buried in the release notes; the "Download & install" / "Update now" buttons also show the size. If the update info lacks a size, the app asks the server for it.
- **Sizes use 1000-based units**: once a value reaches 1000 it promotes to the next unit — over 1000KB shows MB, over 1000MB shows GB. The update prompt, buttons and download box all use the same formatter instead of always printing MB with a 1024 divisor. Live progress "downloaded X / total Y (percent)" uses one shared unit on both sides.

What changed in v1.0.0.87:

- **Video starts instantly, always with Chinese subtitles**: the crosstalk / sketch clips are now bundled inside the app itself, so once installed they live on your phone. Tapping Video reads only local files — no network download, no "loading" wait, instant playback with no buffering or stutter. Every clip carries Chinese subtitles: on top of any burned-in captions, an independent Chinese subtitle track is overlaid, so even a clip without built-in captions still shows subtitles automatically. Playback length still follows the timer, chaining random clips if needed; resume, progress display and styling are unchanged.

What changed in v1.0.0.86:

- **Video progress shown as years / months / days, with resume**: for timers longer than 24 hours, the top-left "elapsed / total" overlay no longer shows a huge hour count — it splits the duration into years, months, days, hours, minutes and seconds (a 9999-year timer reads about 9998y 9m 16d 13h 30m 0s). Timers under 24 hours keep the usual MM:SS / HH:MM:SS. If you exit or close a video early, tapping the Video button again shows a matching glass dialog offering "Continue" (resume from the saved position) or "Play a new video" (pick a fresh random clip); the saved position is cleared automatically when the timer ends.

What changed in v1.0.0.85:

- **Video button moved into the button row**: the timer's "Video" button is no longer in the swipe-revealed actions — it now sits on the card itself next to the Animation and Color buttons, with the same glass-chip style. Playback is unchanged: random online crosstalk / sketch clips run for the timer's remaining time, chaining more clips as needed and prefetching to private cache so switching never waits on the network.

What changed in v1.0.0.83:

- **Timers can play video**: timer cards gain a "Video" button in the swipe-revealed actions (timers only). It randomly plays an online crosstalk / sketch clip with burned-in Chinese subtitles for exactly the timer's remaining time — 1 minute left means a 1-minute video, 30 seconds means 30 seconds, and even 9999 years keeps playing to the end. Short clips are chained randomly until the timer expires; each clip is fully downloaded to private cache before playback and the next two are prefetched in the background, so switching never waits on the network. The top-left glass overlay shows "elapsed / total" live; close it any time from the top-right.

What changed in v1.0.0.82:

- **Type the timer amount directly**: the amount dropdown now has a "direct input" field and a "Use" button at the top — type a number and tap Use (or press Enter) instead of scrolling through thousands of entries. The allowed range follows the unit (year 1–9999 / month 1–12 / day 1–31 / hour·minute·second 1–60); empty or out-of-range values are rejected with a hint. Picking from the list still works as before, and the end time is still previewed live, down to the second.

What changed in v1.0.0.81:

- **Amount range follows the unit**: pick 年 (year) and the number goes 1–9999; 月 (month) 1–12; 日 (day) 1–31; 时 / 分 / 秒 (hour / minute / second) 1–60. Changing the unit clamps the current number into the new range (99 becomes 12 when switching to months), so an unavailable value is never shown. Long lists (years) use a recycling list that scrolls smoothly and opens near the current value. The future end time is still previewed live, down to the second.

What changed in v1.0.0.80:

- **Timer refinements**: the bottom-right "＋" fan menu now uses a larger radius, leaving about 16dp of clear space between the round buttons so they are no longer easy to mis-tap. In the timer dialog, the 年 / 月 / 日 / 时 / 分 / 秒 dropdown now opens right against its button (only 2dp apart) and scrolls with a half-screen cap when there are many entries. The amount is now chosen from the same glass dropdown (1–120) instead of being typed in; the future end time is still previewed live, "OK" starts the timer and "Cancel" changes nothing.

What changed in v1.0.0.79:

- **Timer in the plus menu**: tap the bottom-right "＋" → "计时器" to open the same glass dialog. Enter a number and pick 年 / 月 / 日 / 时 / 分 / 秒 (year / month / day / hour / minute / second) from the dropdown; the exact future end time is previewed live (5 minutes shows five minutes from now, change it to 7 and it updates immediately). "OK" creates a second-precise countdown starting at that moment; "Cancel" adds nothing and leaves the list untouched. Colors, display modes, animations, remarks, sounds, floating windows and lock-screen notifications all behave exactly like any other countdown.

What changed in v1.0.0.78:

- **Cleaner screens**: removed the default-visible white explanatory paragraphs from the About page (screen-on, lock-screen notifications, resident medicine notification, update prompt mode, time format and known limitations) so only switches, selectors and live status remain. Removed the long help text and cloud description from the medicine calendar — the cloud line now only shows the last backup time and backup count. Also removed the default-visible white explanation blocks from the medicine reminder and add/edit pages. Titles, buttons, calendar records, statistics, confirmation dialogs and the on-demand "Help" dialog are all unchanged.

What changed in v1.0.0.77:

- **Cloud backups can be deleted, and restore selection is fixed**: the restore confirmation dialog now keeps its selected state correct — the first backup is really checked by default, and choosing another backup makes the highlighted item and the restored backup the same one. A "Delete records" button appears in the medicine calendar only when the cloud has at least one backup. It opens the same glass confirmation dialog, lists each backup with its time and normal / makeup day counts, and deletes one or more checked backups from the cloud. Deleting never changes local medicine records, and the backup count / button visibility refresh immediately. Backup, restore and delete are all token-free.

What changed in v1.0.0.76:

- **No GitHub token for cloud backups**: backups and restores now read/write a fixed cloud file. The token field is gone from the app — nothing to fill in, no `public_repo` scope, no recovery code. Tap "Backup records" and confirm to append a new backup; tap "Restore records" to pick one. Both buttons keep the same glass style and confirmation dialogs. Nothing to fill in after reinstalling or switching phones, and older backups are kept.

What changed in v1.0.0.75:

- **Multiple cloud backups for medicine records**: tapping "Backup records" appends a complete backup
  (creation time, normal / makeup day counts, second-precise times) to the fixed repository file
  `medicine-records.json`. Older backups are never overwritten. Backups happen only after you confirm
  the dialog; record changes no longer overwrite the cloud copy automatically. A GitHub token with the
  `public_repo` scope is needed for backups (stored on the device only — never logged or bundled).
- **Matching button style and confirmation dialogs**: "Backup records" and "Restore records" now use
  the same glass-cyan style as the other buttons, and both open a confirmation dialog. If the cloud has
  no backup, the backup dialog says "There are no medicine backups in the cloud. Back up the medicine
  records now?" If backups exist, each one is listed with its time and normal / makeup day counts.
- **Pick any backup to restore**: with no cloud backup, the restore dialog says restoration is not
  possible and closes on "OK". With backups available, each is listed with its time and normal /
  makeup day counts; select one and tap OK to restore, and the medicine calendar refreshes immediately.
  Restore is fully anonymous — nothing to fill in after reinstalling or switching phones.
- **Year in the note and name updates on rollover**: all 48 solar-term countdowns plus New Year's Eve
  and Chinese New Year's Day now refresh the year in both their note and their title when they roll
  into the next year (e.g. "2026年小寒倒计时 / 距离2026年小寒…" becomes "2027年小寒倒计时 /
  距离2027年小寒…"). New Year's Eve and New Year's Day gain the year in their names too. The card,
  the edit screen and the floating window share the same data, so all of them change together.
- **Your own text is kept**: titles and notes you edited yourself are never overwritten — only the
  factory title, the default note (or a note still carrying the old year) is updated.
- **New Year's Eve and New Year's Day moved up**: they now sit immediately after "This Year" and
  before the 48 solar terms (starting with 小寒). Factory order: every minute → … → Double 12 →
  This Year → New Year's Eve → New Year's Day → 48 solar terms. Upgrades and devices with a custom
  order are rearranged automatically.
- **Solar-term titles follow the year**: when one of the 48 solar-term countdowns rolls into the
  next year, the year in its title updates automatically (e.g. "2026年小寒倒计时" becomes
  "2027年小寒倒计时") on both the card and the floating window; names you edited yourself are kept.
- **All 48 solar-term countdowns moved**: the 48 entries for 2026 / 2027 no longer sit at the top of
  the list; they now come right after the "This Year" countdown, in solar-term order.
- **Added Lunar New Year's Eve and Chinese New Year's Day**: both sit after "This Year" and before
  the 48 solar terms. New Year's Day uses authoritative dates for 2022–2050 (New Year's Eve is
  the day before), with a 19-year-cycle fallback for later years.
- **Both match the "This Year" countdown exactly**: all 12 display modes (standard = days hours
  minutes seconds), editable color, tick animation, remark, sound and opacity, with mode / theme
  color / remark synced to the floating window. At zero they auto-advance to the next year instead
  of freezing at 0.
- **Added the 24 Solar Terms countdown of China (2026 / 2027, 48 entries)**: the 24 terms of 2026 use
  the precise moments published by the Purple Mountain Observatory; the 24 terms of 2027 are cross-checked
  to the minute against multiple calendars. Each entry is fully identical to the ordinary per-second
  countdown — all 12 display modes available, with editable color, tick animation, remark and sound,
  and all features and styling synced to the floating window.
- **Solar-term countdowns auto-advance to the next year at zero**: after a term's moment passes, the
  target automatically rolls to the same term next year instead of freezing at 0; the year and time in
  the remark update along with it.
- **Medicine calendar make-up / undo now ask for confirmation**: both pop the same dark-glass dialog
  (Yes / No); a make-up is stamped with the exact current time, marked with a "补" badge in the calendar
  and records to distinguish it from normal entries, and the month shows how many days were made up
  versus normally recorded.
- **Medicine records are precise to the second and include the weekday**: "yyyy年mm月dd日 星期x hh时:mm分:ss秒".
- **Diagnostic buttons auto-hide by state**: notification check-up, medicine background check, allow
  background run, and enable notifications — each hides itself when everything is OK; if a check errors
  out it is never wrongly hidden, and a "manual notification check" fallback button is shown instead.

Full update history: [Releases](https://github.com/baigao110/daojishi/releases).

---

## Screenshots

| Main list | Add / Edit countdown |
|---|---|
| ![Main countdown list](screenshots/main-list.png) | ![Add / edit countdown](screenshots/add-edit-page.png) |

| Floating window | Medicine calendar |
|---|---|
| ![Floating window](screenshots/floating-window.png) | ![Medicine calendar](screenshots/medicine-calendar.png) |

- Main list: every countdown is a glass card — the remaining time sits right under the title, and
  the button row is always 显示 → 模式 → 动画 → 提示音 (Display → Mode → Animation → Sound)
- Floating window: translucent, floats above other apps; drag it around and adjust its opacity, and
  its seconds tick in sync with the list
- Medicine calendar: solid amber = dose taken, light red = missed, amber outline = today

---

## Features

### Countdown management

- **Free add / edit / delete**: title, target date-time and note are all editable
- **Timer (v1.0.0.79, refined in v1.0.0.92)**: bottom-right "＋" → timer, pick the amount and the year / month / day / hour / minute / second from two matching glass dropdowns, with the future end time previewed live. The number range depends on the unit: year 1–9999 / month 1–12 / day 1–31 / hour·minute·second 1–60, and the amount dropdown also lets you type a number and tap "Use". Timer cards have "Video" and "联网" buttons next to Animation and Color, laid out compactly so the card stays the same size as a regular countdown card: Video plays bundled crosstalk / sketches instantly offline, with word-by-word Chinese subtitles synced to the real speech and moved above the control bar, playing until the timer ends from a 24-hour looping clip pool, chaining clips as needed, resumable after exit, with rewind / pause / forward / speed controls; 联网 refreshes the clips from the web only when all four pass byte-length checks, installs them atomically and rolls back on interruption, with live download progress that can be tapped to show a percentage. Dropdowns hug their buttons, and the fan-menu buttons have wider spacing. OK creates a second-precise countdown; Cancel leaves the list untouched
- **12 display modes** (cycle through them with the 「模式」 Mode button on a card; the mode always
  outputs the unit you picked — the format never changes automatically with the remaining time):

  | Mode | Example |
  |---|---|
  | Standard | 3周5天08:20:15 |
  | Hours | 605时 |
  | Minutes | 36320分 |
  | Seconds | 2179215秒 |
  | Days | 25天 |
  | Hours : Minutes : Seconds | 08:20:15 |
  | Days Hours Minutes Seconds | 25天08:20:15 |
  | Days Hours Minutes | 25天08:20 |
  | Minutes : Seconds | 36320分15秒 |
  | Weeks | 3周 |
  | Weeks Days Hours Minutes Seconds | 3周5天08:20:15 |
  | Milliseconds | 2179215000毫秒 |

- **8 tick animations** (cycle with the 「动画」 Animation button): none / zoom / evaporate / fall /
  pixelate / shatter / burn / shockwave — the animation only affects the **last digit**, and only
  plays when that digit actually changes
- **Per-countdown sound**: tap the sound name on a card to open the system ringtone picker
- **Theme color**: can be set per countdown
- **Long-press a card, drag up / down = reorder**; the order is saved as soon as you let go
  Long-press and then **release in place = enter multi-select delete**; a dragged built-in item
  keeps your custom order separately, without overwriting the factory order
- **Swipe a card left** to reveal 「编辑 / 删除」 (Edit / Delete); swiping right, or cancelling the
  confirmation dialog, slides it back into place automatically

### Floating window

- Show / hide each countdown in the floating window individually
- Drag to move it, tap the title bar to shrink it into a small bar, adjust opacity (20%–100%)
- **Second-by-second sync**: all countdowns share one time base and tick together at the same instant
- Known limitation: while the system 「设置」 Settings screen is in the foreground the floating window
  is temporarily hidden by Android's security enforcement, and comes back automatically when you
  return; if it never shows on any screen, enable 「显示在其他应用上层」 Draw over other apps in
  system settings, and also allow background pop-up in the manufacturer's permission manager

### Daily medicine reminder

- A system notification pops up at **09:00** by default, and you can tap 「**已吃药**」 Taken right on
  the notification to record the day
- The reminder time is changeable any time: open 「关于」 About → 「**提醒时间**」 Reminder time and pick a moment
- Tap 「**吃药提醒：已开启 / 已关闭**」 in About to turn the whole feature off in one tap; once off it
  stops reminding, but already recorded dates are kept
- **Medicine calendar**: see which days were taken and which were missed — solid amber = taken,
  light red = missed, amber outline = today; future days cannot be recorded
  - Use the ‹ › arrows on top to change month; the bottom buttons record / undo today in one tap
  - Tap a past or today's cell to back-fill or undo a record
- **Cloud backup (v1.0.0.77)**: multiple backups are kept in a fixed cloud file. Tap "Backup records"
  to confirm and append one; tap "Restore records" to see every backup's time and normal / makeup day
  counts and pick one to restore (the first one is checked by default, and tapping another one really
  switches the restored backup). When backups exist, "Delete records" appears: the confirmation dialog
  lists every backup's time and normal / makeup day counts, and one or more checked backups can be
  deleted from the cloud. Deleting never touches local medicine records. Backup, restore and delete are
  all anonymous — no token, recovery code or cloud address needed.
- **It keeps reminding after you exit / close the app** (four layers of protection):
  - ① System alarm clock (`setAlarmClock`): highest priority, survives battery saver (Doze) and
    needs no exact-alarm permission
  - ② Exact alarm (`setExactAndAllowWhileIdle`): a second alarm mounted at the same moment, so it
    still fires inside a Doze maintenance window
  - ③ Daily repeating alarm: a fallback in case the system or the ROM cleared the main route; early
    or late triggers never double-notify
  - ④ **Two extra pings after the due time — at +2 minutes and +30 minutes**: catches the case where
    the main route got deferred or cleared
  - ⑤ Background inspection (`JobScheduler`, every 15 minutes, restores itself after a reboot, plus a
    second entry point): if the alarm has disappeared it remounts it; if today's due moment already
    passed with no notification sent it **sends a catch-up notice** (titled 「补发提醒」)
- **The next reminder time can also be changed**: tap 「**下次提醒**」 in About (the button itself
  shows the current time) and specify a concrete year / month / day + time — e.g. if you missed
  09:00 today, move this one to tonight at 20:30. Only the upcoming occurrence changes; after it
  fires the daily fixed time comes back automatically, and you can hit 「恢复常规」 Reset in the field.
  A manually moved occurrence **always fires** (it is exempt from the "one reminder per day /
  already recorded" de-duplication)
- One reminder per day at most; after you tapped 「已吃药」 the day stays quiet
- **Moving 「下次提醒」 pops up a guide** that can take you straight to 「允许后台运行」 Allow background
  activity (battery optimization off); coming back to the foreground also fires any missed reminder
- If nothing arrives, check 「后台自检」 Background self-check on the About page: it lists the next
  reminder time, the alarm mount time, the **last time a reminder was actually sent**, notification
  permission, exact-alarm permission and battery-optimization state — enough to tell "never sent"
  apart from "sent but blocked by the system"

### Built-in countdowns

Built in: **every minute, every 5 minutes, every 10 minutes, every half hour, hourly, daily,
weekly, monthly, this year, Nov 22 midnight, Nov 22 13:30, Double 12, Lunar New Year's Eve,
Chinese New Year's Day and the 48 solar terms of 2026 / 2027**. In the factory order, "This Year"
is followed by New Year's Eve, New Year's Day and then the 48 solar terms (starting with 小寒).

> Note: the entire "华都云境悦府" (Huadu Yunjiang Yuefu) countdown set, GTA6 and Double 11 were
> removed and are no longer built in.

- Rolling types (every minute / every 5 minutes / every 10 minutes / every half hour / hourly /
  daily / weekly / monthly / this year) recompute their target automatically; fixed types stop at 0,
  while solar terms, New Year's Eve and New Year's Day advance to the same moment next year at zero
- The weekly countdown targets the **next Monday 00:00:00**, i.e. the moment this week ends
  (Monday is the first day of the week)
- Built-in entries **can be deleted and edited**, and they **always stay built-in** — editing the
  target time does not demote them to a normal countdown
- Deleting stores a **settings snapshot**, so restoring via 「恢复内置」 Restore built-ins from the 「＋」 menu
  brings back that entry's theme color, display mode, animation, sound, floating-window setting and
  note as they were, and only recomputes the target time
- When all built-in entries are back in the list, the 「恢复内置」 menu item hides itself

#### Display modes of built-in countdowns

Because the cycles differ, "standard mode" shows something different for each built-in entry
(all other modes behave identically for every countdown):

| Built-in entry | Cycle | Standard mode |
| --- | --- | --- |
| Daily | ≤ 24 hours | **xx时xx分xx秒** (weeks / days are always 0) |
| Weekly | ≤ 7 days | **xx天xx时xx分xx秒** (weeks are always 0) |
| Monthly, GTA6 | Long cycle | xx周xx天xx时xx分xx秒 (same as a normal countdown) |

Also, the **daily countdown has no 「天数模式」 Days mode** (it would always show 0 days) — it no
longer appears in the list, the floating window or the editor, and older data that somehow used it
falls back to standard mode automatically.

### Updates and notifications

- Opening the app checks GitHub for a new version automatically; when one exists the update prompt
  shows up and 「立即更新」 Download & install fetches and launches the install inside the app
  - The prompt is a **standalone page** (transparent background + a glass card in the same style as
    the dialog), **not** a system dialog: tools like 「跳过开屏广告 / 弹窗拦截 / 广告过滤」 watch dialog
    windows and will dismiss an update prompt as if it were an ad. Turning it into a normal page and
    deferring it by 800 ms keeps it from being hurt; the download progress shows on the same card
- Two background check routes: `JobScheduler` (network required, every 15 minutes, restores after
  reboot) + an `AlarmManager` fallback (every 2 hours, retry after 30 minutes on failure)
- The About page offers three notification self-check entries: enable notifications / test
  notification / allow background activity (battery optimization off), and shows the background
  check state

---

### If notifications don't arrive

Missing notifications after you exit or close the app — medicine reminders and update notices both
count — is almost never a scheduling problem; it is almost always **the last step getting blocked by
the system**: permission not granted, the notification channel downgraded, or background execution
restricted. All three look identical: the code runs, nothing errors, and nothing shows up.

So start with 「**通知体检**」 Notification checkup on the About page — it walks the gates one by one,
just follow it top to bottom:

- **The bottom primary button names the first thing to fix** — whichever item is not a checkmark, the
  button reads 「**去修第 N 项**」 Fix item N and jumps straight to that setting
- Every row also has its own shortcut button, numbered the same way (「第 N 项·去打开」), so you never
  have to count lines
- **When everything is fine no 「去修」 button is shown**, only a centered 「关闭」 Close
- The numbers are generated from the actual item count (different Android versions check different
  numbers — e.g. below Android 13 there is no "notification permission" item), so they never lines
  up on a fixed list

| Check | What breaks when it fails |
| --- | --- |
| Master notification switch | No notification ever shows |
| Notification permission (Android 13+) | The notification is skipped outright, not even a log line |
| Medicine reminder channel | Demoted to silent notifications or disabled → silently dropped |
| Update channel | Same as above |
| Exact alarm | The trigger may drift (a system alarm + repeating alarm + inspection cover this) |
| Battery optimization | The app is frozen in the background and nothing sends the notification |
| Background activity restriction | The app barely runs in the background |
| Background inspection | Nothing ran for over 3 hours → the trigger chain is broken |

Hardening done on the app side:

- **Notification channels were replaced and raised to the highest level** (they still ring under Do
  Not Disturb and are visible on the lock screen). Once a channel's importance is set the system will
  not let you change it in place, so a disabled channel is now **deleted and recreated
  automatically** instead of being a dead end
- **Medicine reminders use a full-screen alert**: on screen-off / lock screen the medicine page pops
  right in front of you
- **More moments auto-remount the alarm**: boot, over-the-air update (alarms get cleared by
  upgrading), unlock, time change, timezone change and day rollover
- If it notices a notification is blocked when the app opens, it **prompts once** (at most once a
  day, three times in total)

### How soon you get notified about a new version

The app has no push server of its own; it can only **ask GitHub periodically** whether a new version
exists, so "the instant it is published" is not possible. What it does today:

- Background check interval **20 minutes** (plus one system-scheduled route every 15 minutes); a
  first check **1 minute** after boot / unlock / upgrade
- A check immediately every time the app is opened
- While the screen is off (Doze) the system pushes checks later — that is Android's battery-saver
  behaviour and applies to every app

### If an ad-blocking tool closes the update prompt

Tools like 「跳过开屏广告 / 弹窗拦截 / 广告过滤」 rely on an **accessibility service watching the window**,
and dismiss anything that looks like a popup. They cannot block **notification-bar notifications**,
so the About page adds a 「**更新提示**」 Update prompt button with three modes:

| Mode | Behaviour |
| --- | --- |
| Automatic | When a non-system / non-keyboard accessibility service is running, it automatically switches to notification-only |
| Popup | Always show the update prompt page (may be dismissed by those tools) |
| Notification only | Never pop any screen; send just one notification (hardest to block) |

Also, the prompt's deferral was raised from 800 ms to 1.5 s to further avoid the "pops up right when
the app opens" signature used by those blockers. Tapping the notification or pressing
「检查更新」 Check for update manually still opens the prompt page directly — that is the user asking
for it, so it is not downgraded.

## UI reference

| Where | What to do |
|---|---|
| Main list | Each card: title, target time, remaining time, button row (显示 → 模式 → 动画 → sound name) |
| Swipe a card left | Reveals 「编辑 / 删除」 Edit / Delete; swiping right or cancelling the dialog slides it back |
| Long-press and drag a card | Drag up / down to reorder; saved on release |
| Long-press then release in place | Enter "multi-select delete": tick items, then finish to remove |
  The multi-select bar also carries **"Select all" / "Deselect all"**: one tap
  ticks every countdown at once, the other clears them all and leaves multi-select.
| "Select all" in the bar | Tick every countdown at once; "Deselect all" clears |

| 「＋」 bottom-right | Fans out: Add countdown / Timer / About / Restore built-ins (only shown when something is missing) |
| About page | Check for update / **说明** Help / Changelog / Enable notifications / Test notification / Allow background activity / **更新提示方式** Update prompt mode / **通知体检** Notification checkup |
| About · Medicine reminder | Toggle (on / off) · Reminder time (daily) · Next reminder (once) · Medicine calendar · Test reminder · Background self-check |

---

## Download & install

Download the latest APK from Releases and install it directly (you need to allow
「安装未知应用」 Install unknown apps):

<https://github.com/baigao110/daojishi/releases/latest>

Version info inside the app comes from `update.json` in the repository root (versionCode, download
URL and update notes).

---

## Project layout

```
CountdownAndroid/
├─ app/src/main/java/com/baigao/countdown/
│  ├─ MainActivity.kt           Main screen: list, drag ordering, floating-window toggle, restore dialog
│  ├─ Countdown.kt              Data model, display modes (MODE_NAMES), built-in types (BuiltIn), time formatting
│  ├─ CountdownStore.kt         Local storage: save / load (parse / toJson shared by disk and snapshots)
│  ├─ AddEditActivity.kt        Add / edit page
│  ├─ CountdownService.kt       Foreground service that keeps the floating window alive
│  ├─ FloatingView.kt           Floating window view and interaction (drag, collapse, opacity)
│  ├─ CountdownAnimator.kt      8 tick animations
│  ├─ SoundPlayer.kt / SoundNames.kt  Sound playback and name lookup
│  ├─ GlassBackdrop.kt          Liquid-glass backdrop (RenderEffect blur on Android 12+)
│  ├─ UpdateManager.kt          Version check, download & install, changelog, styled dialogs, help
│  ├─ UpdateNotifier.kt         Update notification channel and sending
│  ├─ UpdateCheckJobService.kt  JobScheduler background check
│  ├─ UpdateCheckReceiver.kt    AlarmManager background check (fallback)
│  ├─ MedicineReminder.kt       Medicine reminder: toggle / time / records / alarms / notifications
│  ├─ MedicineCloudSync.kt      Token-free cloud read / write / restore / selective delete of medicine records
│  ├─ MedicineAlarmReceiver.kt  Medicine alarm: sends the notification when due, records on 「已吃药」
│  ├─ MedicineCheckJobService.kt  Background inspection: remount alarms, fire missed reminders
│  ├─ MedicineCalendarActivity.kt  Medicine calendar (month view of taken / missed, back-fillable)
│  └─ AboutActivity.kt          About page
├─ app/src/main/res/            Layouts, drawables (glass_* glass texture), themes
├─ update.json                  Version info (used by the in-app update check)
└─ build_apk.bat                Build and sign script
```

---

## Build

You need JDK 17 + Gradle 8.2 + Android SDK 34 (this repository ships no Gradle Wrapper — it uses the
local toolchain).

```bat
cd CountdownAndroid
build_apk.bat
```

Output: `countdown-android-v1.0.0.x-release.apk` (already zip-aligned and signed with
`countdown-release.jks`).

> Note: if the project path contains non-ASCII characters, keep `android.overridePathCheck=true`
> in `gradle.properties`.

---

## Release checklist

1. `app/build.gradle`: bump `versionCode`, set `versionName`
2. `UpdateManager.kt`: update `CURRENT_VERSION_NAME` and prepend a `CHANGELOG` entry
3. `update.json`: versionCode / versionName / date / apkUrl / htmlUrl / note
4. `build_apk.bat`: keep the old version strings in sync
5. Build → spot-check the APK → sync to GitHub → re-read from the API to verify
6. PATCH the GitHub Release with both **name** (`倒计时安卓版 v1.0.0.38（vXX）`, where vXX is the new
   versionCode) and **body** (the `note` from `update.json`)

The version number supports four segments, `versionToNumber = major*1e6 + minor*1e4 + patch*100 + build`;
**`versionCode` must increase**, and confirm `/releases/latest` points at the new build after publishing.

---

---

`Countdown (Android) BY baigao110`

> 中文版见 [README.md](README.md) —— 可点上面的「简体中文」切回中文版。
