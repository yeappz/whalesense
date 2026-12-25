#ifndef WHALESENSE_ECHO_H
#define WHALESENSE_ECHO_H

// Yeapps Code. Each scan uses three sequential bands at 48 kHz.
enum { WSBins = 841, WSBands = 3, WSViews = 8, WSProfileSize = 5046,
       WSReferenceSize = 7569, WSPulseCount = 12, WSInterval = 4800,
       WSBlock = 67200, WSFrames = 201600, WSNetBins = 781,
       WSRows = 15, WSScanSize = 5*WSProfileSize };
void ws_make_signal(float *out);
int ws_profile(const float *mic, int count, float *profile);
void ws_reference(const float *profiles, float *reference);
float ws_estimate(const float *profile, const float *reference);
int ws_scan(const float *mic, int count, float *scan);
int ws_features(const float *scan, const float *reference, int row, float *env);
float ws_support(const float *scores, int bin);
float ws_hybrid(const float *scan, const float *reference, const float *scores);
#endif
