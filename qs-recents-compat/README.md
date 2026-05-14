# QuickSwitch Recents Compat

Experimental LSPosed/Vector compatibility module for devices where the normal
QuickSwitch overlay route cannot reliably make Lawnchair act as the QuickStep
recents provider.

This module was built and tested for:

- Nubia/RedMagic `NX789J`
- Android 15 / SDK 35
- KernelSU
- Vector/LSPosed CLI version code `3043`
- Lawnchair 15 Beta 3 with package name `app.lawnchair.play`

## What It Does

- Redirects SystemUI's QuickStep service binding to Lawnchair.
- Forces the framework recents component to
  `app.lawnchair.play/com.android.quickstep.RecentsActivity`.
- Grants the minimum recents/input/task permissions that Lawnchair needs on the
  tested ROM.
- Patches Android 15 and Nubia framework mismatches that crash Lawnchair's
  QuickStep path, including `Trace.instantForTrack`, `InputMonitorCompat`,
  taskbar insets, restricted secure settings, and `Service.getUserId`.

This is not a general launcher compatibility layer. It does not add QuickStep
support to launchers that do not already ship Lawnchair/Launcher3 QuickStep
classes.

## Supported Lawnchair Package

Current build target:

```text
app.lawnchair.play
```

Other Lawnchair package names such as `app.lawnchair.nightly` are not enabled in
this build. To test another package, change `DEFAULT_TARGET_PACKAGE` in
`app/src/main/java/com/example/vectortoast/LegacyToastEntry.java`, rebuild, and
add that package to the Vector/LSPosed scope.

## Build

```bash
./preflight.sh
./build_debug.sh
./build_debug.sh :app:assembleRelease
```

The build requires JDK 17 and Android SDK. If they are not auto-detected, set
`JDK_HOME` or `JAVA_HOME`, and `ANDROID_HOME` or `ANDROID_SDK_ROOT`.

On Windows, use PowerShell 7 and the Gradle wrapper:

```powershell
$env:JDK_HOME = 'C:\Users\lcc\.jdks\jbr-17.0.6'
$env:JAVA_HOME = $env:JDK_HOME
$env:ANDROID_HOME = 'C:\Users\lcc\AppData\Local\Android\Sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
.\gradlew.bat "-Dorg.gradle.java.home=$env:JDK_HOME" ':app:assembleDebug'
```

The release build is signed with Gradle's debug signing config. This keeps the
experimental APK installable without storing a private release keystore in the
repository.

## Install And Scope

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
./install_and_scope.sh
adb reboot
```

Default scope:

```text
android/0
system/0
app.lawnchair.play/0
com.android.systemui/0
com.zte.mifavor.launcher/0
```

For a different stock launcher package, override it:

```bash
STOCK_LAUNCHER_PKG=com.example.stocklauncher ./install_and_scope.sh
```

If Vector CLI is unavailable or older than version code `3043`, install the APK
and add the same scopes manually in Vector/LSPosed Manager.

## Important Safety Notes

- Do not write files into real `/product`, `/system`, or `/vendor`.
- This module does not need Magic Mount-rs.
- On devices where the normal QuickSwitch module or Magic Mount-rs causes boot
  hangs, keep those modules disabled while testing this LSPosed/Vector route.
- If a KernelSU boot rescue is needed, use the device's KernelSU rescue gesture
  to boot with modules disabled, then disable the failing module before
  rebooting again.

## Verify

After reboot:

```bash
adb shell su root sh -c 'pm dump dev.codex.qsrecentscompat | grep -E "versionCode|versionName"'
adb shell su root sh -c '/data/adb/lspd/cli scope ls dev.codex.qsrecentscompat'
adb shell su root sh -c 'cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME'
adb shell su root sh -c 'dumpsys activity services app.lawnchair.play | grep -n -A40 TouchInteractionService'
```

Expected installed version for this build:

```text
versionCode=45
versionName=0.4.14-trace-track-compat
```
