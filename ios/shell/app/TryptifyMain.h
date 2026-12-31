// What the shell calls in Kotlin: ios/app/.../tf/tryptify/ios/Main.kt, by the
// names Kotlin/Native gives (build-ipa.sh checks them against its header).
// That header is not imported: it declares every class of the app, and one
// Kotlin name that is also a C macro (ByteOrder.BIG_ENDIAN is) stops it compiling.
@import UIKit;

@interface TryptifyKitMainKt : NSObject
+ (void)installNativeFind:(void *)find free:(void *)free;
+ (UIViewController *)MainViewController;
+ (void)openUrlUrl:(NSString *)url;
+ (void)didEnterBackground;
+ (void)willEnterForeground;
@end
