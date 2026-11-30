// Yeapps code
#import <UIKit/UIKit.h>
#import <AVFoundation/AVFoundation.h>
#import <CoreMotion/CoreMotion.h>
#import <QuartzCore/QuartzCore.h>
#import "com/whalesense/ScanSession.h"
#import "IOSPrimitiveArray.h"

static NSArray *numbers(IOSDoubleArray *values) {
    NSMutableArray *result = [NSMutableArray arrayWithCapacity:values.length];
    for (NSUInteger i = 0; i < values.length; i++) [result addObject:@([values doubleAtIndex:i])];
    return result;
}

@interface RoomView : UIView
@property(nonatomic,copy) NSDictionary *scan;
@end

@implementation RoomView
- (void)drawRect:(CGRect)rect {
    NSArray *xs = self.scan[@"x"], *ys = self.scan[@"y"], *walls = self.scan[@"walls"];
    double extent = 3;
    for (NSNumber *n in xs) extent = MAX(extent, fabs(n.doubleValue)+2);
    for (NSNumber *n in ys) extent = MAX(extent, fabs(n.doubleValue)+2);
    for (NSNumber *n in walls) extent = MAX(extent, fabs(n.doubleValue)+1);
    double x = [xs.lastObject doubleValue], y = [ys.lastObject doubleValue];
    for (NSNumber *r in self.scan[@"ranges"]) extent = MAX(extent, MAX(fabs(x),fabs(y))+r.doubleValue);
    CGFloat scale = MIN(self.bounds.size.width*.45, self.bounds.size.height*.39)/extent;
    CGContextRef c = UIGraphicsGetCurrentContext();
    CGContextSaveGState(c);
    CGContextTranslateCTM(c, CGRectGetMidX(self.bounds), CGRectGetMidY(self.bounds));
    CGContextScaleCTM(c, scale, -scale*.70);
    CGContextSetLineWidth(c, 1/scale);
    CGContextSetRGBStrokeColor(c, .09,.18,.23,1);
    for (int i = -ceil(extent); i <= ceil(extent); i++) {
        CGContextMoveToPoint(c,i,-extent); CGContextAddLineToPoint(c,i,extent);
        CGContextMoveToPoint(c,-extent,i); CGContextAddLineToPoint(c,extent,i);
    }
    CGContextStrokePath(c);
    CGContextSetLineWidth(c, 2/scale);
    CGContextSetRGBStrokeColor(c,.30,.65,.85,.9);
    for (NSUInteger i=0; i<MIN(xs.count,ys.count); i++) {
        CGPoint p = CGPointMake([xs[i] doubleValue],[ys[i] doubleValue]);
        if (i==0) CGContextMoveToPoint(c,p.x,p.y); else CGContextAddLineToPoint(c,p.x,p.y);
    }
    CGContextStrokePath(c);
    CGContextSetRGBFillColor(c,.51,.67,.86,1);
    for (NSUInteger i=0;i<MIN(xs.count,ys.count);i++) {
        double radius=2/scale;
        CGContextFillEllipseInRect(c,CGRectMake([xs[i] doubleValue]-radius,[ys[i] doubleValue]-radius,2*radius,2*radius));
    }
    CGContextSetRGBStrokeColor(c,.30,.92,.82,1);
    for (NSNumber *r in self.scan[@"ranges"]) {
        double d=r.doubleValue;
        CGContextStrokeEllipseInRect(c,CGRectMake(x-d,y-d,2*d,2*d));
    }
    for (NSUInteger i=0;i+3<walls.count;i+=4) {
        double a=[walls[i] doubleValue], b=[walls[i+1] doubleValue];
        double e=[walls[i+2] doubleValue], f=[walls[i+3] doubleValue];
        CGContextMoveToPoint(c,a,b); CGContextAddLineToPoint(c,e,f);
        CGContextAddLineToPoint(c,e,f+.4); CGContextAddLineToPoint(c,a,b+.4); CGContextClosePath(c);
        CGContextSetRGBFillColor(c,.22,.70,.80,.24); CGContextDrawPath(c,kCGPathFillStroke);
    }
    CGContextSetRGBFillColor(c,.8,1,1,1);
    CGContextFillEllipseInRect(c,CGRectMake(x-4/scale,y-4/scale,8/scale,8/scale));
    CGContextRestoreGState(c);
    NSMutableArray *labels=[NSMutableArray array];
    for (NSNumber *r in self.scan[@"ranges"]) [labels addObject:[NSString stringWithFormat:@"%.2f m",r.doubleValue]];
    NSString *measurements=[labels componentsJoinedByString:@"   "];
    [measurements drawAtPoint:CGPointMake(8,8) withAttributes:@{NSFontAttributeName:[UIFont preferredFontForTextStyle:UIFontTextStyleBody], NSForegroundColorAttributeName:UIColor.whiteColor}];
    self.accessibilityLabel=measurements.length ? measurements : @"Sonar map";
}
@end

@interface Scanner : UIViewController
@end

@implementation Scanner {
    RoomView *_map;
    UIButton *_toggle;
    AVAudioEngine *_engine;
    AVAudioPlayerNode *_player;
    CMMotionManager *_motion;
    NSOperationQueue *_work;
    NSUInteger _generation;
    BOOL _running, _armed;
}
- (void)viewDidLoad {
    [super viewDidLoad];
    self.view.backgroundColor=[UIColor colorWithRed:.035 green:.075 blue:.105 alpha:1];
    _map=[RoomView new]; _map.isAccessibilityElement=YES; _map.backgroundColor=self.view.backgroundColor;
    _map.scan=[[NSUserDefaults standardUserDefaults] dictionaryForKey:@"room"];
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
    _generation++; _running=NO;
    [_motion stopDeviceMotionUpdates];
    if (_armed) { [_engine.inputNode removeTapOnBus:0]; _armed=NO; }
    [_player stop]; [_engine stop]; _engine=nil; _player=nil;
    [_work cancelAllOperations];
    [[AVAudioSession sharedInstance] setActive:NO withOptions:AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation error:nil];
    if (_map.scan) [[NSUserDefaults standardUserDefaults] setObject:_map.scan forKey:@"room"];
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
    NSOperationQueue *work=_work;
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
                [session captureWithShortArray:pcm withLong:stamp];
                NSDictionary *map=@{@"x":numbers(session.pathX),@"y":numbers(session.pathY),
                    @"walls":numbers(session.segments),@"ranges":numbers([session rangesWithLong:stamp+360000000])};
                dispatch_async(dispatch_get_main_queue(), ^{
                    if(ticket==self->_generation) { self->_map.scan=map; [self->_map setNeedsDisplay]; }
                });
            }];
        }
    }];
    _armed=YES;
    if(![_engine startAndReturnError:&error]) { [self fail:@"Audio unavailable"]; return; }
    [_player play]; _map.scan=nil; [_map setNeedsDisplay]; _running=YES; _toggle.enabled=YES;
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
