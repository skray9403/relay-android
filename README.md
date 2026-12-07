# Relay — Native Android Automation Suite (Phases 1, 2 & 3)

Combines **Apple Shortcuts** (typed `@prev` Magic Variable block pipelines, Share Sheet, Quick Settings tiles, interactive Menu/Input prompts), **Pixel Rules** (Wi-Fi/Bluetooth/Charging/Battery/Geofence Enter & Exit rules), and **Tasker / MacroDroid** (constraints, global/local `%variables`, Accessibility UI automation, Notification Listener, Shizuku privileged shell/radio toggles, Locale/Tasker Plugin bridge, Rhino JavaScript engine, floating Overlay Scenes, and optional Root `su`).

## Build in Termux (JDK 21 + Android SDK 37)

```bash
mkdir -p ~/relay_build && cd ~/relay_build
unzip -o ~/storage/downloads/relay-android-phase1-2-3.zip -d ~/relay_build
cd ~/relay_build/relay-android
export JAVA_HOME="$PREFIX/lib/jvm/java-21-openjdk"
export ANDROID_HOME="$HOME/android-sdk"
gradle assembleDebug -Pandroid.aapt2FromMavenOverride="$PREFIX/bin/aapt2"
```

Output APK: `app/build/outputs/apk/debug/app-debug.apk`
