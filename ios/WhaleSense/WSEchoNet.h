#import <Foundation/Foundation.h>
#import "Echo.h"

NS_ASSUME_NONNULL_BEGIN
// Yeapps Code. Used only by the serial inference actor.
@interface WSEchoNet : NSObject
- (BOOL)prepare NS_SWIFT_NAME(prepare());
- (nullable NSNumber *)estimate:(NSData *)scan reference:(NSData *)reference
    NS_SWIFT_NAME(estimate(scan:reference:));
@end
NS_ASSUME_NONNULL_END
