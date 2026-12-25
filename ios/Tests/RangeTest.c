#include "../WhaleSense/Echo.h"
#include <math.h>

enum { Count = WSFrames + 24000 };
static float signal[WSFrames], samples[Count], training[WSViews*WSProfileSize];
static float ref[WSReferenceSize], profile[WSScanSize];
static float prob[WSRows*WSNetBins], env[2*WSNetBins];

static int record(int delay, int bands, int offset) {
    for (int i = 0; i < Count; ++i) {
        int j = i-offset;
        float v = j >= 0 && j < WSFrames ? 0.45f*signal[j] : 0;
        if (j >= 85 && j-85 < WSFrames) v += 0.10f*signal[j-85];
        if (delay && j >= delay && j-delay < bands*WSBlock) v += 0.08f*signal[j-delay];
        samples[i] = v;
    }
    return ws_scan(samples, Count, profile);
}
int main(void) {
    ws_make_signal(signal);
    if (ws_profile(samples,Count,profile) || ws_profile(samples,100,profile)) return 1;
    for (int i = 0; i < WSViews; ++i) {
        if (!record(0,0,1000+60*i)) return 2;
        for (int j = 0; j < WSProfileSize; ++j) training[i*WSProfileSize+j] = profile[j];
    }
    ws_reference(training,ref);
    if (ws_estimate(profile,ref) != 0) return 3;
    if (!record(280,1,1500) || ws_estimate(profile,ref) != 0) return 4;
    for (int m = 1; m <= 2; ++m) {
        if (!record(280*m,3,500+2000*m)) return 5;
        if (fabsf(ws_estimate(profile,ref)-m) > 0.02f) return 6;
    }
    for (int r = 0; r < WSRows; ++r) {
        if (!ws_features(profile,ref,r,env)) return 8;
        if (env[500] <= 0.5f || env[500+WSNetBins] <= 0.5f) return 9;
    }
    if (ws_hybrid(profile,ref,prob) != 0) return 10;
    for (int t = 0; t < 5; ++t) prob[(3*t)*WSNetBins+500] = 1;
    if (ws_hybrid(profile,ref,prob) != 0) return 11;
    for (int t = 0; t <= 2; ++t) prob[(3*t+1)*WSNetBins+500] = 0.8f;
    if (ws_hybrid(profile,ref,prob) != 0) return 12;
    prob[10*WSNetBins+500] = 0.6f;
    if (fabsf(ws_hybrid(profile,ref,prob)-2) > 0.02f) return 13;
    for (int i = 0; i < Count; ++i) samples[i] = 1;
    if (ws_profile(samples,Count,profile)) return 7;
    return 0;
}
