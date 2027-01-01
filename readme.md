# T3 Watch

Your [T3 Code](https://github.com/pingdotgg/t3code) agents on a Wear OS watch: see who needs you, answer, approve, reply by
voice and start new work without taking out your phone. Made for the 40 mm Galaxy Watch 8; works on Wear OS 3 and newer.

<img src="docs/media/screens.png" alt="Six watch screens: the thread list, an answer with a picture, a question with its options, an alert with an Allow once button, a long answer with Read all, and the Needs you tile" />

> [!IMPORTANT]
> Unofficial. Not affiliated with, endorsed by or maintained by T3 Tools, Inc. or Google.

## Install and update

With [Obtainium](https://github.com/ImranR98/Obtainium) on your phone: **Add app**, paste this address, **Add**, then **Install**.

```
https://github.com/YacobBY/t3-watch
```

That one app is for the **phone**. It puts the watch app on your watch (once, over Wi-Fi or your phone's hotspot) and sends
every later version there by itself. [INSTALL.md](INSTALL.md) has every step, and what to do without Obtainium.

## What it does

- **Alerts you can answer**: allow or decline a command, pick an answer, or reply by voice, straight from the alert.
- **One inbox**: what needs you first, then answers you have not read, then agents at work.
- **Threads made for a small screen**: long answers start short, pictures open full screen, tool calls are grouped.
- **Voice everywhere**: with T3 Code's own transcription when your server has it, else the watch's dictation.
- **Questionnaires**: a page of questions from your agent becomes one question to a screen; swipe through, listen, tap or speak, and send all
  answers at once ([how it works](docs/questionnaires.md)).
- **Start work**: pick a project, model and access mode, then say what you want.
- **Triage**: pin, settle, snooze, rename, archive or delete a thread from a long press.
- **Tiles and complications**: who needs you, quick actions, agents working, the most urgent thread.
- **Anywhere**: the watch talks to your server itself, over your own network or T3 Connect.
- Ten languages: English, Chinese, French, German, Japanese, Korean, Portuguese (Brazil), Russian, Spanish and Swedish. Installing on the watch is explained in English only.

## Privacy

The watch talks only to your own T3 Code server, and loads pictures from the web when an agent's answer embeds one. There is
no account, no analytics and no other server. [security.md](security.md) explains how the session is protected and what the
optional notification access on the phone does.

## Build it yourself

You need JDK 17 and an Android SDK with `platforms;android-37.2`.

| Task | Command |
| --- | --- |
| Run the tests | `./gradlew :core:test :app:testDebugUnitTest :mobile:testDebugUnitTest` |
| Build a version into `dist/` | `./build.sh 0.4.0` (needs your own signing key, see the script) |
| Install from a computer instead of the phone | `./install-watch.sh` |

`core/` is the T3 Code client without Android, `app/` the watch app and `mobile/` the phone app. [AGENTS.md](AGENTS.md) has the
rules the code follows, and [docs/](docs/readme.md) the design notes.

## Credits

T3 Watch is based on [Wear Code](https://github.com/leynier/wear-code) by Leynier Gutiérrez González, who built the
connection to T3 Code and most of the watch app. [MIT license](license). "T3 Code" is a trademark of T3 Tools, Inc. and only
says which server this app talks to.
