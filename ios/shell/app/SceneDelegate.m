#import "SceneDelegate.h"
#import "TryptifyMain.h"

@implementation SceneDelegate {
    // Files opened from another app or from Files, which stay readable for as long as we hold them.
    NSMutableArray<NSURL *> *_opened;
}

- (void)scene:(UIScene *)scene willConnectToSession:(UISceneSession *)session options:(UISceneConnectionOptions *)options {
    if (![scene isKindOfClass:[UIWindowScene class]]) return;
    _opened = [NSMutableArray array];
    self.window = [[UIWindow alloc] initWithWindowScene:(UIWindowScene *)scene];
    // The app's own black, so nothing white shows before Compose has drawn.
    self.window.backgroundColor = UIColor.blackColor;
    self.window.rootViewController = [TryptifyKitMainKt MainViewController];
    [self.window makeKeyAndVisible];
    // What the app was started with.
    [self open:options.URLContexts];
    for (NSUserActivity *activity in options.userActivities) [self continueActivity:activity];
}

/// A tryptify:// link (a sign-in coming back), or a song to play.
- (void)scene:(UIScene *)scene openURLContexts:(NSSet<UIOpenURLContext *> *)contexts {
    [self open:contexts];
}

/// An https://tryptify.com link.
- (void)scene:(UIScene *)scene continueUserActivity:(NSUserActivity *)activity {
    [self continueActivity:activity];
}

- (void)sceneDidEnterBackground:(UIScene *)scene {
    [TryptifyKitMainKt didEnterBackground];
}

- (void)sceneWillEnterForeground:(UIScene *)scene {
    [TryptifyKitMainKt willEnterForeground];
}

- (void)open:(NSSet<UIOpenURLContext *> *)contexts {
    for (UIOpenURLContext *context in contexts) {
        NSURL *url = context.URL;
        // A file from another app's folder is read where it is. The right to
        // read it goes with the NSURL, so that is kept while its path is played.
        if (url.isFileURL && [url startAccessingSecurityScopedResource]) [_opened addObject:url];
        [TryptifyKitMainKt openUrlUrl:url.absoluteString];
    }
}

- (void)continueActivity:(NSUserActivity *)activity {
    if ([activity.activityType isEqualToString:NSUserActivityTypeBrowsingWeb] && activity.webpageURL) {
        [TryptifyKitMainKt openUrlUrl:activity.webpageURL.absoluteString];
    }
}

@end
