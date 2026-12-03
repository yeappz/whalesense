// Yeapps code
#import "RoomView.h"

@implementation RoomView {
    SCNNode *_content;
    SCNNode *_camera;
    UILabel *_caption;
    UILabel *_ranges;
}
- (instancetype)initWithFrame:(CGRect)frame options:(NSDictionary *)options {
    if ((self=[super initWithFrame:frame options:options])) {
        self.scene=[SCNScene scene]; self.allowsCameraControl=YES;
        self.backgroundColor=[UIColor colorWithRed:.02 green:.03 blue:.06 alpha:1];
        self.preferredFramesPerSecond=30;
        _content=[SCNNode node]; [self.scene.rootNode addChildNode:_content];
        _camera=[SCNNode node]; _camera.camera=[SCNCamera camera];
        _camera.camera.zNear=.05; _camera.camera.zFar=200;
        [self.scene.rootNode addChildNode:_camera]; self.pointOfView=_camera;
        _caption=[UILabel new]; _caption.textColor=UIColor.whiteColor;
        _caption.font=[UIFont systemFontOfSize:14]; [self addSubview:_caption];
        _ranges=[UILabel new]; _ranges.textColor=UIColor.cyanColor;
        _ranges.font=[UIFont monospacedDigitSystemFontOfSize:17 weight:UIFontWeightMedium]; [self addSubview:_ranges];
        UITapGestureRecognizer *reset=[[UITapGestureRecognizer alloc] initWithTarget:self action:@selector(fit)];
        reset.numberOfTapsRequired=2; [self addGestureRecognizer:reset];
        [self rebuild]; [self fit];
    } return self;
}
- (instancetype)initWithFrame:(CGRect)frame { return [self initWithFrame:frame options:nil]; }
- (instancetype)init { return [self initWithFrame:CGRectZero options:nil]; }
- (void)layoutSubviews { [super layoutSubviews]; _caption.frame=CGRectMake(8,8,self.bounds.size.width-16,28); _ranges.frame=CGRectMake(8,self.bounds.size.height-38,self.bounds.size.width-16,30); }
- (void)setScan:(NSDictionary *)scan { _scan=[scan copy]; [self rebuild]; }
- (void)setListening:(BOOL)listening { _listening=listening; [self rebuild]; }
- (SCNNode *)lines:(NSData *)positions color:(UIColor *)color strip:(BOOL)strip {
    NSUInteger n=positions.length/sizeof(SCNVector3);
    if(n<2)return [SCNNode node];
    SCNGeometrySource *source=[SCNGeometrySource geometrySourceWithVertices:positions.bytes count:n];
    NSMutableData *indices=[NSMutableData data];
    for(uint32_t i=0;i+1<n;i+=(strip?1:2)){uint32_t pair[]={i,i+1};[indices appendBytes:pair length:sizeof(pair)];}
    SCNGeometryElement *element=[SCNGeometryElement geometryElementWithData:indices primitiveType:SCNGeometryPrimitiveTypeLine primitiveCount:indices.length/(2*sizeof(uint32_t)) bytesPerIndex:sizeof(uint32_t)];
    SCNGeometry *geometry=[SCNGeometry geometryWithSources:@[source] elements:@[element]];
    geometry.firstMaterial.diffuse.contents=color; geometry.firstMaterial.emission.contents=color;
    geometry.firstMaterial.lightingModelName=SCNLightingModelConstant;
    return [SCNNode nodeWithGeometry:geometry];
}
- (void)rebuild {
    if(!_content)return;
    for(SCNNode *n in [_content.childNodes copy])[n removeFromParentNode];
    NSMutableData *grid=[NSMutableData data];
    for(int i=-20;i<=20;i++){SCNVector3 p[]={{i,0,-20},{i,0,20},{-20,0,i},{20,0,i}};[grid appendBytes:p length:sizeof(p)];}
    [_content addChildNode:[self lines:grid color:[UIColor colorWithWhite:.16 alpha:1] strip:NO]];
    NSArray *xs=_scan[@"x"],*ys=_scan[@"y"];
    NSUInteger count=MIN(xs.count,ys.count);
    NSMutableData *trail=[NSMutableData data];
    NSUInteger stride=MAX((NSUInteger)1,(count+1999)/2000);
    for(NSUInteger i=0;i<count;i+=stride){SCNVector3 p=SCNVector3Make([xs[i] floatValue],.025,-[ys[i] floatValue]);[trail appendBytes:&p length:sizeof(p)];}
    if(count>0){SCNVector3 p=SCNVector3Make([xs.lastObject floatValue],.025,-[ys.lastObject floatValue]);[trail appendBytes:&p length:sizeof(p)];}
    SCNNode *path=[self lines:trail color:UIColor.cyanColor strip:YES];
    path.renderingOrder=10; path.geometry.firstMaterial.readsFromDepthBuffer=NO; [_content addChildNode:path];
    NSMutableData *wall=[NSMutableData data];NSArray *walls=_scan[@"walls"];
    for(NSUInteger i=0;i+3<walls.count;i+=4){SCNVector3 p[]={{[walls[i] floatValue],0,-[walls[i+1] floatValue]},{[walls[i+2] floatValue],0,-[walls[i+3] floatValue]}};[wall appendBytes:p length:sizeof(p)];}
    [_content addChildNode:[self lines:wall color:UIColor.systemTealColor strip:NO]];
    float x=[xs.lastObject floatValue],z=-[ys.lastObject floatValue];
    NSMutableData *rings=[NSMutableData data];
    NSMutableArray *labels=[NSMutableArray array];
    for(NSNumber *range in _scan[@"ranges"]){float r=range.floatValue;if(!isfinite(r)||r<=0||r>10)continue;
        [labels addObject:[NSString stringWithFormat:@"%.2f m",r]];
        for(int i=0;i<64;i+=2){SCNVector3 p[]={{x+r*cosf(i*M_PI/32),.02,z+r*sinf(i*M_PI/32)},{x+r*cosf((i+1)*M_PI/32),.02,z+r*sinf((i+1)*M_PI/32)}};[rings appendBytes:p length:sizeof(p)];}}
    [_content addChildNode:[self lines:rings color:UIColor.systemBlueColor strip:NO]];
    float heading=[_scan[@"heading"] floatValue]*M_PI/180;
    SCNVector3 arrow[]={{x,.05,z},{x+.45*sinf(heading),.05,z-.45*cosf(heading)}};
    [_content addChildNode:[self lines:[NSData dataWithBytes:arrow length:sizeof(arrow)] color:UIColor.yellowColor strip:NO]];
    SCNNode *phone=[SCNNode nodeWithGeometry:[SCNSphere sphereWithRadius:.06]];
    phone.geometry.firstMaterial.diffuse.contents=UIColor.yellowColor; phone.position=SCNVector3Make(x,.05,z);[_content addChildNode:phone];
    _caption.text=[NSString stringWithFormat:@"%@ · %lu path points · 1 m grid",_listening?@"Recording":@"Saved",(unsigned long)count];
    _ranges.text=labels.count ? [@"Echo ~ " stringByAppendingString:[labels componentsJoinedByString:@"   "]] : (_listening ? @"No reliable echo" : @"No saved echo");
    self.accessibilityLabel=[NSString stringWithFormat:@"%@. %@. Relative height; estimated path.",_caption.text,_ranges.text];
}
- (void)fit {
    NSArray *xs=_scan[@"x"],*ys=_scan[@"y"];double extent=3,cx=0,cy=0;
    NSUInteger n=MIN(xs.count,ys.count);
    for(NSUInteger i=0;i<n;i++){cx+=[xs[i] doubleValue];cy+=[ys[i] doubleValue];}
    if(n){cx/=n;cy/=n;}
    for(NSUInteger i=0;i<n;i++)extent=MAX(extent,hypot([xs[i] doubleValue]-cx,[ys[i] doubleValue]-cy)+1);
    _camera.position=SCNVector3Make(cx+extent*.5,extent*1.5,-cy+extent*1.5);
    [_camera lookAt:SCNVector3Make(cx,0,-cy)];self.pointOfView=_camera;
}
@end
