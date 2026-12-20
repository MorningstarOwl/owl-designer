// Inputs and the control protocol on the CDC serial port. One text line per message.
//
// Device -> host:
//   hello nyx-voice-pe <fw> xmos=<ver>      on connect and on `info`
//   dial <+n|-n>                            dial turned (one per detent)
//   btn down | btn up                       center button
//   mute 0|1                                side switch (1 = mics off; the firmware sends silence then)
//   jack 0|1                                3.5 mm plug
//   # <text>                                log line
// Host -> device:
//   led off|idle|listen|think|speak|error   ring mode
//   vol <0-100>                             show a volume arc for 1.5 s
//   rgb <r> <g> <b>   bri <0-100>           ring colour / brightness
//   accent <r> <g> <b>                      colour for think and the volume arc (default: the ring colour)
//   dump                                    answer with the 12 pixels being driven: "# px bri=.. mode=.. rrggbb x12"
//   micgain <ch> <x>                        mic channel gain (ch 0 AGC, ch 1 NS; default 1 and 4)
//   stages <c0> <c1>                        XMOS pipeline stage per channel (0 none .. 4 AGC)
//   state                                   re-send mute/jack/btn
//   stats                                   audio counters
//   info | ping | reboot | bootloader       (bootloader: reboot into the ROM's USB download mode)
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "board.h"
#include "driver/gpio.h"
#include "driver/pulse_cnt.h"
#include "esp_log.h"
#include "esp_system.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "hw.h"
#include "soc/rtc_cntl_reg.h"

static const char *TAG = "ctrl";
extern float g_mic_gain[2];

static pcnt_unit_handle_t s_pcnt;
static volatile bool s_muted, s_btn, s_jack;
static bool s_was_connected;

bool ctrl_mic_muted(void) { return s_muted; }

static void sendf(const char *fmt, ...) __attribute__((format(printf, 1, 2)));
static void sendf(const char *fmt, ...)
{
    char buf[320];
    va_list ap;
    va_start(ap, fmt);
    int n = vsnprintf(buf, sizeof(buf) - 2, fmt, ap);
    va_end(ap);
    if (n < 0) return;
    if (n > (int)sizeof(buf) - 2) n = sizeof(buf) - 2;
    buf[n++] = '\n';
    buf[n] = 0;
    usb_cdc_write(buf);
}

void ctrl_send_line(const char *line)
{
    sendf("%s", line);
}

void ctrl_log(const char *fmt, ...)
{
    char buf[180] = "# ";
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(buf + 2, sizeof(buf) - 2, fmt, ap);
    va_end(ap);
    sendf("%s", buf);
}

// ESP_LOG output also goes to the serial port as "# ..." lines (and still to UART0).
static int log_vprintf(const char *fmt, va_list ap)
{
    char buf[200];
    va_list ap2;
    va_copy(ap2, ap);
    int n = vsnprintf(buf, sizeof(buf), fmt, ap2);
    va_end(ap2);
    if (n > 0) {
        char *p = buf;
        while (*p == '\n' || *p == '\r') p++;
        size_t l = strlen(p);
        while (l && (p[l - 1] == '\n' || p[l - 1] == '\r')) p[--l] = 0;
        if (l) ctrl_log("%s", p);
    }
    return vprintf(fmt, ap);
}

static void send_hello(void) { sendf("hello nyx-voice-pe %s xmos=%s", NYX_FW_VERSION, xmos_version()); }

static void send_state(void)
{
    sendf("mute %d", s_muted);
    sendf("jack %d", s_jack);
    sendf("btn %s", s_btn ? "down" : "up");
}

void ctrl_handle_line(char *line)
{
    char *save;
    char *cmd = strtok_r(line, " \t", &save);
    if (!cmd) return;
    char *a1 = strtok_r(NULL, " \t", &save);
    char *a2 = strtok_r(NULL, " \t", &save);
    char *a3 = strtok_r(NULL, " \t", &save);
    if (!strcmp(cmd, "led") && a1) {
        leds_mode(a1);
    } else if (!strcmp(cmd, "vol") && a1) {
        leds_volume(atoi(a1));
    } else if (!strcmp(cmd, "rgb") && a3) {
        leds_rgb(atoi(a1), atoi(a2), atoi(a3));
    } else if (!strcmp(cmd, "accent") && a3) {
        leds_accent(atoi(a1), atoi(a2), atoi(a3));
        sendf("# accent %d %d %d", atoi(a1), atoi(a2), atoi(a3));  // readback, so the host can prove it landed
    } else if (!strcmp(cmd, "dump")) {
        leds_dump();
    } else if (!strcmp(cmd, "bri") && a1) {
        leds_brightness(atoi(a1));
    } else if (!strcmp(cmd, "micgain") && a2) {
        int ch = atoi(a1);
        if (ch == 0 || ch == 1) g_mic_gain[ch] = strtof(a2, NULL);
    } else if (!strcmp(cmd, "stages") && a2) {
        esp_err_t e = xmos_set_stages(atoi(a1), atoi(a2));
        sendf("# stages %s", e == ESP_OK ? "ok" : "failed");
    } else if (!strcmp(cmd, "state")) {
        send_state();
    } else if (!strcmp(cmd, "stats")) {
        char st[300];
        audio_stats_line(st, sizeof(st));
        sendf("%s", st);
    } else if (!strcmp(cmd, "info")) {
        send_hello();
    } else if (!strcmp(cmd, "ping")) {
        sendf("pong");
    } else if (!strcmp(cmd, "reboot")) {
        esp_restart();
    } else if (!strcmp(cmd, "bootloader")) {
        sendf("# rebooting into the ROM download mode");
        vTaskDelay(pdMS_TO_TICKS(100));
        usb_detach();  // the host must see the device leave, or it keeps talking to a device that is gone
        vTaskDelay(pdMS_TO_TICKS(200));
        // Hand the internal PHY back to the USB serial/JTAG unit (the RTC register survives the restart), so the
        // ROM enumerates as the stock Espressif USB-JTAG download port instead of a half-set-up OTG device.
        SET_PERI_REG_MASK(RTC_CNTL_USB_CONF_REG, RTC_CNTL_SW_HW_USB_PHY_SEL);
        CLEAR_PERI_REG_MASK(RTC_CNTL_USB_CONF_REG, RTC_CNTL_SW_USB_PHY_SEL);
        REG_WRITE(RTC_CNTL_OPTION1_REG, RTC_CNTL_FORCE_DOWNLOAD_BOOT);
        esp_restart();
    } else {
        sendf("# unknown: %s", cmd);
    }
}

static void input_task(void *arg)
{
    int last_count = 0;
    int btn_stable = 0, mute_stable = 0, jack_stable = 0;
    bool btn_raw_prev = false, mute_raw_prev = false, jack_raw_prev = false;
    while (1) {
        bool conn = usb_cdc_connected();
        if (conn && !s_was_connected) {
            vTaskDelay(pdMS_TO_TICKS(50));
            send_hello();
            send_state();
        }
        s_was_connected = conn;

        int count = 0;
        pcnt_unit_get_count(s_pcnt, &count);
        int steps = (count - last_count) / 2;  // two edges per detent (as ESPHome's resolution 2)
        if (steps) {
            last_count += steps * 2;
            sendf("dial %+d", steps);
        }

        // 20 ms debounce: a level must hold for 4 polls of 5 ms
        bool b = gpio_get_level(PIN_BUTTON) == 0;
        btn_stable = (b == btn_raw_prev) ? btn_stable + 1 : 0;
        btn_raw_prev = b;
        if (btn_stable == 4 && b != s_btn) {
            s_btn = b;
            sendf("btn %s", b ? "down" : "up");
        }
        bool m = gpio_get_level(PIN_MUTE_SW) == 1;
        mute_stable = (m == mute_raw_prev) ? mute_stable + 1 : 0;
        mute_raw_prev = m;
        if (mute_stable == 4 && m != s_muted) {
            s_muted = m;
            leds_set_muted(m);
            sendf("mute %d", m);
        }
        bool j = gpio_get_level(PIN_JACK) == 1;
        jack_stable = (j == jack_raw_prev) ? jack_stable + 1 : 0;
        jack_raw_prev = j;
        if (jack_stable == 40 && j != s_jack) {  // 200 ms: plugs bounce
            s_jack = j;
            sendf("jack %d", j);
        }
        vTaskDelay(pdMS_TO_TICKS(5));
    }
}

static esp_err_t dial_init(void)
{
    pcnt_unit_config_t uc = {.high_limit = 10000, .low_limit = -10000, .flags.accum_count = true};
    ESP_ERROR_CHECK(pcnt_new_unit(&uc, &s_pcnt));
    pcnt_glitch_filter_config_t gf = {.max_glitch_ns = 1000};
    ESP_ERROR_CHECK(pcnt_unit_set_glitch_filter(s_pcnt, &gf));
    pcnt_chan_config_t ca = {.edge_gpio_num = PIN_DIAL_A, .level_gpio_num = PIN_DIAL_B};
    pcnt_chan_config_t cb = {.edge_gpio_num = PIN_DIAL_B, .level_gpio_num = PIN_DIAL_A};
    pcnt_channel_handle_t a, b;
    ESP_ERROR_CHECK(pcnt_new_channel(s_pcnt, &ca, &a));
    ESP_ERROR_CHECK(pcnt_new_channel(s_pcnt, &cb, &b));
    // full quadrature decoding (4 counts per cycle)
    pcnt_channel_set_edge_action(a, PCNT_CHANNEL_EDGE_ACTION_DECREASE, PCNT_CHANNEL_EDGE_ACTION_INCREASE);
    pcnt_channel_set_level_action(a, PCNT_CHANNEL_LEVEL_ACTION_KEEP, PCNT_CHANNEL_LEVEL_ACTION_INVERSE);
    pcnt_channel_set_edge_action(b, PCNT_CHANNEL_EDGE_ACTION_INCREASE, PCNT_CHANNEL_EDGE_ACTION_DECREASE);
    pcnt_channel_set_level_action(b, PCNT_CHANNEL_LEVEL_ACTION_KEEP, PCNT_CHANNEL_LEVEL_ACTION_INVERSE);
    pcnt_unit_add_watch_point(s_pcnt, 10000);
    pcnt_unit_add_watch_point(s_pcnt, -10000);
    ESP_ERROR_CHECK(pcnt_unit_enable(s_pcnt));
    ESP_ERROR_CHECK(pcnt_unit_clear_count(s_pcnt));
    ESP_ERROR_CHECK(pcnt_unit_start(s_pcnt));
    gpio_set_pull_mode(PIN_DIAL_A, GPIO_PULLUP_ONLY);
    gpio_set_pull_mode(PIN_DIAL_B, GPIO_PULLUP_ONLY);
    return ESP_OK;
}

esp_err_t ctrl_start(void)
{
    gpio_config_t in = {
        .pin_bit_mask = (1ULL << PIN_BUTTON) | (1ULL << PIN_MUTE_SW) | (1ULL << PIN_JACK),
        .mode = GPIO_MODE_INPUT,
    };
    gpio_config(&in);
    gpio_set_pull_mode(PIN_BUTTON, GPIO_PULLUP_ONLY);
    s_muted = gpio_get_level(PIN_MUTE_SW) == 1;
    s_jack = gpio_get_level(PIN_JACK) == 1;
    leds_set_muted(s_muted);
    dial_init();
    esp_log_set_vprintf(log_vprintf);
    xTaskCreatePinnedToCore(input_task, "input", 4096, NULL, 5, NULL, 0);
    ESP_LOGI(TAG, "inputs ready (mute=%d jack=%d)", s_muted, s_jack);
    return ESP_OK;
}
