// Yeapps code
#import <UIKit/UIKit.h>
#import <AVFoundation/AVFoundation.h>
#import <CoreMotion/CoreMotion.h>
#import <QuartzCore/QuartzCore.h>
#import "com/whalesense/ScanSession.h"
#import "IOSPrimitiveArray.h"
#import "WSEchoNet022.h"

static NSArray *numbers(IOSDoubleArray *values) {
    NSMutableArray *result = [NSMutableArray arrayWithCapacity:values.length];
    for (NSUInteger i = 0; i < values.length; i++) [result addObject:@([values doubleAtIndex:i])];
    return result;
}

#import "RoomView.h"
static NSArray *objectMarkers(ComWhalesenseScanSession *session) {
    NSMutableArray *list = [NSMutableArray array];
    for (int i=0; i<session.objectCount; i++) {
        [list addObject:@{@"label":[session objectLabelWithInt:i], @"outline":numbers([session objectOutlineWithInt:i])}];
    }
    return list;
}

@interface Scanner : UIViewController
@end

static void saveScan(NSDictionary *scan) {
    if (!scan) return;
    NSMutableDictionary *saved = [scan mutableCopy];
    [saved removeObjectForKey:@"forecast"];
    NSUserDefaults *prefs = [NSUserDefaults standardUserDefaults];
    [prefs setObject:saved forKey:@"room"];
    NSURL *base=[[[NSFileManager defaultManager] URLsForDirectory:NSApplicationSupportDirectory inDomains:NSUserDomainMask] firstObject];
    NSURL *folder=[base URLByAppendingPathComponent:@"Walks" isDirectory:YES];
    NSError *error=nil;
    if(![[NSFileManager defaultManager] createDirectoryAtURL:folder withIntermediateDirectories:YES attributes:@{NSFileProtectionKey:NSFileProtectionCompleteUntilFirstUserAuthentication} error:&error])return;
    [folder setResourceValue:@YES forKey:NSURLIsExcludedFromBackupKey error:nil];
    NSString *identifier=saved[@"id"];
    if(!identifier.length)identifier=NSUUID.UUID.UUIDString;
    NSData *data=[NSJSONSerialization dataWithJSONObject:saved options:0 error:&error];
    if(data){
        [data writeToURL:[folder URLByAppendingPathComponent:[identifier stringByAppendingPathExtension:@"json"]] options:NSDataWritingAtomic error:&error];
        [data writeToURL:[folder URLByAppendingPathComponent:@"latest.json"] options:NSDataWritingAtomic error:&error];
    }
}

@implementation Scanner {
    RoomView *_map;
    UIButton *_toggle;
    AVAudioEngine *_engine;
    AVAudioPlayerNode *_player;
    CMMotionManager *_motion;
    ComWhalesenseScanSession *_session;
    NSOperationQueue *_work;
    NSUInteger _generation;
    BOOL _running, _armed;
    NSString *_scanID;
    double _heading, _lastCheckpoint;
}
- (void)viewDidLoad {
    [super viewDidLoad];
    self.view.backgroundColor=[UIColor colorWithRed:.035 green:.075 blue:.105 alpha:1];
    _map=[RoomView new]; _map.isAccessibilityElement=YES; _map.backgroundColor=self.view.backgroundColor;
    _map.scan=[[NSUserDefaults standardUserDefaults] dictionaryForKey:@"room"];
    NSURL *base=[[[NSFileManager defaultManager] URLsForDirectory:NSApplicationSupportDirectory inDomains:NSUserDomainMask] firstObject];
    NSData *saved=[NSData dataWithContentsOfURL:[base URLByAppendingPathComponent:@"Walks/latest.json"]];
    if(saved){id scan=[NSJSONSerialization JSONObjectWithData:saved options:0 error:nil];if([scan isKindOfClass:NSDictionary.class])_map.scan=scan;}
    _toggle=[UIButton buttonWithType:UIButtonTypeSystem];
    _toggle.configuration=[UIButtonConfiguration filledButtonConfiguration];
    _toggle.tintColor=[UIColor colorWithRed:.10 green:.48 blue:.46 alpha:1];
    [_toggle setTitle:@"Start" forState:UIControlStateNormal];
    [_toggle addTarget:self action:@selector(toggle) forControlEvents:UIControlEventTouchUpInside];
    UIStackView *stack=[[UIStackView alloc] initWithArrangedSubviews:@[_map,_toggle]];
    stack.axis=UILayoutConstraintAxisVertical; stack.spacing=12; stack.translatesAutoresizingMaskIntoConstraints=NO;
    [self.view addSubview:stack]; UILayoutGuide *g=self.view.safeAreaLayoutGuide;
    [NSLayoutConstraint activateConstraints:@[[stack.leadingAnchor constraintEqualToAnchor:g.leadingAnchor constant:14],
        [stack.trailingAnchor constraintEqualToAnchor:g.trailingAnchor constant:-14],
        [stack.topAnchor constraintEqualToAnchor:g.topAnchor constant:12],
        [stack.bottomAnchor constraintEqualToAnchor:g.bottomAnchor constant:-12],[_toggle.heightAnchor constraintEqualToConstant:56]]];
    _work=[NSOperationQueue new]; _work.maxConcurrentOperationCount=1;
    _motion=[CMMotionManager new];
    for (NSString *name in @[UIApplicationWillResignActiveNotification, AVAudioSessionInterruptionNotification,
                              AVAudioSessionMediaServicesWereResetNotification]) {
        [[NSNotificationCenter defaultCenter] addObserver:self selector:@selector(interrupted:) name:name object:nil];
    }
    [[NSNotificationCenter defaultCenter] addObserver:self selector:@selector(route:) name:AVAudioSessionRouteChangeNotification object:nil];
}
- (void)route:(NSNotification *)note {
    NSUInteger reason=[note.userInfo[AVAudioSessionRouteChangeReasonKey] unsignedIntegerValue];
    if (reason==AVAudioSessionRouteChangeReasonOldDeviceUnavailable || reason==AVAudioSessionRouteChangeReasonNewDeviceAvailable)
        [self interrupted:note];
}
- (void)interrupted:(NSNotification *)note {
    dispatch_async(dispatch_get_main_queue(), ^{ if(self->_running) [self stop]; });
}
- (void)stop {
    _generation++; _running=NO; _map.listening=NO; [_map setNeedsDisplay];
    [_motion stopDeviceMotionUpdates];
    if (_armed) { [_engine.inputNode removeTapOnBus:0]; _armed=NO; }
    [_player stop]; [_engine stop]; _engine=nil; _player=nil;
    [[AVAudioSession sharedInstance] setActive:NO withOptions:AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation error:nil];
    ComWhalesenseScanSession *finished = _session;
    _session = nil;
    if (finished) {
        saveScan(_map.scan);
        NSString *identifier=_scanID;
        double heading=_heading;
        NSUInteger stopped = _generation;
        jlong end = (jlong)(CACurrentMediaTime()*1e9);
        [_work addOperationWithBlock:^{
            [finished settleWithLong:end];
            NSDictionary *last = @{@"id":identifier,@"heading":@(heading),@"x":numbers(finished.pathX), @"y":numbers(finished.pathY),
                    @"walls":numbers(finished.segments), @"ranges":numbers([finished rangesWithLong:end]), @"objects":objectMarkers(finished)};
            dispatch_async(dispatch_get_main_queue(), ^{
                saveScan(last);
                if (stopped == self->_generation) { self->_map.scan = last; [self->_map setNeedsDisplay]; }
            });
        }];
    }
    [_toggle setTitle:@"Start" forState:UIControlStateNormal]; _toggle.enabled=YES;
}
- (void)fail:(NSString *)message {
    [self stop];
    UIAlertController *alert=[UIAlertController alertControllerWithTitle:message message:nil preferredStyle:UIAlertControllerStyleAlert];
    [alert addAction:[UIAlertAction actionWithTitle:@"OK" style:UIAlertActionStyleDefault handler:nil]];
    [self presentViewController:alert animated:YES completion:nil];
}
- (void)toggle {
    if (_running) { [self stop]; return; }
    NSUInteger ticket=++_generation;
    _toggle.enabled=NO;
    [[AVAudioSession sharedInstance] requestRecordPermission:^(BOOL allowed){
        dispatch_async(dispatch_get_main_queue(), ^{
            if(ticket!=self->_generation) return;
            if(!allowed) { [self fail:@"Microphone access required"]; return; }
            [self begin:ticket];
        });
    }];
}
- (void)begin:(NSUInteger)ticket {
    _scanID=NSUUID.UUID.UUIDString; _lastCheckpoint=0; _heading=0;
    AVAudioSession *audio=[AVAudioSession sharedInstance]; NSError *error=nil;
    if (![audio setCategory:AVAudioSessionCategoryPlayAndRecord mode:AVAudioSessionModeMeasurement
                    options:AVAudioSessionCategoryOptionDefaultToSpeaker error:&error] ||
        ![audio setPreferredSampleRate:48000 error:&error] || ![audio setActive:YES error:&error]) {
        [self fail:@"Audio unavailable"]; return;
    }
    if (![audio.currentRoute.inputs.firstObject.portType isEqual:AVAudioSessionPortBuiltInMic] ||
        ![audio.currentRoute.outputs.firstObject.portType isEqual:AVAudioSessionPortBuiltInSpeaker]) {
        [self fail:@"Phone speaker required"]; return;
    }
    _engine=[AVAudioEngine new]; _player=[AVAudioPlayerNode new];
    AVAudioInputNode *input=_engine.inputNode;
    AVAudioFormat *format=[input outputFormatForBus:0];
    int rate=(int)llround(format.sampleRate);
    if ((rate!=44100 && rate!=48000) || !format.channelCount || format.commonFormat!=AVAudioPCMFormatFloat32 || format.interleaved) {
        [self fail:@"Unsupported microphone format"]; return;
    }
    ComWhalesenseScanSession *session=[[ComWhalesenseScanSession alloc] initWithInt:rate withLong:(jlong)(CACurrentMediaTime()*1e9)];
    IOSShortArray *pulse=session.pulse;
    AVAudioFormat *mono=[[AVAudioFormat alloc] initStandardFormatWithSampleRate:rate channels:1];
    AVAudioPCMBuffer *tone=[[AVAudioPCMBuffer alloc] initWithPCMFormat:mono frameCapacity:(AVAudioFrameCount)pulse.length];
    tone.frameLength=tone.frameCapacity;
    for (int i=0;i<pulse.length;i++) tone.floatChannelData[0][i]=[pulse shortAtIndex:i]/32768.f;
    [_engine attachNode:_player]; [_engine connect:_player to:_engine.mainMixerNode format:mono];
    WSEchoNet022 *model = [WSEchoNet022 new];
    NSOperationQueue *work=_work;
    NSString *identifier=_scanID;
    int window=session.window;
    NSMutableData *storage=[NSMutableData dataWithLength:window*sizeof(int16_t)];
    __block int cursor=0, skip=0;
    __block jlong captureTime=0;
    [input installTapOnBus:0 bufferSize:512 format:format block:^(AVAudioPCMBuffer *buffer, AVAudioTime *when) {
        if(skip>0) { skip-=(int)buffer.frameLength; return; }
        if(cursor==0) {
            captureTime=(jlong)([AVAudioTime secondsForHostTime:when.hostTime]*1e9);
            dispatch_async(dispatch_get_main_queue(), ^{
                if(ticket==self->_generation) [self->_player scheduleBuffer:tone completionHandler:nil];
            });
        }
        int count=MIN(window-cursor,(int)buffer.frameLength);
        short *out=storage.mutableBytes;
        for(int i=0;i<count;i++) out[cursor+i]=(short)lrintf(fmaxf(-1,fminf(1,buffer.floatChannelData[0][i]))*32767);
        cursor+=count;
        if(cursor==window) {
            NSData *copy=[storage copy]; jlong stamp=captureTime;
            cursor=0; skip=rate/4;
            if(work.operationCount>12) return;
            [work addOperationWithBlock:^{
                IOSShortArray *pcm=[IOSShortArray arrayWithShorts:(const jshort *)copy.bytes count:window];
                IOSFloatArray *profile = [session analyzeWithShortArray:pcm withLong:stamp];
                [session captureWithFloatArray:[model infer:profile] withLong:stamp];
                NSDictionary *map=@{@"id":identifier,@"heading":@(self->_heading),@"x":numbers(session.pathX),@"y":numbers(session.pathY),
                    @"walls":numbers(session.segments),@"ranges":numbers([session rangesWithLong:stamp+360000000]),
                    @"forecast":numbers([session forecastWithLong:stamp+360000000]), @"objects":objectMarkers(session)};
                dispatch_async(dispatch_get_main_queue(), ^{
                    if(ticket==self->_generation) {
                        self->_map.scan=map; [self->_map setNeedsDisplay];
                        double now=CACurrentMediaTime();
                        if(now-self->_lastCheckpoint>=2){self->_lastCheckpoint=now;[work addOperationWithBlock:^{saveScan(map);}];}
                    }
                });
            }];
        }
    }];
    _armed=YES;
    if(![_engine startAndReturnError:&error]) { [self fail:@"Audio unavailable"]; return; }
    _session=session;
    [_player play]; _map.listening=YES; _map.scan=nil; [_map setNeedsDisplay]; _running=YES; _toggle.enabled=YES;
    [_toggle setTitle:@"Stop" forState:UIControlStateNormal];
    if(_motion.deviceMotionAvailable) {
        _motion.deviceMotionUpdateInterval=.04;
        __block double origin=NAN;
        [_motion startDeviceMotionUpdatesUsingReferenceFrame:CMAttitudeReferenceFrameXArbitraryZVertical toQueue:work
            withHandler:^(CMDeviceMotion *m,NSError *motionError) {
                if(!m || motionError) return;
                CMAcceleration a=m.userAcceleration,g=m.gravity;
                double yaw=m.attitude.yaw;
                if(!isfinite(origin)) origin=yaw;
                self->_heading=remainder((origin-yaw)*180/M_PI,360);
                double vertical=-9.80665*(a.x*g.x+a.y*g.y+a.z*g.z);
                double rotation=hypot(hypot(m.rotationRate.x,m.rotationRate.y),m.rotationRate.z);
                [session motionWithLong:(jlong)(m.timestamp*1e9) withDouble:vertical
                    withDouble:remainder((origin-yaw)*180/M_PI,360) withBoolean:hypot(hypot(a.x,a.y),a.z)<.035 && rotation<.15];
            }];
    }
}
@end

@interface Scene : UIResponder <UIWindowSceneDelegate>
@property(nonatomic,strong) UIWindow *window;
@end
@implementation Scene
- (void)scene:(UIScene *)scene willConnectToSession:(UISceneSession *)session options:(UISceneConnectionOptions *)options {
    self.window=[[UIWindow alloc] initWithWindowScene:(UIWindowScene *)scene];
    self.window.rootViewController=[Scanner new]; [self.window makeKeyAndVisible];
}
@end

@interface App : UIResponder <UIApplicationDelegate>
@end
@implementation App
- (UISceneConfiguration *)application:(UIApplication *)app configurationForConnectingSceneSession:(UISceneSession *)session options:(UISceneConnectionOptions *)options {
    UISceneConfiguration *c=[[UISceneConfiguration alloc] initWithName:@"Room" sessionRole:session.role];
    c.delegateClass=Scene.class; return c;
}
@end
int main(int argc,char **argv) {
    @autoreleasepool { return UIApplicationMain(argc,argv,nil,NSStringFromClass(App.class)); }
}
