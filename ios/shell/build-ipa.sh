#!/usr/bin/env bash
# Builds Tryptify for iPhone, on a Mac.
#
#   ios/shell/build-ipa.sh                   ios/build/ipa/tryptify.ipa, for a phone
#   ios/shell/build-ipa.sh --simulator       ios/build/ipa/simulator/Tryptify.app
#
#   --debug                  Kotlin's debug framework: quicker to link, slower to run
#                            (the simulator's default; --release is the phone's)
#   --shell-only             the shell's own test app (ios/shell/hello) in place of Tryptify
#   --without-visualizer     without MilkDrop, should projectM not build
#   --skip-gradle            the framework an earlier run linked
#
# The .ipa carries no signature of Apple's, only the ad-hoc one every program
# must have: the tool that puts it on a phone (AltStore, SideStore, Sideloadly)
# signs it for its owner. With IOS_P12_BASE64, IOS_P12_PASSWORD and
# IOS_PROFILE_BASE64 in the environment it is signed with those instead.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
platform=device; config=""; shell_only=false; skip_gradle=false; native_options=()
for option in "$@"; do
    case "$option" in
        --simulator) platform=simulator ;;
        --debug) config=Debug ;;
        --release) config=Release ;;
        --shell-only) shell_only=true ;;
        --skip-gradle) skip_gradle=true ;;
        --without-visualizer) native_options+=("$option") ;;
        *) echo "build-ipa.sh: $option?" >&2; exit 2 ;;
    esac
done
min=18.0
if [ $platform = device ]; then
    sdk=iphoneos; triple=arm64-apple-ios$min; kotlin=IosArm64; platform_name=iPhoneOS; config="${config:-Release}"
else
    sdk=iphonesimulator; triple=arm64-apple-ios$min-simulator; kotlin=IosSimulatorArm64; platform_name=iPhoneSimulator; config="${config:-Debug}"
fi
lower() { tr '[:upper:]' '[:lower:]' <<<"$1"; }
step() { printf '\n== %s (%ss)\n' "$1" "$SECONDS"; }
fail() { echo "build-ipa.sh: $1" >&2; exit 1; }

out="$root/ios/build/ipa"; work="$out/$platform-work"
[ $platform = device ] && app="$work/Payload/Tryptify.app" || app="$out/simulator/Tryptify.app"
rm -rf "$work" "$app"; mkdir -p "$work" "$app"

step "C++"
"$root/ios/native/build.sh" $platform ${native_options[@]+"${native_options[@]}"}
native="$root/ios/build/native/$platform/out/libtryptify_native.a"

step "Kotlin: $config framework"
framework="$root/ios/app/build/bin/${kotlin/Ios/ios}/$(lower $config)Framework"
if ! $skip_gradle; then
    gradle_options=(-p "$root/ios" --console=plain --stacktrace)
    $shell_only && gradle_options+=(-Ptryptify.shellOnly=true)
    "$root/gradlew" "${gradle_options[@]}" ":app:link${config}Framework$kotlin"
fi
[ -d "$framework/TryptifyKit.framework" ] || fail "no framework in $framework"
# The names ios/shell/app/TryptifyMain.h gives by hand.
for name in installNativeFind: MainViewController openUrlUrl: didEnterBackground willEnterForeground; do
    grep -qF ")$name" "$framework/TryptifyKit.framework/Headers/TryptifyKit.h" || fail "Main.kt gives no $name: ios/shell/app/TryptifyMain.h"
done
$shell_only || python3 "$root/ios/native/generate_jni.py" check "$root/ios/app/build/ported" "$root/ios/app/src"

step "Info.plist, icon"
version="$(sed -nE 's/^ *versionName *= *"([^"]+)".*/\1/p' "$root/app/build.gradle.kts" | head -1)"
build="$(sed -nE 's/^ *versionCode *= *([0-9]+).*/\1/p' "$root/app/build.gradle.kts" | head -1)"
[ -n "$version" ] && [ -n "$build" ] || fail "no versionName and versionCode in app/build.gradle.kts"
plist="$app/Info.plist"
cp "$here/app/Info.plist" "$plist"
set_key() { /usr/libexec/PlistBuddy -c "Delete :$1" "$plist" >/dev/null 2>&1 || true; /usr/libexec/PlistBuddy -c "Add :$1 $2 $3" "$plist"; }
set_key CFBundleShortVersionString string "$version"
set_key CFBundleVersion string "$build"
set_key CFBundleSupportedPlatforms array ""
/usr/libexec/PlistBuddy -c "Add :CFBundleSupportedPlatforms:0 string $platform_name" "$plist"
set_key DTPlatformName string $sdk
set_key DTPlatformVersion string "$(xcrun --sdk $sdk --show-sdk-version)"
set_key DTSDKName string "$sdk$(xcrun --sdk $sdk --show-sdk-version)"
set_key DTSDKBuild string "$(xcrun --sdk $sdk --show-sdk-build-version)"
set_key DTXcode string "$(xcodebuild -version | awk 'NR==1 {split($2, v, "."); printf "%02d%d%d", v[1], v[2], v[3]}')"
set_key DTXcodeBuild string "$(xcodebuild -version | awk 'NR==2 {print $3}')"
python3 "$here/icon.py" "$work"
xcrun actool "$work/Assets.xcassets" --compile "$app" --platform $sdk --minimum-deployment-target $min \
    --app-icon AppIcon --target-device iphone --target-device ipad --output-format human-readable-text \
    --output-partial-info-plist "$work/icon.plist" --errors --warnings
[ -f "$app/Assets.car" ] || fail "actool made no Assets.car"
/usr/libexec/PlistBuddy -c "Merge $work/icon.plist" "$plist"
plutil -convert binary1 "$plist"
cp "$here/app/PrivacyInfo.xcprivacy" "$app/"
printf 'APPL????' > "$app/PkgInfo"

step "Strings, pictures, fonts and assets"
if $shell_only; then
    echo "The shell's own app has none."
else
    python3 "$root/ios/standins/resources/generate.py" --bundle "$app"
    [ -d "$app/content" ] || fail "generate.py wrote no content folder"
    # The licences ios/native/audio's libraries ask to be shown, and anything else a part of the app brings.
    [ -d "$root/ios/native/audio/bundle" ] && cp -R "$root/ios/native/audio/bundle/." "$app/content/"
    # The songs the app tries itself with (simulator.sh).
    if [ $platform = simulator ]; then
        mkdir -p "$app/content/assets/selftest"; find "$here/selftest/songs" -maxdepth 1 -type f -exec cp {} "$app/content/assets/selftest/" \;
    fi
fi

step "Link"
sysroot="$(xcrun --sdk $sdk --show-sdk-path)"
clang=(xcrun --sdk $sdk clang -target $triple -isysroot "$sysroot")
for source in main AppDelegate SceneDelegate; do
    "${clang[@]}" -c -Os -fobjc-arc -fmodules -Wall -Werror=objc-method-access -F "$framework" "$here/app/$source.m" -o "$work/$source.o"
done
link_options=()
if [ $platform = simulator ]; then
    # A simulator app is not really signed, so what it may do is written in the program itself.
    # Without a team's name its keychain answers that an entitlement is missing.
    cat > "$work/simulated.xcent" <<'XCENT'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>application-identifier</key><string>TRYPTIFY00.tf.tryptify.ios</string>
<key>keychain-access-groups</key><array><string>TRYPTIFY00.tf.tryptify.ios</string></array>
</dict></plist>
XCENT
    xcrun derq query -f xml -i "$work/simulated.xcent" -o "$work/simulated.der" --raw
    link_options+=(-Wl,-sectcreate,__TEXT,__entitlements,"$work/simulated.xcent" -Wl,-sectcreate,__TEXT,__ents_der,"$work/simulated.der")
fi
swift="$(dirname "$(dirname "$(xcrun --find swiftc)")")/lib/swift/$sdk"
xcrun --sdk $sdk clang++ -target $triple -isysroot "$sysroot" -ObjC -dead_strip \
    -F "$framework" "$work"/*.o -framework TryptifyKit "$native" \
    -L "$swift" -L "$sysroot/usr/lib/swift" -Wl,-rpath,/usr/lib/swift \
    -lz -lsqlite3 -framework Foundation -framework UIKit -framework AVFoundation -framework AudioToolbox \
    -framework CoreAudio -framework CoreMedia -framework Accelerate -framework Security -framework SystemConfiguration \
    $(grep -q 'tryptify_jni_table_visualizer' "$root/ios/build/native/$platform/generated/jni_find.cpp" && echo -framework OpenGLES) \
    $(cat "$root/ios/build/native/$platform/out/link.txt" 2>/dev/null || true) \
    ${link_options[@]+"${link_options[@]}"} -Wl,-map,"$out/$platform-link.map" -o "$app/Tryptify"
# The names of what is inside, kept beside the app for reading a crash.
cp "$app/Tryptify" "$out/$platform-Tryptify.unstripped"
# On the simulator they stay in it: a crash report and Kotlin's own stack traces name functions then.
[ $platform = simulator ] || xcrun strip -S -x "$app/Tryptify"

step "Sign"
entitlements="$here/app/Tryptify.entitlements"
if [ $platform = device ] && [ -n "${IOS_P12_BASE64:-}" ] && [ -n "${IOS_PROFILE_BASE64:-}" ]; then
    keychain="$work/sign.keychain-db"; secret="$(uuidgen)"
    base64 --decode <<<"$IOS_P12_BASE64" > "$work/sign.p12"
    base64 --decode <<<"$IOS_PROFILE_BASE64" > "$app/embedded.mobileprovision"
    security create-keychain -p "$secret" "$keychain"
    security unlock-keychain -p "$secret" "$keychain"
    security import "$work/sign.p12" -k "$keychain" -P "${IOS_P12_PASSWORD:-}" -T /usr/bin/codesign >/dev/null
    security set-key-partition-list -S apple-tool:,apple: -s -k "$secret" "$keychain" >/dev/null
    rm -f "$work/sign.p12"
    security cms -D -i "$app/embedded.mobileprovision" > "$work/profile.plist"
    /usr/libexec/PlistBuddy -x -c "Print :Entitlements" "$work/profile.plist" > "$work/profile.entitlements"
    identity="$(security find-identity -v -p codesigning "$keychain" | awk 'NR==1 {print $2}')"
    security list-keychains -d user -s "$keychain" $(security list-keychains -d user | tr -d '"')
    codesign --force --sign "$identity" --keychain "$keychain" --entitlements "$work/profile.entitlements" "$app"
    security delete-keychain "$keychain"
elif [ $platform = device ]; then
    codesign --force --sign - --timestamp=none --generate-entitlement-der --entitlements "$entitlements" "$app"
else
    codesign --force --sign - --timestamp=none "$app"
fi
codesign --verify --strict --verbose=2 "$app"

step "Check"
[ "$(xcrun lipo -archs "$app/Tryptify")" = arm64 ] || fail "not an arm64 program"
built="$(xcrun vtool -show-build "$app/Tryptify")"
echo "$built"
grep -qE "platform $([ $platform = device ] && echo 'IOS$' || echo IOSSIMULATOR)" <<<"$built" || fail "built for another platform"
grep -qE "minos $min" <<<"$built" || fail "its minimum system is not iOS $min"
for key in CFBundleIdentifier CFBundleShortVersionString CFBundleVersion MinimumOSVersion UIBackgroundModes \
           UIApplicationSceneManifest CFBundleIcons UILaunchScreen CADisableMinimumFrameDurationOnPhone; do
    /usr/libexec/PlistBuddy -c "Print :$key" "$plist" >/dev/null || fail "Info.plist has no $key"
done
# Every library it loads must be the system's own: nothing else is in the app.
foreign="$(xcrun otool -L "$app/Tryptify" | tail -n +2 | awk '{print $1}' | grep -vE '^(/usr/lib/|/System/Library/)' || true)"
[ -z "$foreign" ] || fail "it loads libraries that are not there: $foreign"
echo "Tryptify $version ($build) for $platform_name, $(du -sh "$app" | cut -f1) unpacked, program $(du -h "$app/Tryptify" | cut -f1)"

if [ $platform = device ]; then
    step "Pack"
    ipa="$out/tryptify.ipa"
    rm -f "$ipa"
    (cd "$work" && zip -qry -9 "$ipa" Payload)
    unzip -tq "$ipa"
    ls -l "$ipa"
    shasum -a 256 "$ipa"
fi
