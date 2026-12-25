#include "Echo.h"
#include <math.h>

// Yeapps Code. Normalize the complex matched filter at each direct arrival.
enum { Pulse = 192, Near = 140, Width = 6, Stride = WSBands * WSBins };
static const int lower[] = {12000, 16000, 18000};
static const int upper[] = {16000, 20000, 21000};
static float high(float a, float b) { return a > b ? a : b; }
static float length(float a, float b) { return sqrtf(a*a + b*b); }
static void order(float *v, int n) {
    for (int k = 1; k < n; ++k) {
        float x = v[k];
        int i = k;
        while (i > 0 && v[i-1] > x) { v[i] = v[i-1]; --i; }
        v[i] = x;
    }
}
static void pulse(int band, float *s, float *q) {
    const double tau = 6.283185307179586;
    for (int i = 0; i < Pulse; ++i) {
        double t = i / 48000.0;
        double phase = tau*t*(lower[band] + (upper[band]-lower[band])*t/0.008);
        double win = 0.5 - 0.5*cos(tau*i/(Pulse-1));
        s[i] = (float)(win*sin(phase));
        q[i] = (float)(win*cos(phase));
    }
}
void ws_make_signal(float *out) {
    for (int k = 0; k < WSFrames; ++k) out[k] = 0;
    float s[Pulse], q[Pulse];
    for (int b = 0; b < WSBands; ++b) {
        pulse(b, s, q);
        for (int p = 1; p <= WSPulseCount; ++p)
            for (int j = 0; j < Pulse; ++j)
                out[b*WSBlock + p*WSInterval + j] = 0.55f*s[j];
    }
}
static float match(const float *x, const float *s, const float *q, float *a, float *b) {
    float i = 0, j = 0;
    for (int k = 0; k < Pulse; ++k) { i += x[k]*s[k]; j += x[k]*q[k]; }
    *a = i; *b = j;
    return i*i + j*j;
}
static int align(const float *x, int lo, int hi, const float *s, const float *q, float *strength) {
    float a, b, peak = 0;
    int at = lo;
    for (int k = lo; k < hi; ++k) {
        float energy = match(x+k, s, q, &a, &b);
        if (energy > peak) { peak = energy; at = k; }
    }
    *strength = peak;
    return at;
}
static int capture(const float *mic, int count, float *profile, int blocks) {
    if (!mic || !profile || count < WSFrames || count > WSFrames + 48000) return 0;
    int clipped = 0;
    for (int i = 0; i < count; ++i) {
        if (!isfinite(mic[i])) return 0;
        if (fabsf(mic[i]) >= 0.999f) ++clipped;
    }
    if (clipped > 12) return 0;
    int delay = 0;
    float s[Pulse], q[Pulse], v[WSPulseCount][2*WSBins], sorted[WSPulseCount];
    for (int band = 0; band < WSBands; ++band) {
        pulse(band, s, q);
        if (band == 0) {
            float strongest, a, b;
            int end = count - WSFrames + WSInterval + 512;
            if (end > 28800) end = 28800;
            align(mic, 0, end, s, q, &strongest);
            int first = 0;
            while (first < end && match(mic+first,s,q,&a,&b) < 0.25f*strongest) ++first;
            if (strongest < 1e-9f || first == end) return 0;
            int at = align(mic, first, first+150, s, q, &strongest);
            delay = at - WSInterval;
        }
        int valid = 0;
        for (int p = 1; p <= WSPulseCount; ++p) {
            int c = delay + band*WSBlock + p*WSInterval;
            if (c < 1600 || c+128+WSBins+Pulse >= count) continue;
            float power, a, b, floor = 0;
            int at = align(mic, c-100, c+101, s, q, &power);
            for (int k = 0; k < 64; ++k) floor += match(mic+c-1500+16*k, s, q, &a, &b);
            if (power < 1e-9f || power <= floor) continue;
            float dr, di;
            match(mic+at, s, q, &dr, &di);
            for (int j = 0; j < WSBins; ++j) {
                match(mic+at+j,s,q,&a,&b);
                v[valid][j] = (a*dr + b*di)/power;
                v[valid][j+WSBins] = (b*dr - a*di)/power;
            }
            ++valid;
        }
        if (valid < 10) return 0;
        int start = 0;
        for (int block = 0; block <= blocks; ++block) {
            int size = block == 0 ? valid : valid/4 + ((block-1) < valid%4);
            for (int j = 0; j < 2*WSBins; ++j) {
                for (int k = 0; k < size; ++k) sorted[k] = v[start+k][j];
                order(sorted,size);
                int cut = size/5;
                float sum = 0;
                for (int k = cut; k < size-cut; ++k) sum += sorted[k];
                int pos = block*WSProfileSize + band*WSBins + j%WSBins + (j/WSBins)*Stride;
                profile[pos] = sum/(size-2*cut);
            }
            if (block != 0) start += size;
        }
    }
    return 1;
}
int ws_profile(const float *mic, int count, float *profile) {
    return capture(mic,count,profile,0);
}
int ws_scan(const float *mic, int count, float *scan) {
    return capture(mic,count,scan,4);
}
static float middle(float *v) {
    order(v, WSViews);
    return 0.5f*(v[3]+v[4]);
}
void ws_reference(const float *profiles, float *ref) {
    float tmp[WSViews], noise[Stride];
    for (int j = 0; j < WSProfileSize; ++j) {
        for (int v = 0; v < WSViews; ++v) tmp[v] = profiles[v*WSProfileSize + j];
        ref[j] = middle(tmp);
    }
    for (int j = 0; j < Stride; ++j) {
        for (int v = 0; v < WSViews; ++v) {
            const float *p = profiles + v*WSProfileSize;
            tmp[v] = length(p[j]-ref[j], p[Stride+j]-ref[Stride+j]);
        }
        noise[j] = 1.5f*middle(tmp);
    }
    for (int j = 0; j < Stride; ++j) {
        float sum = 0, tail = 0;
        int n = 0;
        for (int t = -15; t <= 15; ++t) {
            int k = j+t;
            if (k < 0 || k >= Stride || k/WSBins != j/WSBins) continue;
            sum += noise[k]; ++n;
            if (t >= -8 && t <= 8) tail = high(tail,length(ref[k],ref[k+Stride]));
        }
        ref[WSProfileSize+j] = high(0.0001f,high(sum/n,0.30f*tail));
    }
}
// Negative indicates a changed profile. Zero means no supported range.
static float estimate(const float *p, const float *ref, float threshold, float minimum) {
    float score[Stride], wide[WSBins];
    int changes = 0;
    for (int b = 0; b < WSBands; ++b) {
        float delta = 0, baseline = 0;
        for (int i = 0; i < WSBins; ++i) {
            int j = b*WSBins + i;
            float d = length(p[j]-ref[j],p[j+Stride]-ref[j+Stride]);
            if (i < Near) { delta += d; baseline += length(ref[j],ref[j+Stride]); }
            score[j] = d/ref[j+WSProfileSize];
        }
        if (delta > 0.35f*baseline) ++changes;
    }
    if (changes >= 2) return -1;
    float best = 0;
    for (int i = Near; i < WSBins; ++i) {
        float sum = 0;
        int support = 0;
        for (int b = 0; b < WSBands; ++b) {
            float peak = 0;
            for (int t = i-Width; t <= i+Width && t < WSBins; ++t)
                if (t >= Near) peak = high(peak,score[b*WSBins+t]);
            support += peak >= threshold;
            sum += peak > 24 ? 24 : peak;
        }
        wide[i] = support >= 2 ? sum/WSBands : 0;
        best = high(best,wide[i]);
    }
    if (best < minimum) return 0;
    int first = Near;
    while (first < WSBins && wide[first] < 0.9f*best) ++first;
    int last = first;
    while (last+1 < WSBins && wide[last+1] >= 0.9f*best) ++last;
    float top = 0;
    int index = 0;
    for (int j = first-Width; j <= last+Width && j < WSBins; ++j) {
        if (j < Near) continue;
        float sum = 0;
        for (int b = 0; b < WSBands; ++b) sum += score[b*WSBins+j];
        if (sum > top) { top = sum; index = j; }
    }
    return index*343.0f/96000.0f;
}
float ws_estimate(const float *p, const float *ref) {
    return estimate(p,ref,3.0f,6.0f);
}

// Yeapps Code. Each row holds one band of an aggregate or a time block.
int ws_features(const float *scan, const float *ref, int row, float *env) {
    if (!scan || !ref || !env || row < 0 || row >= WSRows) return 0;
    const float *p = scan + (row / WSBands) * WSProfileSize;
    int start = (row % WSBands)*WSBins + 60;
    for (int i = 0; i < WSNetBins; ++i) {
        int j = start+i;
        float a = length(p[j],p[j+Stride]);
        float r = length(p[j]-ref[j],p[j+Stride]-ref[j+Stride]);
        if (!isfinite(a) || !isfinite(r)) return 0;
        env[i] = (log10f(a+1e-4f)+4)*0.25f;
        env[i+WSNetBins] = (log10f(r+1e-4f)+4)*0.25f;
    }
    return 1;
}

static float peak_near(const float *data,int center,int radius) {
    float best = 0;
    for (int i = center-radius; i <= center+radius && i < WSNetBins; ++i)
        if (i >= 0) best = high(best,data[i]);
    return best;
}

float ws_support(const float *scores,int bin) {
    if (!scores || bin < 0 || bin >= WSNetBins) return 0;
    for (int j = 0; j < WSRows*WSNetBins; ++j) {
        if (!isfinite(scores[j]) || scores[j] < 0 || scores[j] > 1) return 0;
    }
    float windows[5][WSNetBins];
    for (int k = 0; k < 5; ++k) {
        for (int j = bin-24; j <= bin+24 && j < WSNetBins; ++j) {
            if (j < 0) continue;
            float tri[WSBands];
            for (int band = 0; band < WSBands; ++band)
                tri[band] = peak_near(scores+(k*WSBands+band)*WSNetBins, j, 6);
            order(tri,WSBands);
            windows[k][j] = tri[1];
        }
    }
    float best = 0;
    for (int j = bin-15; j <= bin+15 && j < WSNetBins; ++j) {
        if (j < 0) continue;
        float temporal[4];
        for (int k = 0; k < 4; ++k)
            temporal[k] = peak_near(windows[k+1],j,9);
        order(temporal,4);
        best = high(best, temporal[1] < windows[0][j] ? temporal[1] : windows[0][j]);
    }
    return best;
}

float ws_hybrid(const float *scan, const float *ref, const float *scores) {
    const float metres = ws_estimate(scan,ref);
    if (metres <= 0) return metres;
    int index = (int)(metres * (96000.0f/343.0f) + 0.5f) - 60;
    if (ws_support(scores,index) < 0.5f) return 0;
    int stable = 0;
    for (int i = 1; i <= 4; ++i) {
        float block = estimate(scan+i*WSProfileSize,ref,1.5f,3.0f);
        if (block > 0 && fabsf(block-metres) <= 0.10f) ++stable;
    }
    return stable >= 3 ? metres : 0;
}
