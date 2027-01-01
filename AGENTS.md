# T3 Watch

An unofficial Wear OS client for T3 Code, plus a phone app that installs, updates and pairs it. Based on [Wear Code](https://github.com/leynier/wear-code), whose package names it keeps. It talks to an unmodified T3 Code server over the same public protocol as the official clients. Not affiliated with T3 Tools, Inc. or Google; keep it that way in code, copy and assets (no T3 logos, icons or "T3 Code" as a product name).

## Layout

- `core/`: pure JVM (Kotlin). Pairing and DPoP (`auth/`), the Effect RPC client over WebSocket (`rpc/`), one connection per environment with route selection (`client/EnvironmentClient.kt`), and the domain (`domain/`: thread shelves, requests, commands, model catalog, Markdown, subagents). No Android imports here.
- `app/`: the Wear OS app (Compose for Wear OS Material 3). `data/` holds the Keystore, stores and the repository; `ui/` the screens; `widget/` and `tile/` the tiles and complications; `alerts/` the notifications and their buttons; `update/` the self-update.
- `mobile/`: the phone app (Compose Material 3, CameraX + ML Kit QR). It carries the watch APK, installs it over wireless debugging (`adb/`), sends updates and pairing links over the Wearable Data Layer, and tells the watch when T3 Code posted a notification (`T3CodeAlerts`).
- `docs/`: design notes (spec, design, tasks, tests, decisions). Update `docs/02-design.md` when a decision it records changes.

## Build and verify

```sh
./gradlew :core:test :app:testDebugUnitTest :mobile:testDebugUnitTest     # always, after any change in core or app logic
./gradlew :app:lintDebug :mobile:lintDebug      # lint errors fail release builds
./gradlew :app:assembleDebug :mobile:assembleDebug
```

- Requires JDK 17 and Android SDK `platforms;android-37.2` (`compileSdk { version = release(37) { minorApiLevel = 2 } }`).
- `./build.sh <version>` builds a release and `./publish.sh <version>` puts it on GitHub, where Obtainium finds it. Releases must keep the signing key in `~/.config/t3-watch`.
- Raise the `shell-v` number in `data/Stores.kt` when the decoding of thread rows changes meaning.
- A release build fails silently if lint fails: check the APK timestamp before installing.
- Install over wireless ADB. Wake the watch (`adb shell input keyevent KEYCODE_WAKEUP`) before driving its UI; the first tap on a dim screen only wakes it.
- Integration tests (`IntegrationTest`, `ShellDumpTest`, `DemoResetTest`) only run with `WEARCODE_*` env vars against a T3 Code **dev** server using the Replay provider. Never point them at a real server.

## Protocol ground rules

- Mirror what T3 Code's own clients do (`packages/client-runtime`, `apps/mobile` in pingdotgg/t3code) and cite the file in a short comment when porting a rule.
- RPC frames: Request, Chunk + Ack (always ack), Exit, Interrupt, Ping/Pong. Commands go through `orchestration.dispatchCommand`; never replay a command automatically.
- Ask only for the scopes the watch needs (`orchestration:read`, `orchestration:operate`, `relay:read`, `filesystem:read` for pictures in answers).
- Routes are untrusted hints: verify the environment ID before sending credentials and never downgrade an HTTPS-paired session to HTTP.
- Secrets stay on the watch: Keystore keys, encrypted session store, no tokens in logs.

## Style

- Kotlin, 4-space indent, no wildcard imports. Prefer small pure functions in `core` with unit tests over logic in composables.
- Comments only for constraints the code cannot show (1–3 lines).
- User-facing strings go in `res/values*/strings.xml` for all 10 locales (en, es, zh, pt-BR, fr, de, ja, ko, ru, sv). Reuse T3 Code's own translations for its concepts (Steer, Queue, Settle…).
- UI: centre screen titles, standalone actions, notes and empty states; left-align list rows with a title and subtitle and all message text. Secondary in-thread controls are compact pills.

## Git

- Conventional Commits, lowercase English subjects (`fix(app): reply pill no longer clips on round screens`).
- One change per pull request; describe the change, how you verified it on a watch or emulator, and any risk.
