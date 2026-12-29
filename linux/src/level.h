// Mixes the two inputs without distortion. Quiet voices are lifted slowly, and loud moments are turned down
// smoothly a few milliseconds before they arrive, so the sum never has to be cut off at the limit.
#pragma once
#include <algorithm>
#include <cmath>
#include <vector>
struct Voice { // slow, gentle volume riding for one input
    static const int BLOCK = 960; // 20 ms
    float most, gain = 1, want = 1, floor = .001f; double sum = 0; int n = 0; float ride = 0;
    explicit Voice(float most) : most(most) {}
    float next(float l, float r) { // the gain for this sample
        sum += (double)l * l + (double)r * r;
        if (++n == BLOCK) {
            float rms = (float)std::sqrt(sum / (2 * BLOCK)); sum = 0; n = 0;
            if (rms > 1e-6f) floor = rms < floor ? floor + (rms - floor) * .2f : std::min(.01f, floor * 1.004f); // how loud the room is when nobody speaks
            if (rms > .003f && rms > floor * 3) { // speech: aim for an even level, and leave pauses alone
                ride = ride ? ride + (rms - ride) * (rms > ride ? .10f : .02f) : rms;
                want = std::max(.7f, std::min(most, .11f / ride));
            }
        }
        gain += (want - gain) * (want < gain ? 1 / 4800.f : 1 / 48000.f); // down in 0.1 s, up in about a second
        return gain;
    }
};
struct Mixer {
    bool even = true; // voice levelling can be turned off; the limiter always works
    static const int AHEAD = 240; // 5 ms
    Voice mic{3.2f}, pc{2.f}; float line[AHEAD][2] = {}, need[AHEAD + 1], hold[AHEAD]; double held = AHEAD; float env = 1; long long at = 0; int busy = 0;
    Mixer() { std::fill(need, need + AHEAD + 1, 1.f); std::fill(hold, hold + AHEAD, 1.f); }
    // Takes the newest sample of both inputs and gives back the mix from AHEAD samples earlier.
    void step(const float *a, const float *b, float *out) {
        const float ceil = .89f; float gp = even ? pc.next(a[0], a[1]) : 1, gm = even ? mic.next(b[0], b[1]) : 1, l = a[0] * gp + b[0] * gm, r = a[1] * gp + b[1] * gm, pk = std::max(std::fabs(l), std::fabs(r));
        int i = (int)(at % AHEAD), j = (int)(at++ % (AHEAD + 1)); out[0] = line[i][0]; out[1] = line[i][1]; line[i][0] = l; line[i][1] = r;
        need[j] = pk > ceil ? ceil / pk : 1; float low = need[j]; if (busy || low < 1) { busy = low < 1 ? AHEAD + 1 : busy - 1; for (float v : need) low = std::min(low, v); }
        env = std::min(low, env + (1 - env) * (1 / 7200.f)); held += env - hold[i]; hold[i] = env; if (!i) { held = 0; for (float v : hold) held += v; }
        float g = (float)(held / AHEAD); out[0] *= g; out[1] *= g;
    }
};
