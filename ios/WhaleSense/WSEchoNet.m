#import "WSEchoNet.h"
#import <CommonCrypto/CommonDigest.h>
#import <math.h>
#if __has_include(<onnxruntime_objc/onnxruntime.h>)
#import <onnxruntime_objc/onnxruntime.h>
#elif __has_include(<onnxruntime-objc/onnxruntime.h>)
#import <onnxruntime-objc/onnxruntime.h>
#else
#import <onnxruntime.h>
#endif

// Yeapps Code. Keep the session local and validate the exact two-channel export.
@implementation WSEchoNet {
    ORTEnv *_environment;
    ORTSession *_session;
}

- (BOOL)prepare {
    if (_session) return YES;
    NSString *path = [NSBundle.mainBundle pathForResource:@"EchoNet-WS98" ofType:@"onnx"];
    if (!path) return NO;
    NSData *model = [NSData dataWithContentsOfFile:path];
    if (model.length != 36803) return NO;
    unsigned char digest[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256(model.bytes, (CC_LONG)model.length, digest);
    NSMutableString *hex = [NSMutableString stringWithCapacity:64];
    for (int i = 0; i < CC_SHA256_DIGEST_LENGTH; ++i) [hex appendFormat:@"%02x", digest[i]];
    if (![hex isEqualToString:@"8e5535e871683c4d8d8d1c5768d045f8eaaed9b28ecbc303783f86285a4fa353"]) return NO;

    NSError *error = nil;
    ORTEnv *env = [[ORTEnv alloc] initWithLoggingLevel:ORTLoggingLevelWarning error:&error];
    ORTSessionOptions *options = [[ORTSessionOptions alloc] initWithError:&error];
    if (!env || !options || ![options setIntraOpNumThreads:2 error:&error]) return NO;
    ORTSession *session = [[ORTSession alloc] initWithEnv:env modelPath:path
                                          sessionOptions:options error:&error];
    if (!session || ![[session inputNamesWithError:&error] isEqualToArray:@[@"env"]] ||
        ![[session outputNamesWithError:&error] isEqualToArray:@[@"prob"]]) return NO;
    _environment = env;
    _session = session;
    return YES;
}

- (nullable NSNumber *)estimate:(NSData *)scan reference:(NSData *)reference {
    if (!_session || scan.length != WSScanSize*sizeof(float) ||
        reference.length != WSReferenceSize*sizeof(float)) return nil;
    NSMutableData *env = [NSMutableData dataWithLength:2*WSNetBins*sizeof(float)];
    NSMutableData *output = [NSMutableData dataWithLength:WSRows*WSNetBins*sizeof(float)];
    float *scores = output.mutableBytes;
    for (int row = 0; row < WSRows; ++row) {
        @autoreleasepool {
            if (!ws_features(scan.bytes,reference.bytes,row,env.mutableBytes)) return nil;
            NSError *error = nil;
            ORTValue *tensor = [[ORTValue alloc] initWithTensorData:env
                elementType:ORTTensorElementDataTypeFloat shape:@[@1,@2,@(WSNetBins)] error:&error];
            if (!tensor) return nil;
            NSDictionary *values = [_session runWithInputs:@{@"env":tensor}
                outputNames:[NSSet setWithObject:@"prob"] runOptions:nil error:&error];
            ORTValue *prob = values[@"prob"];
            ORTTensorTypeAndShapeInfo *info = [prob tensorTypeAndShapeInfoWithError:&error];
            if (!info || info.elementType != ORTTensorElementDataTypeFloat ||
                ![info.shape isEqualToArray:@[@1,@(WSNetBins)]]) return nil;
            NSData *data = [prob tensorDataWithError:&error];
            if (data.length != WSNetBins*sizeof(float)) return nil;
            float *p = scores + row*WSNetBins;
            [data getBytes:p length:data.length];
            for (int i = 0; i < WSNetBins; ++i) {
                if (!isfinite(p[i]) || p[i] < 0 || p[i] > 1) return nil;
            }
        }
    }
    return @(ws_hybrid(scan.bytes,reference.bytes,scores));
}
@end
