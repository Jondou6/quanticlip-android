// Turning pictures into VP9 (libvpx) or H.264 (Cisco's OpenH264, see codec.h) and sound into AAC (FFmpeg's own encoder, as a separate LGPL library).
#pragma once
#include <vpx/vp8cx.h>
#include <vpx/vpx_encoder.h>
extern "C" {
#include <libavcodec/avcodec.h>
#include <libavutil/channel_layout.h>
#include <libavutil/opt.h>
}
#ifdef __SSSE3__
#include <tmmintrin.h>
#endif
#include "codec.h"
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
struct H264Enc {
    ISVCEncoder *e = nullptr; int w = 0, h = 0; std::vector<uint8_t> yuv, out; bool key = false;
    bool open(int W, int H, int fps, double mbps) {
        w = W; h = H; if (!cisco.load() || cisco.newEnc(&e) || !e) return false; SEncParamExt p; e->GetDefaultParams(&p); int lv = WELS_LOG_QUIET; e->SetOption(ENCODER_OPTION_TRACE_LEVEL, &lv);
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
    void close() { if (e) { e->Uninitialize(); cisco.endEnc(e); e = nullptr; } }
    ~H264Enc() { close(); }
};
struct Vp9Enc {
    vpx_codec_ctx_t c = {}; bool live = false, key = false; int w = 0, h = 0, kbps = 0; i64 last = -1; std::vector<uint8_t> yuv, out;
    bool open(int W, int H, int fps, double mbps) {
        w = W; h = H; vpx_codec_enc_cfg_t g; if (vpx_codec_enc_config_default(vpx_codec_vp9_cx(), &g, 0)) return false; unsigned t = max(1u, min(W >= 1280 ? 4u : 2u, std::thread::hardware_concurrency())); kbps = (int)(mbps * 1000);
        g.g_w = (unsigned)w; g.g_h = (unsigned)h; g.g_timebase = {1, 1000}; g.g_threads = t; g.g_lag_in_frames = 0; g.g_pass = VPX_RC_ONE_PASS; g.g_error_resilient = 0; g.rc_end_usage = VPX_CBR; g.rc_target_bitrate = (unsigned)kbps; g.rc_dropframe_thresh = 0; g.rc_resize_allowed = 0; g.rc_min_quantizer = 4; g.rc_max_quantizer = 48; g.rc_undershoot_pct = 50; g.rc_overshoot_pct = 100; g.rc_buf_sz = 3000; g.rc_buf_initial_sz = 1500; g.rc_buf_optimal_sz = 2000; g.kf_mode = VPX_KF_DISABLED;
        if (vpx_codec_enc_init(&c, vpx_codec_vp9_cx(), &g, 0)) return false; live = true; auto set = [&](auto id, int v) { vpx_codec_control_(&c, id, v); }; set(VP8E_SET_CPUUSED, w * h * (fps > 30 ? 2 : 1) > 2200000 ? 9 : 8); set(VP9E_SET_TUNE_CONTENT, VP9E_CONTENT_SCREEN); set(VP9E_SET_ROW_MT, 1); set(VP9E_SET_TILE_COLUMNS, t >= 4 ? 2 : t >= 2 ? 1 : 0); set(VP9E_SET_AQ_MODE, 0); set(VP8E_SET_STATIC_THRESHOLD, 0); set(VP8E_SET_MAX_INTRA_BITRATE_PCT, 1200); set(VP9E_SET_NOISE_SENSITIVITY, 0); set(VP9E_SET_COLOR_SPACE, VPX_CS_BT_709); set(VP9E_SET_COLOR_RANGE, 0); yuv.resize((size_t)w * h * 3 / 2); return true;
    }
    bool encode(const uint8_t *bgrx, int stride, i64 ms, bool wantKey) {
        uint8_t *Y = yuv.data(), *U = Y + (size_t)w * h, *V = U + (size_t)w * h / 4; toI420(bgrx, stride, w, h, Y, U, V); vpx_image_t im; if (!vpx_img_wrap(&im, VPX_IMG_FMT_I420, (unsigned)w, (unsigned)h, 1, Y)) return false; im.cs = VPX_CS_BT_709; im.range = VPX_CR_STUDIO_RANGE; ms = max(ms, last + 1); unsigned long len = (unsigned long)(last < 0 ? 33 : min((i64)500, ms - last)); last = ms;
        out.clear(); key = false; if (vpx_codec_encode(&c, &im, ms, len, wantKey ? VPX_EFLAG_FORCE_KF : 0, VPX_DL_REALTIME)) return false; vpx_codec_iter_t it = 0; while (auto *p = vpx_codec_get_cx_data(&c, &it)) if (p->kind == VPX_CODEC_CX_FRAME_PKT) { auto *b = (const uint8_t *)p->data.frame.buf; out.insert(out.end(), b, b + p->data.frame.sz); key = p->data.frame.flags & VPX_FRAME_IS_KEY; } return true;
    }
    void close() { if (live) { vpx_codec_destroy(&c); live = false; } last = -1; } ~Vp9Enc() { close(); }
};
struct VideoEnc { // H.264 when the person has turned it on, otherwise VP9
    H264Enc a; Vp9Enc b; bool vp9 = false, key = false; std::vector<uint8_t> out;
    bool open(int w, int h, int fps, double mbps, bool h264) { close(); vp9 = !(h264 && a.open(w, h, fps, mbps)); return !vp9 || b.open(w, h, fps, mbps); }
    bool encode(const uint8_t *px, int stride, i64 ms, bool wantKey) { bool ok = vp9 ? b.encode(px, stride, ms, wantKey) : a.encode(px, stride, ms, wantKey); out.swap(vp9 ? b.out : a.out); key = vp9 ? b.key : a.key; return ok; }
    void close() { a.close(); b.close(); }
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
