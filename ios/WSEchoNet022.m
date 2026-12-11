// Yeapps code
#import "WSEchoNet022.h"
#import "IOSPrimitiveArray.h"
#import <onnxruntime.h>

@implementation WSEchoNet022 {
    ORTEnv *_environment;
    ORTSession *_session;
    BOOL _attemptedLoad;
}

- (IOSFloatArray *)infer:(IOSFloatArray *)profile {
    if (profile.length != 781) return nil;
    if (!_attemptedLoad) {
        _attemptedLoad = YES;
        NSString *model = [NSBundle.mainBundle pathForResource:@"echonet022" ofType:@"onnx"];
        if (!model) return nil;
        _environment = [[ORTEnv alloc] initWithLoggingLevel:ORTLoggingLevelWarning error:nil];
        if (!_environment) return nil;
        _session = [[ORTSession alloc] initWithEnv:_environment modelPath:model sessionOptions:nil error:nil];
    }
    if (!_session) return nil;
    NSMutableData *input = [NSMutableData dataWithLength:781 * sizeof(float)];
    float *values = input.mutableBytes;
    for (int i = 0; i < 781; i++) values[i] = [profile floatAtIndex:i];
    ORTValue *tensor = [[ORTValue alloc] initWithTensorData:input
        elementType:ORTTensorElementDataTypeFloat shape:@[@1, @1, @781] error:nil];
    if (!tensor) return nil;
    NSDictionary *result = [_session runWithInputs:@{@"env": tensor}
        outputNames:[NSSet setWithObject:@"prob"] runOptions:nil error:nil];
    NSData *output = [result[@"prob"] tensorDataWithError:nil];
    if (output.length != input.length) return nil;
    return [IOSFloatArray arrayWithFloats:output.bytes count:781];
}
@end
