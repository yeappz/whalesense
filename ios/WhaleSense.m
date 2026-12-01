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
@property(nonatomic) BOOL listening;
@end

static NSArray *objectMarkers(ComWhalesenseScanSession *session) {
    NSMutableArray *list = [NSMutableArray array];
    for (int i=0; i<session.objectCount; i++) {
        [list addObject:@{@"label":[session objectLabelWithInt:i], @"outline":numbers([session objectOutlineWithInt:i])}];
    }
    return list;
}

static BOOL isFurnitureSide(NSArray *objects, double ax, double ay, double bx, double by) {
    for (NSDictionary *object in objects) {
        NSArray *p = object[@"outline"];
        if (p.count != 8) continue;
        for (NSUInteger i = 0; i < 8; i += 2) {
            NSUInteger j = (i + 2) % 8;
            double x = [p[i] doubleValue], y = [p[i+1] doubleValue];
            double u = [p[j] doubleValue], v = [p[j+1] doubleValue];
            if ((hypot(ax-x,ay-y) <= .18 && hypot(bx-u,by-v) <= .18)
                    || (hypot(bx-x,by-y) <= .18 && hypot(ax-u,ay-v) <= .18)) return YES;
        }
    }
    return NO;
}

@implementation RoomView
- (void)drawRect:(CGRect)rect {
    NSArray *xs = self.scan[@"x"], *ys = self.scan[@"y"], *walls = self.scan[@"walls"];
    double extent = 3;
    for (NSNumber *n in xs) extent = MAX(extent, fabs(n.doubleValue)+2);
    for (NSNumber *n in ys) extent = MAX(extent, fabs(n.doubleValue)+2);
    for (NSNumber *n in walls) extent = MAX(extent, fabs(n.doubleValue)+1);
    double x = [xs.lastObject doubleValue], y = [ys.lastObject doubleValue];
    for (NSNumber *r in self.scan[@"ranges"]) extent = MAX(extent, MAX(fabs(x),fabs(y))+r.doubleValue);
    CGRect plot = UIEdgeInsetsInsetRect(self.bounds, UIEdgeInsetsMake(64, 0, 44, 0));
    if (CGRectIsEmpty(plot)) return;
    CGFloat scale = MIN(plot.size.width*.45, plot.size.height*.39)/extent;
    CGContextRef c = UIGraphicsGetCurrentContext();
    CGContextSaveGState(c);
    CGContextClipToRect(c,plot);
    CGContextTranslateCTM(c, CGRectGetMidX(plot), CGRectGetMidY(plot));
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
        if (isFurnitureSide(self.scan[@"objects"],a,b,e,f)) continue;
        CGContextMoveToPoint(c,a,b); CGContextAddLineToPoint(c,e,f);
        CGContextAddLineToPoint(c,e,f+.4); CGContextAddLineToPoint(c,a,b+.4); CGContextClosePath(c);
        CGContextSetRGBFillColor(c,.22,.70,.80,.24); CGContextDrawPath(c,kCGPathFillStroke);
    }
    CGContextSetRGBFillColor(c,.8,1,1,1);
    CGContextFillEllipseInRect(c,CGRectMake(x-4/scale,y-4/scale,8/scale,8/scale));
    NSArray *prediction = self.listening ? self.scan[@"forecast"] : nil;
    if (prediction.count >= 5) {
        double hx = [prediction[2] doubleValue], hy = [prediction[3] doubleValue];
        CGFloat dash[] = {5/scale, 4/scale}, radius = 7/scale;
        if (prediction.count == 8) CGContextSetRGBStrokeColor(c,.34,.94,.86,1);
        else CGContextSetRGBStrokeColor(c,.60,.80,1,1);
        CGContextSetLineDash(c,0,dash,2);
        CGContextMoveToPoint(c,[prediction[0] doubleValue],[prediction[1] doubleValue]);
        CGContextAddLineToPoint(c,hx,hy);
        CGContextStrokePath(c);
        CGContextSetLineDash(c,0,NULL,0);
        CGContextStrokeEllipseInRect(c,CGRectMake(hx-radius,hy-radius,2*radius,2*radius));
        if (prediction.count == 8) {
            CGContextSetRGBFillColor(c,.34,.94,.86,1);
            CGContextFillEllipseInRect(c,CGRectMake([prediction[6] doubleValue]-radius/2,
                    [prediction[7] doubleValue]-radius/2,radius,radius));
        }
    }
    CGContextRestoreGState(c);
    CGContextSaveGState(c);
    CGContextClipToRect(c,plot);
    UIColor *violet = [UIColor colorWithRed:.83 green:.74 blue:1 alpha:1];
    for (NSDictionary *marker in self.scan[@"objects"]) {
        NSArray *outline = marker[@"outline"];
        if (outline.count != 4 && outline.count != 8) continue;
        CGPoint mid = CGPointZero;
        UIBezierPath *shape = [UIBezierPath bezierPath];
        UIBezierPath *symbol = [UIBezierPath bezierPath], *risers = [UIBezierPath bezierPath];
        CGFloat lift = outline.count == 8 ? 17 : 29;
        for (NSUInteger i=0; i<outline.count; i+=2) {
            CGPoint p = CGPointMake(CGRectGetMidX(plot)+scale*[outline[i] doubleValue],
                    CGRectGetMidY(plot)-scale*.70*[outline[i+1] doubleValue]);
            if (i==0) [shape moveToPoint:p]; else [shape addLineToPoint:p];
            CGPoint top = CGPointMake(p.x,p.y-lift);
            if (i==0) [symbol moveToPoint:top]; else [symbol addLineToPoint:top];
            [risers moveToPoint:p]; [risers addLineToPoint:top];
            mid.x += p.x*2/outline.count; mid.y += p.y*2/outline.count;
        }
        if (outline.count==8) {
            [shape closePath]; [symbol closePath];
            [[violet colorWithAlphaComponent:.30] setFill]; [symbol fill];
        }
        [violet setStroke]; risers.lineWidth=1.5; [risers stroke];
        symbol.lineWidth=2; [symbol stroke];
        CGFloat dashes[]={4,3};
        [shape setLineDash:dashes count:2 phase:0]; shape.lineWidth=2; [violet setStroke]; [shape stroke];
        NSString *name=marker[@"label"];
        NSDictionary *attr=@{NSFontAttributeName:[UIFont systemFontOfSize:12 weight:UIFontWeightSemibold],
            NSForegroundColorAttributeName:violet, NSBackgroundColorAttributeName:self.backgroundColor};
        CGSize size=[name sizeWithAttributes:attr];
        [name drawAtPoint:CGPointMake(MAX(CGRectGetMinX(plot),MIN(CGRectGetMaxX(plot)-size.width,mid.x-size.width/2)),
                MAX(CGRectGetMinY(plot),mid.y-size.height-lift-6)) withAttributes:attr];
    }
    CGContextRestoreGState(c);
    NSMutableArray *labels=[NSMutableArray array];
    for (NSNumber *r in self.scan[@"ranges"]) [labels addObject:[NSString stringWithFormat:@"%.2f m",r.doubleValue]];
    NSString *measurements=[labels componentsJoinedByString:@"   "];
    if (prediction.count >= 5) {
        measurements = [NSString stringWithFormat:@"Expected %.2f m",[prediction[4] doubleValue]];
        if (prediction.count == 8) measurements = [measurements stringByAppendingFormat:@" · Matched %.2f m",[prediction[5] doubleValue]];
    }
    NSString *status = self.listening ? (labels.count ? @"Live ranges" : @"Listening for echoes")
                                      : (self.scan ? @"Saved scan" : @"Ready");
    if (xs.count > 1 && self.scan[@"objects"]) {
        NSUInteger count = [self.scan[@"objects"] count];
        status = [status stringByAppendingFormat:@" · %lu possible object%@",(unsigned long)count,count==1?@"":@"s"];
    }
    UIColor *muted = [UIColor colorWithRed:.62 green:.74 blue:.78 alpha:1];
    UIColor *mint = [UIColor colorWithRed:.34 green:.94 blue:.86 alpha:1];
    [@"Sonar map" drawAtPoint:CGPointMake(8,4) withAttributes:@{NSFontAttributeName:[UIFont boldSystemFontOfSize:22], NSForegroundColorAttributeName:UIColor.whiteColor}];
    [status drawAtPoint:CGPointMake(8,35) withAttributes:@{NSFontAttributeName:[UIFont systemFontOfSize:15], NSForegroundColorAttributeName:muted}];
    [measurements drawInRect:CGRectMake(8,CGRectGetMaxY(plot)+6,self.bounds.size.width-16,38)
              withAttributes:@{NSFontAttributeName:[UIFont monospacedDigitSystemFontOfSize:17 weight:UIFontWeightMedium], NSForegroundColorAttributeName:mint}];
    self.accessibilityLabel=[NSString stringWithFormat:@"Sonar map. %@. %@",status,measurements];
    for (NSDictionary *marker in self.scan[@"objects"]) self.accessibilityLabel=[self.accessibilityLabel stringByAppendingFormat:@". %@",marker[@"label"]];
}
@end

@interface Scanner : UIViewController
@end

static void saveScan(NSDictionary *scan) {
    if (!scan) return;
    NSMutableDictionary *saved = [scan mutableCopy];
    [saved removeObjectForKey:@"forecast"];
    NSUserDefaults *prefs = [NSUserDefaults standardUserDefaults];
    NSDictionary *previous = [prefs dictionaryForKey:@"room"];
    if ([saved[@"x"] count] > 1 || [previous[@"x"] count] <= 1) [prefs setObject:saved forKey:@"room"];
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
    _generation++; _running=NO; _map.listening=NO; [_map setNeedsDisplay];
    [_motion stopDeviceMotionUpdates];
    if (_armed) { [_engine.inputNode removeTapOnBus:0]; _armed=NO; }
    [_player stop]; [_engine stop]; _engine=nil; _player=nil;
    [[AVAudioSession sharedInstance] setActive:NO withOptions:AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation error:nil];
    ComWhalesenseScanSession *finished = _session;
    _session = nil;
    if (finished) {
        saveScan(_map.scan);
        NSUInteger stopped = _generation;
        jlong end = (jlong)(CACurrentMediaTime()*1e9);
        [_work addOperationWithBlock:^{
            [finished settleWithLong:end];
            NSDictionary *last = @{@"x":numbers(finished.pathX), @"y":numbers(finished.pathY),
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
                    @"walls":numbers(session.segments),@"ranges":numbers([session rangesWithLong:stamp+360000000]),
                    @"forecast":numbers([session forecastWithLong:stamp+360000000]), @"objects":objectMarkers(session)};
                dispatch_async(dispatch_get_main_queue(), ^{
                    if(ticket==self->_generation) { self->_map.scan=map; [self->_map setNeedsDisplay]; }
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
