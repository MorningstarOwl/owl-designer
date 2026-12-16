// TinyUSB device glue: PHY + stack task, UAC2 control requests (clock, speaker volume/mute), stream state, CDC.
// Control-request handling follows Espressif's usb_device_uac component (Apache-2.0). The audio data path is in
// audio.c: it reads/writes TinyUSB's software FIFOs at the XMOS's I2S clock, so the speaker feedback (FIFO count)
// and the mic's flow control both track the real sample clock instead of the USB frame clock.
#include <stdarg.h>
#include <string.h>

#include "esp_check.h"
#include "esp_log.h"
#include "esp_private/usb_phy.h"
#include "freertos/FreeRTOS.h"
#include "freertos/semphr.h"
#include "freertos/task.h"
#include "hw.h"
#include "tusb.h"

static const char *TAG = "usb";

static usb_phy_handle_t s_phy;
static SemaphoreHandle_t s_cdc_lock;
static volatile bool s_spk_on, s_mic_on;

static int8_t s_mute[NYX_SPK_CHANNELS + 1];
static int16_t s_vol[NYX_SPK_CHANNELS + 1];  // 1/256 dB; master + L + R

#define VOL_MIN (-127 * 128)  // -63.5 dB, the DAC's floor
#define VOL_MAX (24 * 128)    // +12 dB: the stock firmware also runs the DAC above 0 dB (to ~+11) at full volume
#define VOL_RES 128           // 0.5 dB, the DAC's step

bool usb_spk_streaming(void) { return s_spk_on; }
bool usb_mic_streaming(void) { return s_mic_on; }

static void apply_volume(void)
{
    bool mute = s_mute[0] || (s_mute[1] && s_mute[2]);
    int v = s_vol[0] + (s_vol[1] + s_vol[2]) / 2;  // master plus the average channel trim
    dac_set_volume_db2(v / 128);
    dac_set_mute(mute);
}

// ---------------------------------------------------------------- stack

static void tusb_task(void *arg)
{
    while (1) {
        tud_task();
    }
}

esp_err_t usb_start(void)
{
    s_cdc_lock = xSemaphoreCreateMutex();
    s_vol[0] = -20 * 256;  // -20 dB until the host restores its own level
    usb_phy_config_t phy = {
        .controller = USB_PHY_CTRL_OTG,
        .otg_mode = USB_OTG_MODE_DEVICE,
        .target = USB_PHY_TARGET_INT,
    };
    ESP_RETURN_ON_ERROR(usb_new_phy(&phy, &s_phy), TAG, "phy");
    ESP_RETURN_ON_FALSE(tusb_init(), ESP_FAIL, TAG, "tusb_init");
    apply_volume();
    xTaskCreatePinnedToCore(tusb_task, "tinyusb", 4096, NULL, 6, NULL, 0);
    return ESP_OK;
}

void tud_mount_cb(void) { ESP_LOGI(TAG, "mounted"); }
void tud_umount_cb(void)
{
    s_spk_on = s_mic_on = false;
    ESP_LOGI(TAG, "unmounted");
}
void tud_suspend_cb(bool remote_wakeup_en)
{
    (void)remote_wakeup_en;
    s_spk_on = s_mic_on = false;
}

// ---------------------------------------------------------------- audio control

static bool clock_get(uint8_t rhport, audio_control_request_t const *req)
{
    if (req->bControlSelector == AUDIO_CS_CTRL_SAM_FREQ) {
        if (req->bRequest == AUDIO_CS_REQ_CUR) {
            audio_control_cur_4_t cur = {(int32_t)tu_htole32(NYX_SAMPLE_RATE)};
            return tud_audio_buffer_and_schedule_control_xfer(rhport, (tusb_control_request_t const *)req, &cur, sizeof(cur));
        }
        if (req->bRequest == AUDIO_CS_REQ_RANGE) {
            audio_control_range_4_n_t(1) r = {.wNumSubRanges = tu_htole16(1)};
            r.subrange[0].bMin = NYX_SAMPLE_RATE;
            r.subrange[0].bMax = NYX_SAMPLE_RATE;
            r.subrange[0].bRes = 0;
            return tud_audio_buffer_and_schedule_control_xfer(rhport, (tusb_control_request_t const *)req, &r, sizeof(r));
        }
    } else if (req->bControlSelector == AUDIO_CS_CTRL_CLK_VALID && req->bRequest == AUDIO_CS_REQ_CUR) {
        audio_control_cur_1_t v = {.bCur = 1};
        return tud_audio_buffer_and_schedule_control_xfer(rhport, (tusb_control_request_t const *)req, &v, sizeof(v));
    }
    return false;
}

static bool clock_set(audio_control_request_t const *req, uint8_t const *buf)
{
    if (req->bRequest != AUDIO_CS_REQ_CUR || req->bControlSelector != AUDIO_CS_CTRL_SAM_FREQ) return false;
    if (req->wLength != sizeof(audio_control_cur_4_t)) return false;
    return ((audio_control_cur_4_t const *)buf)->bCur == NYX_SAMPLE_RATE;
}

static bool fu_get(uint8_t rhport, audio_control_request_t const *req)
{
    uint8_t ch = req->bChannelNumber;
    if (ch > NYX_SPK_CHANNELS) return false;
    if (req->bControlSelector == AUDIO_FU_CTRL_MUTE && req->bRequest == AUDIO_CS_REQ_CUR) {
        audio_control_cur_1_t m = {.bCur = s_mute[ch]};
        return tud_audio_buffer_and_schedule_control_xfer(rhport, (tusb_control_request_t const *)req, &m, sizeof(m));
    }
    if (req->bControlSelector == AUDIO_FU_CTRL_VOLUME) {
        if (req->bRequest == AUDIO_CS_REQ_RANGE) {
            audio_control_range_2_n_t(1) r = {.wNumSubRanges = tu_htole16(1)};
            r.subrange[0].bMin = tu_htole16(VOL_MIN);
            r.subrange[0].bMax = tu_htole16(VOL_MAX);
            r.subrange[0].bRes = tu_htole16(VOL_RES);
            return tud_audio_buffer_and_schedule_control_xfer(rhport, (tusb_control_request_t const *)req, &r, sizeof(r));
        }
        if (req->bRequest == AUDIO_CS_REQ_CUR) {
            audio_control_cur_2_t v = {.bCur = tu_htole16(s_vol[ch])};
            return tud_audio_buffer_and_schedule_control_xfer(rhport, (tusb_control_request_t const *)req, &v, sizeof(v));
        }
    }
    return false;
}

static bool fu_set(audio_control_request_t const *req, uint8_t const *buf)
{
    uint8_t ch = req->bChannelNumber;
    if (req->bRequest != AUDIO_CS_REQ_CUR || ch > NYX_SPK_CHANNELS) return false;
    if (req->bControlSelector == AUDIO_FU_CTRL_MUTE) {
        if (req->wLength != sizeof(audio_control_cur_1_t)) return false;
        s_mute[ch] = ((audio_control_cur_1_t const *)buf)->bCur;
    } else if (req->bControlSelector == AUDIO_FU_CTRL_VOLUME) {
        if (req->wLength != sizeof(audio_control_cur_2_t)) return false;
        int v = (int16_t)tu_le16toh(((audio_control_cur_2_t const *)buf)->bCur);
        if (v < VOL_MIN) v = VOL_MIN;
        if (v > VOL_MAX) v = VOL_MAX;
        s_vol[ch] = (int16_t)v;
    } else {
        return false;
    }
    apply_volume();
    return true;
}

bool tud_audio_get_req_entity_cb(uint8_t rhport, tusb_control_request_t const *p_request)
{
    audio_control_request_t const *req = (audio_control_request_t const *)p_request;
    if (req->bEntityID == UAC2_CLOCK) return clock_get(rhport, req);
    if (req->bEntityID == UAC2_SPK_FU) return fu_get(rhport, req);
    return false;
}

bool tud_audio_set_req_entity_cb(uint8_t rhport, tusb_control_request_t const *p_request, uint8_t *buf)
{
    (void)rhport;
    audio_control_request_t const *req = (audio_control_request_t const *)p_request;
    if (req->bEntityID == UAC2_CLOCK) return clock_set(req, buf);
    if (req->bEntityID == UAC2_SPK_FU) return fu_set(req, buf);
    return false;
}

void tud_audio_feedback_params_cb(uint8_t func_id, uint8_t alt_itf, audio_feedback_params_t *p)
{
    (void)func_id;
    (void)alt_itf;
    p->method = AUDIO_FEEDBACK_METHOD_FIFO_COUNT;
    p->sample_freq = NYX_SAMPLE_RATE;
}

static void prefill_mic(void)
{
    // Start the mic FIFO at the flow-control setpoint (half full) so the first packets are full size.
    tu_fifo_t *ff = tud_audio_get_ep_in_ff();
    if (!ff) return;
    static const uint8_t zeros[64];
    uint16_t want = tu_fifo_depth(ff) / 2;
    want -= want % (NYX_BYTES_PER_SAMPLE * NYX_MIC_CHANNELS);
    while (want) {
        uint16_t n = want > sizeof(zeros) ? sizeof(zeros) : want;
        if (tud_audio_write(zeros, n) != n) break;
        want -= n;
    }
}

bool tud_audio_set_itf_cb(uint8_t rhport, tusb_control_request_t const *p_request)
{
    (void)rhport;
    uint8_t itf = tu_u16_low(tu_le16toh(p_request->wIndex));
    uint8_t alt = tu_u16_low(tu_le16toh(p_request->wValue));
    if (itf == ITF_AUDIO_SPK) {
        s_spk_on = alt != 0;
    } else if (itf == ITF_AUDIO_MIC) {
        if (alt != 0) {
            tud_audio_clear_ep_in_ff();
            prefill_mic();
        }
        s_mic_on = alt != 0;
    }
    return true;
}

bool tud_audio_set_itf_close_ep_cb(uint8_t rhport, tusb_control_request_t const *p_request)
{
    (void)rhport;
    uint8_t itf = tu_u16_low(tu_le16toh(p_request->wIndex));
    if (itf == ITF_AUDIO_SPK) s_spk_on = false;
    if (itf == ITF_AUDIO_MIC) s_mic_on = false;
    return true;
}

// ---------------------------------------------------------------- CDC

bool usb_cdc_connected(void) { return tud_cdc_connected(); }

void usb_cdc_write(const char *s)
{
    if (!s_cdc_lock || !tud_cdc_connected()) return;
    xSemaphoreTake(s_cdc_lock, portMAX_DELAY);
    size_t n = strlen(s);
    if (tud_cdc_write_available() >= n) {  // never block a caller on a slow reader: drop instead
        tud_cdc_write(s, n);
        tud_cdc_write_flush();
    }
    xSemaphoreGive(s_cdc_lock);
}

void tud_cdc_rx_cb(uint8_t itf)
{
    (void)itf;
    static char line[160];
    static size_t len;
    uint8_t buf[64];
    uint32_t n;
    while ((n = tud_cdc_read(buf, sizeof(buf))) > 0) {
        for (uint32_t i = 0; i < n; i++) {
            char c = (char)buf[i];
            if (c == '\r' || c == '\n') {
                if (len) {
                    line[len] = 0;
                    ctrl_handle_line(line);
                    len = 0;
                }
            } else if (len < sizeof(line) - 1) {
                line[len++] = c;
            }
        }
    }
}

void usb_detach(void)
{
    tud_disconnect();
}
