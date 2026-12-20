// LED ring: 12 WS2812 on GPIO21 (power switch on GPIO45). Animations run here at 50 fps; the host only picks a
// mode. Logical LED 0 is at 12 o'clock and the ring runs clockwise (physical 7..11 then 0..6, as the stock
// firmware's "partition" light).
#include <math.h>
#include <stdio.h>
#include <string.h>

#include "board.h"
#include "driver/gpio.h"
#include "esp_check.h"
#include "esp_log.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "hw.h"
#include "led_strip.h"

static const char *TAG = "leds";

typedef enum { M_OFF, M_IDLE, M_LISTEN, M_THINK, M_SPEAK, M_ERROR, M_BOOT } mode_t_;

static led_strip_handle_t s_strip;
static volatile mode_t_ s_mode = M_BOOT;
static volatile int64_t s_mode_since;
static volatile int s_vol_pct = -1;
static volatile int64_t s_vol_until;
static volatile uint8_t s_r = 140, s_g = 60, s_b = 255;  // Nyx violet
// Thinking and the volume arc use their own colour so the two states a person is most likely to be staring at can be
// told apart from listening/speaking at a glance. Defaults to the base colour, so an old host is unaffected.
static volatile uint8_t s_ar = 140, s_ag = 60, s_ab = 255;
static volatile float s_bri = 0.6f;
static volatile bool s_muted;
static volatile bool s_dump;   // one-shot: report the frame we are driving

static int phys(int logical) { return (logical + 7) % LED_COUNT; }

void leds_rgb(uint8_t r, uint8_t g, uint8_t b)
{
    s_r = r;
    s_g = g;
    s_b = b;
}

void leds_accent(uint8_t r, uint8_t g, uint8_t b)
{
    s_ar = r;
    s_ag = g;
    s_ab = b;
}

void leds_dump(void)
{
    s_dump = true;
}

void leds_brightness(int pct)
{
    if (pct < 0) pct = 0;
    if (pct > 100) pct = 100;
    s_bri = pct / 100.0f;
}

void leds_set_muted(bool muted) { s_muted = muted; }

void leds_volume(int pct)
{
    if (pct < 0) pct = 0;
    if (pct > 100) pct = 100;
    s_vol_pct = pct;
    s_vol_until = esp_timer_get_time() + 1500000;
}

void leds_mode(const char *m)
{
    mode_t_ v;
    if (!strcmp(m, "off")) v = M_OFF;
    else if (!strcmp(m, "idle")) v = M_IDLE;
    else if (!strcmp(m, "listen")) v = M_LISTEN;
    else if (!strcmp(m, "think")) v = M_THINK;
    else if (!strcmp(m, "speak")) v = M_SPEAK;
    else if (!strcmp(m, "error")) v = M_ERROR;
    else if (!strcmp(m, "boot")) v = M_BOOT;
    else return;
    if (v != s_mode) {
        s_mode = v;
        s_mode_since = esp_timer_get_time();
    }
}

static void put(float px[LED_COUNT][3], int i, float r, float g, float b)
{
    px[i][0] = r;
    px[i][1] = g;
    px[i][2] = b;
}

static void render(float px[LED_COUNT][3], float t)
{
    float R = s_r / 255.0f, G = s_g / 255.0f, B = s_b / 255.0f;
    float AR = s_ar / 255.0f, AG = s_ag / 255.0f, AB = s_ab / 255.0f;
    float age = (esp_timer_get_time() - s_mode_since) / 1e6f;
    memset(px, 0, sizeof(float) * LED_COUNT * 3);
    switch (s_mode) {
    case M_OFF:
    case M_IDLE:
        break;
    case M_BOOT: {  // one slow lap of a dim comet, then off
        float head = fmodf(age * 6.0f, LED_COUNT);
        for (int i = 0; i < LED_COUNT; i++) {
            float d = fmodf(head - i + LED_COUNT, LED_COUNT);
            float a = d < 4 ? (1 - d / 4) * 0.4f : 0;
            put(px, i, R * a, G * a, B * a);
        }
        if (age > 2.0f) s_mode = M_IDLE;
        break;
    }
    case M_LISTEN: {  // fade in to a full ring
        float a = age < 0.25f ? age / 0.25f : 1.0f;
        for (int i = 0; i < LED_COUNT; i++) put(px, i, R * a, G * a, B * a);
        break;
    }
    case M_THINK: {  // two comets chasing
        float head = fmodf(t * 14.0f, LED_COUNT);
        for (int i = 0; i < LED_COUNT; i++) {
            float d1 = fmodf(head - i + LED_COUNT, LED_COUNT);
            float d2 = fmodf(head + LED_COUNT / 2 - i + LED_COUNT, LED_COUNT);
            float d = d1 < d2 ? d1 : d2;
            float a = d < 3 ? (1 - d / 3) : 0.05f;
            put(px, i, AR * a, AG * a, AB * a);
        }
        break;
    }
    case M_SPEAK: {  // the ring breathes with her voice
        float lvl;
        audio_spk_level(&lvl);
        float a = 0.15f + 0.85f * fminf(1.0f, sqrtf(lvl) * 1.4f);
        if (lvl < 0.003f)  // her voice plays on another speaker: breathe instead
            a = 0.3f + 0.5f * (0.5f + 0.5f * sinf(t * 2.0f * (float)M_PI * 1.2f));
        for (int i = 0; i < LED_COUNT; i++) put(px, i, R * a, G * a, B * a);
        break;
    }
    case M_ERROR: {
        float a = fmodf(t, 1.0f) < 0.5f ? 0.8f : 0.0f;
        for (int i = 0; i < LED_COUNT; i++) put(px, i, a, 0, 0);
        break;
    }
    }
    if (s_vol_pct >= 0 && esp_timer_get_time() < s_vol_until) {  // volume arc from 12 o'clock, clockwise
        float lit = s_vol_pct / 100.0f * LED_COUNT;
        for (int i = 0; i < LED_COUNT; i++) {
            float a = fminf(1.0f, fmaxf(0.0f, lit - i));
            put(px, i, AR * a + 0.04f, AG * a + 0.04f, AB * a + 0.04f);
        }
        if (s_vol_pct == 0) put(px, 0, 1, 0, 0);
    }
    if (s_muted) {  // two red LEDs at the bottom, over everything
        put(px, 5, 0.9f, 0, 0);
        put(px, 7, 0.9f, 0, 0);
    }
}

static void led_task(void *arg)
{
    float px[LED_COUNT][3];
    bool powered = true;
    while (1) {
        float t = esp_timer_get_time() / 1e6f;
        render(px, t);
        bool any = false;
        uint8_t frame[LED_COUNT][3];
        // Gamma 2.2 for the eye, then brightness as duty cycle. Dimming *after* the gamma is what keeps a dim ring
        // visible: multiplying before it rounded every channel at night brightness down to 0, which also cut the LED
        // power rail and left the ring looking dead. 0.55 gives bri 60 the same 84/255 duty the old pipeline drew,
        // so daytime looks unchanged while night (bri 8) now glows ~11/255 instead of nothing.
        float duty = s_bri * 0.55f;
        for (int i = 0; i < LED_COUNT; i++) {
            for (int k = 0; k < 3; k++) {
                float v = powf(fminf(1.0f, fmaxf(0.0f, px[i][k])), 2.2f) * 255.0f * duty;
                frame[i][k] = (uint8_t)(v + 0.5f);
                any |= frame[i][k] != 0;
            }
            led_strip_set_pixel(s_strip, phys(i), frame[i][0], frame[i][1], frame[i][2]);
        }
        if (s_dump) {  // prove what the strip is actually being driven with, without needing eyes on the ring
            s_dump = false;
            char line[128];
            int n = snprintf(line, sizeof line, "# px bri=%d mode=%d", (int)(s_bri * 100), (int)s_mode);
            for (int i = 0; i < LED_COUNT && n < (int)sizeof line - 8; i++)
                n += snprintf(line + n, sizeof line - n, " %02x%02x%02x", frame[i][0], frame[i][1], frame[i][2]);
            ctrl_send_line(line);
        }
        if (any && !powered) {
            gpio_set_level(PIN_LED_POWER, 1);
            powered = true;
            vTaskDelay(pdMS_TO_TICKS(2));
        }
        led_strip_refresh(s_strip);
        if (!any && powered) {
            gpio_set_level(PIN_LED_POWER, 0);  // dark ring: cut the LEDs' idle current
            powered = false;
        }
        vTaskDelay(pdMS_TO_TICKS(20));
    }
}

esp_err_t leds_start(void)
{
    gpio_config_t io = {.pin_bit_mask = 1ULL << PIN_LED_POWER, .mode = GPIO_MODE_OUTPUT};
    gpio_config(&io);
    gpio_set_level(PIN_LED_POWER, 1);
    led_strip_config_t cfg = {
        .strip_gpio_num = PIN_LED_DATA,
        .max_leds = LED_COUNT,
        .led_model = LED_MODEL_WS2812,
        .color_component_format = LED_STRIP_COLOR_COMPONENT_FMT_GRB,
    };
    led_strip_rmt_config_t rmt = {.resolution_hz = 10 * 1000 * 1000, .mem_block_symbols = 64};
    ESP_RETURN_ON_ERROR(led_strip_new_rmt_device(&cfg, &rmt, &s_strip), TAG, "strip");
    s_mode_since = esp_timer_get_time();
    xTaskCreatePinnedToCore(led_task, "leds", 3072, NULL, 3, NULL, 0);
    return ESP_OK;
}
