// Places sound packets on the recording's timeline. A sound card's clock runs slightly fast or slow, which adds up over
// a long meeting, so packets are stretched or squeezed by one sample (inaudibly) to stay with the PC clock the video uses.
#pragma once
#include <cstdlib>
struct Follow {
    static const int RATE = 48000; long long pos = -1; double err = 0;
    void reset() { pos = -1; err = 0; }
    // at: where the clock says this packet belongs. Returns 1 = one sample longer, -1 = one shorter, 0 = as it is.
    int packet(long long at) {
        if (pos < 0 || llabs(at - pos) > RATE / 12) { pos = at; err = 0; return 0; } // start, or a real gap: silence, pause, new device
        err += ((double)(at - pos) - err) * .02; // packet times jitter: only the trend counts
        if (err > RATE / 250) { err -= 1; return 1; }
        if (err < -RATE / 250) { err += 1; return -1; }
        return 0;
    }
};
