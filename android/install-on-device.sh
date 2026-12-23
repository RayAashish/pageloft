#!/usr/bin/env bash
set -e

ADB="$HOME/Library/Android/sdk/platform-tools/adb"
APK="app/build/outputs/apk/release/app-release.apk"

if [ ! -f "$APK" ]; then
    echo "Building release APK..."
    ./gradlew assembleRelease
fi

echo "=========================================================="
echo "Installing PageLoft on connected Android device"
echo "=========================================================="

DEVICE_ID=$($ADB devices | grep -w "device" | awk '{print $1}' | head -n 1)

if [ -z "$DEVICE_ID" ]; then
    echo "No device found. Connect an Android device via USB and enable USB debugging."
    exit 1
fi

echo "Found device: $DEVICE_ID"
$ADB -s "$DEVICE_ID" install -r -d "$APK"

echo "Launching PageLoft..."
$ADB -s "$DEVICE_ID" shell am start -n com.readmaster.app/.MainActivity

echo "Installed & launched successfully!"
