// Audio data path. Both I2S buses are clocked by the XMOS, so these two tasks run at the XMOS's sample clock:
//  - speaker: TinyUSB OUT FIFO (16-bit) -> 32-bit I2S to the AIC3204 (the XMOS hears the same samples as its AEC
//    reference). Draining the FIFO at the I2S pace lets TinyUSB's FIFO-count feedback steer the host's rate.
//  - mic: XMOS 16 kHz I2S (ch0 AGC, ch1 NS) -> 3x polyphase upsampler -> TinyUSB IN FIFO at 48 kHz. TinyUSB's IN
//    flow control sizes packets (47/48/49 frames) from the FIFO level, so the host follows the XMOS clock too.
#include <math.h>
#include <stdio.h>
#include <string.h>

#include "board.h"
#include "driver/i2s_std.h"
#include "esp_check.h"
#include "esp_log.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "hw.h"
#include "tusb.h"
#include "upsample_taps.h"

static const char *TAG = "audio";

static i2s_chan_handle_t s_tx, s_rx;

#define SPK_FRAMES 48  // 1 ms at 48 kHz
#define MIC_IN_FRAMES 16  // 1 ms at 16 kHz
#define MIC_OUT_FRAMES (MIC_IN_FRAMES * UPS_L)

enum { ST_SPK_UNDERRUN, ST_SPK_FRAMES, ST_MIC_OVERRUN, ST_MIC_FRAMES, ST_SPK_EMPTY, ST_RX_PKTS, ST_RX_GAPS, ST_COUNT };
static volatile uint32_t s_stats[ST_COUNT];
static volatile float s_spk_peak;
static volatile uint32_t s_fifo_min = UINT32_MAX, s_fifo_max, s_rx_maxgap_us;
static volatile int64_t s_rx_last_us;

uint32_t audio_stat(int which) { return (which >= 0 && which < ST_COUNT) ? s_stats[which] : 0; }

// Counts speaker packets and the longest gap between them (ISR context).
bool tud_audio_rx_done_isr(uint8_t rhport, uint16_t n_bytes_received, uint8_t func_id, uint8_t ep_out,
                           uint8_t cur_alt_setting)
{
    (void)rhport; (void)n_bytes_received; (void)func_id; (void)ep_out; (void)cur_alt_setting;
    int64_t now = esp_timer_get_time();
    if (s_rx_last_us) {
        uint32_t gap = (uint32_t)(now - s_rx_last_us);
        if (gap > s_rx_maxgap_us) s_rx_maxgap_us = gap;
        if (gap > 1500) s_stats[ST_RX_GAPS]++;
    }
    s_rx_last_us = now;
    s_stats[ST_RX_PKTS]++;
    return true;
}

// One line of counters; the min/max/gap figures restart after each call.
void audio_stats_line(char *buf, size_t n)
{
    uint32_t fmin = s_fifo_min == UINT32_MAX ? 0 : s_fifo_min;
    snprintf(buf, n,
             "stats spk_frames=%lu spk_underruns=%lu spk_empty=%lu rx_pkts=%lu rx_gaps=%lu rx_maxgap_us=%lu "
             "fifo_min=%lu fifo_max=%lu fifo_half=%u mic_frames=%lu mic_overruns=%lu spk=%d mic=%d",
             (unsigned long)s_stats[ST_SPK_FRAMES], (unsigned long)s_stats[ST_SPK_UNDERRUN],
             (unsigned long)s_stats[ST_SPK_EMPTY], (unsigned long)s_stats[ST_RX_PKTS], (unsigned long)s_stats[ST_RX_GAPS],
             (unsigned long)s_rx_maxgap_us, (unsigned long)fmin, (unsigned long)s_fifo_max,
             (unsigned)(CFG_TUD_AUDIO_FUNC_1_EP_OUT_SW_BUF_SZ / 2), (unsigned long)s_stats[ST_MIC_FRAMES],
             (unsigned long)s_stats[ST_MIC_OVERRUN], usb_spk_streaming(), usb_mic_streaming());
    s_fifo_min = UINT32_MAX;
    s_fifo_max = 0;
    s_rx_maxgap_us = 0;
}

void audio_spk_level(float *out) { *out = s_spk_peak; }

// mic channel gains (ch1, the NS tap, has no AGC and sits low)
float g_mic_gain[2] = {1.0f, 4.0f};

static esp_err_t i2s_setup(void)
{
    i2s_chan_config_t txc = I2S_CHANNEL_DEFAULT_CONFIG(I2S_NUM_0, I2S_ROLE_SLAVE);
    txc.dma_desc_num = 4;
    txc.dma_frame_num = SPK_FRAMES;
    txc.auto_clear = true;  // silence, not stale samples, if we ever fall behind
    ESP_RETURN_ON_ERROR(i2s_new_channel(&txc, &s_tx, NULL), TAG, "tx chan");
    i2s_std_config_t tx = {
        .clk_cfg = I2S_STD_CLK_DEFAULT_CONFIG(SPK_RATE),
        .slot_cfg = I2S_STD_PHILIPS_SLOT_DEFAULT_CONFIG(I2S_DATA_BIT_WIDTH_32BIT, I2S_SLOT_MODE_STEREO),
        .gpio_cfg = {.mclk = I2S_GPIO_UNUSED, .bclk = PIN_SPK_BCLK, .ws = PIN_SPK_LRCLK, .dout = PIN_SPK_DOUT,
                     .din = I2S_GPIO_UNUSED},
    };
    ESP_RETURN_ON_ERROR(i2s_channel_init_std_mode(s_tx, &tx), TAG, "tx init");

    i2s_chan_config_t rxc = I2S_CHANNEL_DEFAULT_CONFIG(I2S_NUM_1, I2S_ROLE_SLAVE);
    rxc.dma_desc_num = 6;
    rxc.dma_frame_num = MIC_IN_FRAMES;
    ESP_RETURN_ON_ERROR(i2s_new_channel(&rxc, NULL, &s_rx), TAG, "rx chan");
    i2s_std_config_t rx = {
        .clk_cfg = I2S_STD_CLK_DEFAULT_CONFIG(MIC_RATE),
        .slot_cfg = I2S_STD_PHILIPS_SLOT_DEFAULT_CONFIG(I2S_DATA_BIT_WIDTH_32BIT, I2S_SLOT_MODE_STEREO),
        .gpio_cfg = {.mclk = I2S_GPIO_UNUSED, .bclk = PIN_MIC_BCLK, .ws = PIN_MIC_LRCLK, .dout = I2S_GPIO_UNUSED,
                     .din = PIN_MIC_DIN},
    };
    ESP_RETURN_ON_ERROR(i2s_channel_init_std_mode(s_rx, &rx), TAG, "rx init");
    ESP_RETURN_ON_ERROR(i2s_channel_enable(s_tx), TAG, "tx enable");
    ESP_RETURN_ON_ERROR(i2s_channel_enable(s_rx), TAG, "rx enable");
    return ESP_OK;
}

// ---------------------------------------------------------------- speaker

static void spk_task(void *arg)
{
    static int16_t usb[SPK_FRAMES * 2];
    static int32_t out[SPK_FRAMES * 2];
    const uint16_t half = CFG_TUD_AUDIO_FUNC_1_EP_OUT_SW_BUF_SZ / 2;
    bool primed = false;
    float peak = 0;
    while (1) {
        size_t got = 0;
        if (usb_spk_streaming()) {
            if (!primed && tud_audio_available() >= half) {
                primed = true;
            }
            if (primed) {
                uint32_t lvl = tud_audio_available();
                if (lvl < s_fifo_min) s_fifo_min = lvl;
                if (lvl > s_fifo_max) s_fifo_max = lvl;
                got = tud_audio_read(usb, sizeof(usb));
                got -= got % 4;
                if (got < sizeof(usb)) {
                    s_stats[ST_SPK_UNDERRUN]++;
                    if (got == 0) {
                        s_stats[ST_SPK_EMPTY]++;
                        primed = false;  // stream paused: buffer up again before resuming
                    }
                }
            }
        } else {
            primed = false;
        }
        size_t frames = got / 4;
        float p = 0;
        for (size_t i = 0; i < SPK_FRAMES * 2; i++) {
            int32_t s = i < frames * 2 ? usb[i] : 0;
            out[i] = s << 16;
            int32_t a = s < 0 ? -s : s;
            if (a > p) p = a;
        }
        p /= 32768.0f;
        peak = p > peak ? p : peak * 0.97f;  // ~30 ms decay at 1 ms per pass
        s_spk_peak = peak;
        s_stats[ST_SPK_FRAMES] += frames;
        size_t w;
        i2s_channel_write(s_tx, out, sizeof(out), &w, portMAX_DELAY);
    }
}

// ---------------------------------------------------------------- microphone

static void mic_task(void *arg)
{
    static int32_t in[MIC_IN_FRAMES * 2];
    static int16_t out[MIC_OUT_FRAMES * 2];
    static float hist[2][UPS_TAPS];  // per-channel input history, newest last
    while (1) {
        size_t r = 0;
        if (i2s_channel_read(s_rx, in, sizeof(in), &r, portMAX_DELAY) != ESP_OK || r != sizeof(in)) {
            continue;
        }
        bool muted = ctrl_mic_muted();
        for (int f = 0; f < MIC_IN_FRAMES; f++) {
            for (int ch = 0; ch < 2; ch++) {
                memmove(&hist[ch][0], &hist[ch][1], (UPS_TAPS - 1) * sizeof(float));
                hist[ch][UPS_TAPS - 1] = muted ? 0.0f : (float)in[2 * f + ch] / 2147483648.0f;
                for (int ph = 0; ph < UPS_L; ph++) {
                    float acc = 0;
                    const float *t = ups_taps[ph];
                    for (int k = 0; k < UPS_TAPS; k++) {
                        acc += t[k] * hist[ch][UPS_TAPS - 1 - k];
                    }
                    acc *= g_mic_gain[ch] * 32768.0f;
                    if (acc > 32767.0f) acc = 32767.0f;
                    if (acc < -32768.0f) acc = -32768.0f;
                    out[2 * (f * UPS_L + ph) + ch] = (int16_t)lrintf(acc);
                }
            }
        }
        s_stats[ST_MIC_FRAMES] += MIC_OUT_FRAMES;
        if (usb_mic_streaming()) {
            uint16_t n = tud_audio_write(out, sizeof(out));
            if (n < sizeof(out)) s_stats[ST_MIC_OVERRUN]++;
        }
    }
}

esp_err_t audio_start(void)
{
    ESP_RETURN_ON_ERROR(i2s_setup(), TAG, "i2s");
    xTaskCreatePinnedToCore(spk_task, "spk", 4096, NULL, 10, NULL, 1);
    xTaskCreatePinnedToCore(mic_task, "mic", 4096, NULL, 9, NULL, 1);
    return ESP_OK;
}
