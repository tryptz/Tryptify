// Tryptify for iPhone starts here. The app itself is Kotlin (TryptifyKit);
// this gives it its native functions, a window and what the system says to it.
@import UIKit;

#import "AppDelegate.h"
#import "TryptifyMain.h"

// ios/native: the C++ by name, and freeing what it gave (jni/include/jni.h).
extern void *tryptify_jni_find(const char *symbol);
extern void tryptify_jni_free(void *result);

int main(int argc, char *argv[]) {
    @autoreleasepool {
        // Before anything else: Kotlin's first line may already want a native function.
        [TryptifyKitMainKt installNativeFind:(void *)&tryptify_jni_find free:(void *)&tryptify_jni_free];
        return UIApplicationMain(argc, argv, nil, NSStringFromClass([AppDelegate class]));
    }
}
