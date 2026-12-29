// Turning pictures into H.264 (OpenH264) and sound into AAC (FFmpeg's own encoder, as a separate LGPL library).
#pragma once
#include <wels/codec_api.h>
extern "C" {
#include <libavcodec/avcodec.h>
#include <libavutil/channel_layout.h>
#include <libavutil/opt.h>
}
#ifdef __SSSE3__
#include <tmmintrin.h>
#endif
#include "base.h"
// BGRX -> I420, BT.709 limited range. w and h are even.
static void toI420(const uint8_t *src, int stride, int w, int h, uint8_t *Y, uint8_t *U, uint8_t *V) {
    for (int y = 0; y < h; y++) {
        const uint8_t *s = src + (size_t)y * stride; uint8_t *d = Y + (size_t)y * w; int x = 0;
#ifdef __SSSE3__
        const __m128i ky = _mm_set1_epi32(0x00174F08), r64 = _mm_set1_epi16(64), o16 = _mm_set1_epi8(16); // B*8 G*79 R*23, /128
        for (; x + 16 <= w; x += 16) {
            __m128i a = _mm_maddubs_epi16(_mm_loadu_si128((const __m128i *)(s + x * 4)), ky), b = _mm_maddubs_epi16(_mm_loadu_si128((const __m128i *)(s + x * 4 + 16)), ky), c = _mm_maddubs_epi16(_mm_loadu_si128((const __m128i *)(s + x * 4 + 32)), ky), e = _mm_maddubs_epi16(_mm_loadu_si128((const __m128i *)(s + x * 4 + 48)), ky);
            a = _mm_srli_epi16(_mm_add_epi16(_mm_hadd_epi16(a, b), r64), 7); c = _mm_srli_epi16(_mm_add_epi16(_mm_hadd_epi16(c, e), r64), 7); _mm_storeu_si128((__m128i *)(d + x), _mm_add_epi8(_mm_packus_epi16(a, c), o16));
        }
#endif
        for (; x < w; x++) d[x] = (uint8_t)(((s[x * 4] * 8 + s[x * 4 + 1] * 79 + s[x * 4 + 2] * 23 + 64) >> 7) + 16);
    }
    for (int y = 0; y < h; y += 2) {
        const uint8_t *s = src + (size_t)y * stride, *t = s + stride;
        for (int x = 0; x < w; x += 2, s += 8, t += 8) { int b = s[0] + s[4] + t[0] + t[4], g = s[1] + s[5] + t[1] + t[5], r = s[2] + s[6] + t[2] + t[6]; *U++ = (uint8_t)((b * 7196 - g * 5547 - r * 1649 + (128 << 16) + 32768) >> 16); *V++ = (uint8_t)((r * 7196 - g * 6536 - b * 660 + (128 << 16) + 32768) >> 16); }
    }
}
struct VideoEnc {
    ISVCEncoder *e = nullptr; int w = 0, h = 0; std::vector<uint8_t> yuv, out; bool key = false;
    bool open(int W, int H, int fps, double mbps) {
        w = W; h = H; if (WelsCreateSVCEncoder(&e) || !e) return false; SEncParamExt p; e->GetDefaultParams(&p); int lv = WELS_LOG_QUIET; e->SetOption(ENCODER_OPTION_TRACE_LEVEL, &lv);
        p.iUsageType = SCREEN_CONTENT_REAL_TIME; p.iPicWidth = w; p.iPicHeight = h; p.fMaxFrameRate = (float)fps; p.iTargetBitrate = (int)(mbps * 1e6); p.iMaxBitrate = (int)(mbps * 3e6); p.iRCMode = RC_BITRATE_MODE; p.bEnableFrameSkip = false; p.uiIntraPeriod = 0; p.iTemporalLayerNum = 1; p.iSpatialLayerNum = 1; p.iMultipleThreadIdc = (unsigned short)max(1u, min(4u, std::thread::hardware_concurrency()));
        p.iEntropyCodingModeFlag = 1; p.eSpsPpsIdStrategy = CONSTANT_ID; p.bEnableAdaptiveQuant = false; p.bEnableBackgroundDetection = false; p.bEnableSceneChangeDetect = true; p.bEnableDenoise = false; p.bEnableLongTermReference = false; p.iNumRefFrame = 1; p.iMinQp = 12; p.iMaxQp = 42; p.iComplexityMode = MEDIUM_COMPLEXITY;
        auto &l = p.sSpatialLayers[0]; l.iVideoWidth = w; l.iVideoHeight = h; l.fFrameRate = (float)fps; l.iSpatialBitrate = p.iTargetBitrate; l.iMaxSpatialBitrate = p.iMaxBitrate; l.uiProfileIdc = PRO_HIGH; l.uiLevelIdc = LEVEL_UNKNOWN;
        l.sSliceArgument.uiSliceMode = p.iMultipleThreadIdc > 1 ? SM_FIXEDSLCNUM_SLICE : SM_SINGLE_SLICE; l.sSliceArgument.uiSliceNum = p.iMultipleThreadIdc; l.bVideoSignalTypePresent = true; l.uiVideoFormat = 5; l.bFullRange = false; l.bColorDescriptionPresent = true; l.uiColorPrimaries = CP_BT709; l.uiTransferCharacteristics = TRC_BT709; l.uiColorMatrix = CM_BT709;
        if (e->InitializeExt(&p)) { close(); return false; } int f = videoFormatI420; e->SetOption(ENCODER_OPTION_DATAFORMAT, &f); yuv.resize((size_t)w * h * 3 / 2); return true;
    }
    bool encode(const uint8_t *bgrx, int stride, i64 ms, bool wantKey) { // the result is in `out`
        uint8_t *Y = yuv.data(), *U = Y + (size_t)w * h, *V = U + (size_t)w * h / 4; toI420(bgrx, stride, w, h, Y, U, V); if (wantKey) e->ForceIntraFrame(true);
        SSourcePicture s = {}; s.iColorFormat = videoFormatI420; s.iPicWidth = w; s.iPicHeight = h; s.iStride[0] = w; s.iStride[1] = s.iStride[2] = w / 2; s.pData[0] = Y; s.pData[1] = U; s.pData[2] = V; s.uiTimeStamp = ms;
        SFrameBSInfo b = {}; out.clear(); if (e->EncodeFrame(&s, &b)) return false; key = b.eFrameType == videoFrameTypeIDR; for (int i = 0; i < b.iLayerNum; i++) { auto &l = b.sLayerInfo[i]; size_t n = 0; for (int k = 0; k < l.iNalCount; k++) n += (size_t)l.pNalLengthInByte[k]; out.insert(out.end(), l.pBsBuf, l.pBsBuf + n); } return true;
    }
    void close() { if (e) { e->Uninitialize(); WelsDestroySVCEncoder(e); e = nullptr; } }
    ~VideoEnc() { close(); }
};
struct AudioEnc { // 48 kHz stereo, any number of samples at a time
    AVCodecContext *c = nullptr; AVFrame *f = nullptr; AVPacket *p = nullptr; i64 at = 0; int have = 0;
    bool open(int kbps) {
        av_log_set_level(AV_LOG_QUIET); const AVCodec *k = avcodec_find_encoder(AV_CODEC_ID_AAC); if (!k || !(c = avcodec_alloc_context3(k))) return false; c->sample_rate = 48000; c->sample_fmt = AV_SAMPLE_FMT_FLTP; c->bit_rate = kbps * 1000; c->flags |= AV_CODEC_FLAG_GLOBAL_HEADER; av_channel_layout_default(&c->ch_layout, 2); c->time_base = {1, 48000};
        if (avcodec_open2(c, k, 0) < 0) return false; f = av_frame_alloc(); f->nb_samples = c->frame_size; f->format = c->sample_fmt; f->sample_rate = 48000; av_channel_layout_copy(&f->ch_layout, &c->ch_layout); p = av_packet_alloc(); return av_frame_get_buffer(f, 0) >= 0;
    }
    template <class F> bool drain(F out) { int r; while (!(r = avcodec_receive_packet(c, p))) { bool ok = out(p->data, (size_t)p->size, p->pts); av_packet_unref(p); if (!ok) return false; } return r == AVERROR(EAGAIN) || r == AVERROR_EOF; }
    template <class F> bool put(float l, float r, F out) { if (!have && av_frame_make_writable(f) < 0) return false; ((float *)f->data[0])[have] = l; ((float *)f->data[1])[have] = r; if (++have < c->frame_size) return true; f->nb_samples = have; have = 0; f->pts = at; at += f->nb_samples; return avcodec_send_frame(c, f) >= 0 && drain(out); }
    template <class F> bool end(F out) { if (have) { f->nb_samples = have; f->pts = at; have = 0; if (avcodec_send_frame(c, f) < 0) return false; } return avcodec_send_frame(c, 0) >= 0 && drain(out); }
    ~AudioEnc() { av_frame_free(&f); av_packet_free(&p); avcodec_free_context(&c); }
};
