# Changelog

All notable changes to this project are documented here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [0.6.1] - 2027-01-01

### Fixed

- The screen stays on while you record and while your words are turned into text, instead of going dark after a few seconds.

## [0.6.0] - 2027-01-01

### Added

- **Questionnaires** that agents show as a page with buttons can be answered on the watch: one question to a screen, swipe or answer to go on, and all answers go out as one message. Sounds on the page play on the watch. Leaving halfway keeps your answers. See [docs/questionnaires.md](docs/questionnaires.md).
- Pages an agent shows appear in the thread with their title, and so do messages it shows you while it is still working.

## [0.5.0] - 2027-01-01

### Added

- **Add more** after a recording: say another sentence and it joins the one before, as often as you like, before you send. Also for answers and new threads.
- **Redo last part** records only the last sentence again and keeps the rest.

### Changed

- Cancelling, swiping away or saying nothing during an extra recording keeps what you already said.
- The screen after a recording has more room: no title, and after an addition it opens at the new words.

## [0.4.0] - 2027-01-01

Pair the watch once more after this update to see pictures in your agents' answers.

### Added

- **Alerts you can answer.** The watch buzzes when an agent needs you or finishes. Allow or decline a command, pick an answer, or reply by voice, all from the alert. Turn on **Alerts at once** in the phone app; without it alerts can be up to half an hour late.
- **Pictures** in threads: small in the text, a tap opens them full screen. Double tap, pinch or turn the bezel to zoom.
- **New** marks answers you have not read, right below what needs you. Opening a thread on the watch marks it as read in T3 Code too.
- A microphone button in every thread: one tap and you are talking.

### Changed

- Long answers start short, with **Read all** below.
- The thread list is tighter: a smaller header, and one-line titles for threads you have already seen.
- **Stop** moved away from Reply and asks first.
- The "Needs you" tile has two bigger rows and says how old it is.

### Fixed

- Installing on the watch no longer crashes on phones with Android 12.
- Long commands show in full before you approve them.

## [0.3.1] - 2026-12-31

### Fixed

- A thread that never ran in this version of T3 Code, such as one imported from an older one, no longer counts as working and no longer leads the list.
- A thread whose agent waits on background work or subagents counts as working, as in T3 Code, on the home screen, the tiles and the complications. One that waits on something only you can finish, such as a sign-in, counts as needing you.

## [0.3.0] - 2026-12-31

First version of T3 Watch, based on Wear Code 0.2.0.

### Added

- The phone app installs the watch app over wireless debugging and sends it every later version; the watch installs those by itself.

### Changed

- One inbox that puts what needs you first, and a redesign for the 40 mm Galaxy Watch 8.

### Fixed

- A failed read of the saved servers no longer erases the other paired servers.

## [0.2.0] - 2026-11-28

### Added

- Server voice with cleanup in every text field where it helps: project search, thread rename and typed answers to an agent's question, next to the system's own dictation. Each field sends its own cleanup instructions and your project and branch names as known words.
- "Open on phone" on every pending request, for questions that need a bigger screen.
- Loading screens with the Wear Code mark and a short label of what is loading.

### Fixed

- Questions that do not forbid a typed answer now offer one, as on the phone and desktop.
- Spoken project names match their written spelling ("wear code" finds "wear-code").
- The welcome screen no longer flashes for a frame on launch.

## [0.1.0] - 2026-11-28

First public release of Wear Code.

### Added

- Thread shelves (Active, Working, Snoozed, Settled) as horizontal pages, with older settled threads paged in from the server.
- Chat-style thread view with Markdown, grouped tool calls, older history, subagents and tappable links.
- Approvals, questions, replies (steer, queue or restart), stop, continue, model and provider changes, voice recording with server transcription and cleanup.
- New threads with machine, project, provider, model, reasoning and access pickers.
- Long-press menu: pin, settle, snooze (presets or date and time), rename, regenerate title, archive, delete.
- Tiles (agents, needs you, quick actions) and complications (waiting, working, most urgent thread, new thread).
- Route selection across LAN, tailnet and T3 Connect addresses.
- Phone companion that pairs the watch from T3 Code's pairing QR.
- English plus 9 more languages.
