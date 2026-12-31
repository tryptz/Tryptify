#import "AppDelegate.h"

@implementation AppDelegate

- (BOOL)application:(UIApplication *)application didFinishLaunchingWithOptions:(NSDictionary *)launchOptions {
    return YES;
}

- (UISceneConfiguration *)application:(UIApplication *)application
    configurationForConnectingSceneSession:(UISceneSession *)session
                                   options:(UISceneConnectionOptions *)options {
    // The one in Info.plist.
    return [[UISceneConfiguration alloc] initWithName:@"Tryptify" sessionRole:session.role];
}

/// Downloads went on in a URLSession of the system's while the app was not
/// running, and are done. Kotlin's code that owns such a session listens for
/// this and calls the handler once it has taken them in.
- (void)application:(UIApplication *)application
    handleEventsForBackgroundURLSession:(NSString *)identifier
                      completionHandler:(void (^)(void))completionHandler {
    [NSNotificationCenter.defaultCenter postNotificationName:@"TryptifyBackgroundURLSession"
                                                      object:identifier
                                                    userInfo:@{@"identifier" : identifier, @"completionHandler" : [completionHandler copy]}];
}

@end
