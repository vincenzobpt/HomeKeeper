# HomeKeeper

Android app for the TCL NXTPAPER (T952K). When you leave the black-and-white paper mode, the phone always sets the TCL launcher as Home again. HomeKeeper puts back the launcher you chose in the app, right away.

## Install

1. Start [Shizuku](https://shizuku.rikka.app/) on the phone.
2. Download `HomeKeeper-<version>.apk` from [Releases](https://github.com/vincenzobpt/HomeKeeper/releases) and install it with adb: `adb install HomeKeeper-<version>.apk`. Do not install it from a file manager: Play Protect blocks apps with an accessibility service that are installed from a file.
3. Open HomeKeeper, allow Shizuku, then turn on the accessibility service and the Recents lock.
4. Pick your launcher in the list.

## How it works

- In paper mode, Home becomes `com.tct.book`. When you go back to normal mode, TCL sets `com.tcl.android.launcher` and ignores the saved choice.
- When paper mode turns on, `com.tct.onetouchbooster` (TCL's SmartManager) force-stops every running or recent app, including the Shizuku app. Apps with an active accessibility service are the exception: it only kills their background processes (`CommSuperUtils.clearRecentApps` / `clearRunningApps`).
- That is why HomeKeeper has an accessibility service, `KeeperService`. Android keeps it running and the TCL cleaner skips it. It does not read screen content: it only watches which app comes to the front.
- A check starts in two cases: when a launcher window comes to the front, and when TCL changes one of these settings: `secure/tct_ink_mode_paper_activated`, `system/last_default_launcher`, `global/record_last_mode_change`.
- If Home is neither the chosen launcher nor `com.tct.book`, the app runs `cmd role add-role-holder android.app.role.HOME <launcher>`. It checks again after 2.5 s, and tries up to 3 times.
- Commands go straight to the Shizuku server (`Shizuku.newProcess`, private, called through reflection). A user service is not used: starting one needs the Shizuku app, and the TCL cleaner force-stops it (`provider is null`).
- After the restore, TCL leaves its own Home on screen. For about 6 s the app reads the focused activity (`dumpsys window`, line `mFocusedApp`). If it is another launcher's Home, it sends the HOME intent from the shell (`am start -a MAIN -c HOME`), which opens the chosen launcher. On this TCL `performGlobalAction(GLOBAL_ACTION_HOME)` returns false: the app tries it first, then uses the shell.
- The launcher list is read again before every check. The service can restart while the phone is in paper mode, and at that moment the list can be incomplete.
- TCL's power saver (`NormalPowerSaveManager`, "stop black app") stops apps while the screen is off, and a force-stop turns the accessibility service off. Apps in `system/recents_task_locked_state` (the Recents lock) are left alone. HomeKeeper adds itself to that list and, when you open it, turns the accessibility service back on through Shizuku.
- Do not disable the TCL launcher: with gesture navigation it provides the Recents screen.
- The system log (`adb logcat -s HomeKeeper`) shows every screen check.

## Requirements

- Shizuku running, with permission granted to HomeKeeper. The TCL runs the thedjchi fork: turn on "Start on boot", or start it by hand after every reboot.
- The accessibility service on. The "Turn on" button enables it through Shizuku; if Shizuku is not ready, it opens the Accessibility settings.
- Install the APK with adb, not from a file manager (see Install).

## Build

```bash
export JAVA_HOME=/path/to/jdk-21
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleRelease
```

Sign the APK with your own key. Keep the key: an update signed with a different key means uninstalling the app, and losing the Shizuku permission.

```bash
BT=$ANDROID_HOME/build-tools/36.1.0
$BT/zipalign -f -p 4 app/build/outputs/apk/release/app-release-unsigned.apk aligned.apk
$BT/apksigner sign --ks <keystore.jks> --ks-key-alias <alias> --out HomeKeeper-<version>.apk aligned.apk
```

The icon comes from `design/icon.svg`. The same shapes are in `app/src/main/res/drawable/ic_launcher_*.xml`.

## License

Copyright (C) 2026 Vincenzo Buonomano. Released under the [GNU GPL-3.0](LICENSE), with an additional term under section 7(b) described in [NOTICE](NOTICE). Anyone who distributes HomeKeeper or a work based on it must keep the attribution "Based on HomeKeeper by Vincenzo Buonomano — https://github.com/vincenzobpt/HomeKeeper". It goes in the documentation and, if there is one, in the About or credits screen.
