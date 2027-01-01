# Install T3 Watch

You need the watch and an Android phone (Android 12 or newer) that it is connected to. No computer.

## 1. The phone app

In [Obtainium](https://github.com/ImranR98/Obtainium), tap **Add app**, paste `https://github.com/YacobBY/t3-watch`, tap
**Add** and then **Install**. Android asks once whether Obtainium may install apps; allow that.

Without Obtainium: download `t3-watch-<version>.apk` from the
[latest release](https://github.com/YacobBY/t3-watch/releases/latest) and open it.

If a Samsung phone refuses, turn off **Settings > Security and privacy > Auto Blocker** while installing.

## 2. The watch app (once)

Open **T3 Watch** on the phone and tap **Install on watch**. The app shows these steps too:

1. **Same Wi-Fi.** On the watch: **Settings > Connections > Wi-Fi**. Without Wi-Fi, turn on the phone's hotspot and
   connect the watch to that.
2. **Developer options.** On the watch: **Settings > About watch > Software information**, tap **Software version** five times.
3. **Wireless debugging.** On the watch: **Settings > Developer options**, turn on **ADB debugging**, then **Wireless
   debugging**, and tap **Pair new device**. Leave that screen open.
4. Type the six digits from the watch into the phone and tap **Install on watch**.

The phone turns wireless debugging off again when it is done.

## 3. Pair with T3 Code

In T3 Code, create a pairing link under **Settings > Sharing & access** and copy it. In T3 Watch on the phone, tap
**Paste pairing link**, or scan the QR code from another screen. The watch talks to your server itself.

## 4. Alerts at once (optional)

The watch looks for news every half hour. To hear at once, open T3 Watch on the phone, go to **Alerts at once** and tap
**Allow notification access**. If the switch is greyed out: long-press the T3 Watch icon, **App info**, the three dots at the
top, **Allow restricted settings**, and try again. T3 Code on the phone must have its own notifications on.

Two buzzes for the same thing? T3 Code's phone notifications also show on the watch. Turn those off in **Galaxy Wearable >
Watch settings > Notifications**, for T3 Code.

Which alerts you get is set on the watch: **Settings** (the sliders at the top of the list) **> Alerts on the watch**.

## Updates

Obtainium tells you about a new version; tap **Update**. The phone app then sends the new watch app over Bluetooth, and the
watch installs it by itself, usually within a few minutes. If you had T3 Watch open on the watch just before, it can take
half an hour. The phone app shows which version the watch has.

Coming from a version before 0.4.0? Pair the watch once more (step 3) to see pictures in your agents' answers. Everything
else keeps working without that.

## Make it quick to reach

- **Tile:** swipe left from the watch face past the last tile, tap **Add tiles**, choose one of the T3 Watch tiles.
- **Watch face:** hold the face, **Customize**, pick a complication slot, choose **T3 Watch**.
- **Button:** **Settings > Buttons and gestures > Double press** (on some versions under **Advanced features**), choose **T3 Watch**.

## If it does not work

| You see | Try |
| --- | --- |
| The phone does not find the watch | Turn off a VPN on the phone and keep the watch screen on. Then **Type its address**: the watch shows it on the **Pair new device** screen, and the other port on the **Wireless debugging** screen. |
| The watch leaves Wi-Fi | Put it on the charger while installing. |
| "T3 Watch from another source" | Tap **Replace**, then pair with T3 Code again. |
| The watch does not get an update | Open T3 Watch on the phone with the watch nearby. It says what is wrong and offers **Install again**. |
| A picture says "Pair again to see it" | The watch may not read files on your computer yet. Create a new pairing link in T3 Code and do step 3 again. |
| The watch is lost or sold | T3 Code > **Settings > Sharing & access**, revoke **T3 Watch**. |

## From a computer

With the watch and the computer on the same Wi-Fi, `./install-watch.sh` installs the watch app and pairs it with the
T3 Code server on that computer.
