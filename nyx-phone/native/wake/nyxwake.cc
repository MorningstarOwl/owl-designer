// The microWakeWord audio front end for Nyx's wake word: TensorFlow Lite Micro's microfrontend (the C code
// pymicro-features wraps, built from its 2.0.2 source by native/fetch.sh) with pymicro-features' settings, so the
// features match the ones hey_nyx was trained and scored on.
//
// libnyxwake.so: JNI for house.owl.nyx.voice.WakeFrontend.
// libwakefeat.so (with -DWAKEFEAT_MAIN): a command-line tool that prints the features of a raw 16 kHz s16le file,
// one line of 40 uint16 values per 10 ms step, to compare bit for bit against pymicro-features.
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>

extern "C" {
#include "tensorflow/lite/experimental/microfrontend/lib/frontend.h"
#include "tensorflow/lite/experimental/microfrontend/lib/frontend_util.h"
}

static const int SAMPLES_PER_CHUNK = 160;   // 10 ms at 16 kHz
static const float FLOAT32_SCALE = 0.0390625f;

struct Handle {
    FrontendConfig cfg;
    FrontendState st;
};

static void init_cfg(FrontendConfig *cfg) {   // pymicro-features 2.0.2, micro_features.cpp
    cfg->window.size_ms = 30;
    cfg->window.step_size_ms = 10;
    cfg->filterbank.num_channels = 40;
    cfg->filterbank.lower_band_limit = 125.0f;
    cfg->filterbank.upper_band_limit = 7500.0f;
    cfg->noise_reduction.smoothing_bits = 10;
    cfg->noise_reduction.even_smoothing = 0.025f;
    cfg->noise_reduction.odd_smoothing = 0.06f;
    cfg->noise_reduction.min_signal_remaining = 0.05f;
    cfg->pcan_gain_control.enable_pcan = 1;
    cfg->pcan_gain_control.strength = 0.95f;
    cfg->pcan_gain_control.offset = 80.0f;
    cfg->pcan_gain_control.gain_bits = 21;
    cfg->log_scale.enable_log = 1;
    cfg->log_scale.scale_shift = 6;
}

static Handle *create() {
    Handle *h = (Handle *)calloc(1, sizeof(Handle));
    if (!h) return nullptr;
    init_cfg(&h->cfg);
    if (!FrontendPopulateState(&h->cfg, &h->st, 16000)) {
        free(h);
        return nullptr;
    }
    return h;
}

#ifdef WAKEFEAT_MAIN
int main(int argc, char **argv) {
    if (argc < 2) {
        fprintf(stderr, "usage: wakefeat FILE.raw (16 kHz s16le mono)\n");
        return 2;
    }
    FILE *f = fopen(argv[1], "rb");
    if (!f) return 1;
    Handle *h = create();
    int16_t buf[SAMPLES_PER_CHUNK];
    while (fread(buf, 2, SAMPLES_PER_CHUNK, f) == (size_t)SAMPLES_PER_CHUNK) {
        size_t read = 0;
        FrontendOutput o = FrontendProcessSamples(&h->st, buf, SAMPLES_PER_CHUNK, &read);
        if (!o.size) continue;
        for (size_t i = 0; i < o.size; i++) printf(i ? " %u" : "%u", o.values[i]);
        printf("\n");
    }
    fclose(f);
    return 0;
}
#else
#include <jni.h>

extern "C" JNIEXPORT jlong JNICALL Java_house_owl_nyx_voice_WakeFrontend_create(JNIEnv *, jclass) {
    return (jlong)(intptr_t)create();
}

extern "C" JNIEXPORT void JNICALL Java_house_owl_nyx_voice_WakeFrontend_destroy(JNIEnv *, jclass, jlong p) {
    Handle *h = (Handle *)(intptr_t)p;
    if (!h) return;
    FrontendFreeStateContents(&h->st);
    free(h);
}

extern "C" JNIEXPORT void JNICALL Java_house_owl_nyx_voice_WakeFrontend_reset(JNIEnv *, jclass, jlong p) {
    Handle *h = (Handle *)(intptr_t)p;
    if (!h) return;
    FrontendFreeStateContents(&h->st);
    FrontendPopulateState(&h->cfg, &h->st, 16000);
}

// One 10 ms frame (160 samples) in; 40 features (pymicro-features' float scale) out. Returns how many were
// written: 40, or 0 while the first window fills.
extern "C" JNIEXPORT jint JNICALL Java_house_owl_nyx_voice_WakeFrontend_process(JNIEnv *env, jclass, jlong p,
                                                                                jshortArray pcm, jfloatArray out) {
    Handle *h = (Handle *)(intptr_t)p;
    if (!h || env->GetArrayLength(pcm) < SAMPLES_PER_CHUNK) return -1;
    jshort samples[SAMPLES_PER_CHUNK];
    env->GetShortArrayRegion(pcm, 0, SAMPLES_PER_CHUNK, samples);
    size_t read = 0;
    FrontendOutput o = FrontendProcessSamples(&h->st, (const int16_t *)samples, SAMPLES_PER_CHUNK, &read);
    if (!o.size) return 0;
    jsize n = env->GetArrayLength(out);
    if ((size_t)n < o.size) return -1;
    float v[64];
    for (size_t i = 0; i < o.size && i < 64; i++) v[i] = o.values[i] * FLOAT32_SCALE;
    env->SetFloatArrayRegion(out, 0, (jsize)o.size, v);
    return (jint)o.size;
}
#endif
