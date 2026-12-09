// The presence through the Discord app on the phone, with Discord's Social SDK.
//
// The SDK is not in the repository (app/build.gradle.kts looks for it in
// app/libs-private/), so this file is only built when a build has it.
//
// Every call here comes from one Kotlin thread (DiscordSocialPresence), the
// SDK's callbacks included: they run inside nativeTick, which calls
// RunCallbacks. So nothing here is shared between threads but the last
// result, which Kotlin may read from the same thread anyway.

#define DISCORDPP_IMPLEMENTATION
#include "discordpp.h"

#include <android/log.h>
#include <jni.h>

#include <memory>
#include <optional>
#include <string>

namespace {

constexpr const char* kTag = "DiscordSdk";

std::shared_ptr<discordpp::Client> gClient;
uint64_t gApplicationId = 0;
std::string gLastResult;

std::optional<std::string> text(JNIEnv* env, jstring value) {
    if (value == nullptr) return std::nullopt;
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return std::nullopt;
    std::string out(chars);
    env->ReleaseStringUTFChars(value, chars);
    if (out.empty()) return std::nullopt;
    return out;
}

int priorityOf(discordpp::LoggingSeverity severity) {
    switch (severity) {
        case discordpp::LoggingSeverity::Verbose: return ANDROID_LOG_VERBOSE;
        case discordpp::LoggingSeverity::Info: return ANDROID_LOG_INFO;
        case discordpp::LoggingSeverity::Warning: return ANDROID_LOG_WARN;
        default: return ANDROID_LOG_ERROR;
    }
}

}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_tf_monochrome_android_data_presence_DiscordSocialNative_nativeStart(
        JNIEnv*, jclass, jlong applicationId) {
    const auto id = static_cast<uint64_t>(applicationId);
    if (gClient && gApplicationId == id) return JNI_TRUE;
    gClient.reset();
    gClient = std::make_shared<discordpp::Client>();
    gClient->AddLogCallback(
        [](std::string message, discordpp::LoggingSeverity severity) {
            __android_log_print(priorityOf(severity), kTag, "%s", message.c_str());
        },
        discordpp::LoggingSeverity::Info);
    gClient->SetApplicationId(id);
    gApplicationId = id;
    gLastResult.clear();
    __android_log_print(ANDROID_LOG_INFO, kTag, "client ready");
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_tf_monochrome_android_data_presence_DiscordSocialNative_nativeUpdate(
        JNIEnv* env, jclass,
        jint type, jint statusDisplay,
        jstring details, jstring state,
        jstring largeImage, jstring largeText,
        jstring smallImage, jstring smallText,
        jlong startMs, jlong endMs,
        jstring buttonLabel, jstring buttonUrl) {
    if (!gClient) return;
    discordpp::Activity activity;
    // The SDK says it fills the name in itself, from "the current game". A
    // phone has none, and the card read "Listening to Game" (2026-12-09), so
    // it is named here. If Discord overwrites it anyway, it still says Game.
    activity.SetName("Tryptify");
    activity.SetType(static_cast<discordpp::ActivityTypes>(type));
    activity.SetStatusDisplayType(static_cast<discordpp::StatusDisplayTypes>(statusDisplay));
    activity.SetDetails(text(env, details));
    activity.SetState(text(env, state));

    discordpp::ActivityAssets assets;
    assets.SetLargeImage(text(env, largeImage));
    assets.SetLargeText(text(env, largeText));
    assets.SetSmallImage(text(env, smallImage));
    assets.SetSmallText(text(env, smallText));
    activity.SetAssets(assets);

    if (startMs > 0) {
        discordpp::ActivityTimestamps timestamps;
        timestamps.SetStart(static_cast<uint64_t>(startMs));
        if (endMs > startMs) timestamps.SetEnd(static_cast<uint64_t>(endMs));
        activity.SetTimestamps(timestamps);
    }

    auto label = text(env, buttonLabel);
    auto url = text(env, buttonUrl);
    if (label && url) {
        discordpp::ActivityButton button;
        button.SetLabel(*label);
        button.SetUrl(*url);
        activity.AddButton(button);
        __android_log_print(ANDROID_LOG_INFO, kTag, "button \"%s\" -> %s",
                            label->c_str(), url->c_str());
    }

    // Kotlin waits for the answer to this update: the last one's must not
    // pass for it.
    gLastResult.clear();
    gClient->UpdateRichPresence(activity, [](discordpp::ClientResult result) {
        gLastResult = result.Successful() ? "ok" : result.Error();
        __android_log_print(result.Successful() ? ANDROID_LOG_INFO : ANDROID_LOG_WARN, kTag,
                            "rich presence: %s", gLastResult.c_str());
    });
}

JNIEXPORT void JNICALL
Java_tf_monochrome_android_data_presence_DiscordSocialNative_nativeTick(JNIEnv*, jclass) {
    discordpp::RunCallbacks();
}

JNIEXPORT jstring JNICALL
Java_tf_monochrome_android_data_presence_DiscordSocialNative_nativeLastResult(
        JNIEnv* env, jclass) {
    if (gLastResult.empty()) return nullptr;
    return env->NewStringUTF(gLastResult.c_str());
}

JNIEXPORT void JNICALL
Java_tf_monochrome_android_data_presence_DiscordSocialNative_nativeStop(JNIEnv*, jclass) {
    if (gClient) gClient->ClearRichPresence();
    discordpp::RunCallbacks();
    gClient.reset();
    gApplicationId = 0;
}

}  // extern "C"
