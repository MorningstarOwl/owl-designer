#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include "esp_err.h"

// hw.c: I2C bus, XMOS reset/config, AIC3204 DAC
esp_err_t hw_i2c_init(void);
esp_err_t xmos_start(void);                       // reset, wait for boot, read version, set pipeline stages
const char *xmos_version(void);                   // "1.3.1" or "?"
esp_err_t xmos_set_stages(uint8_t ch0, uint8_t ch1);  // 0 none, 1 AEC, 2 IC, 3 NS, 4 AGC
esp_err_t dac_init(void);                         // AIC3204 setup + power-up (blocks ~2.5 s)
esp_err_t dac_set_volume_db2(int db2);            // half-dB steps, -127 (-63.5 dB) .. +48 (+24 dB)
esp_err_t dac_set_mute(bool mute);
void amp_enable(bool on);

// audio.c: I2S both ways, USB audio glue
esp_err_t audio_start(void);
void audio_spk_level(float *out);                 // recent speaker peak, 0..1 (for the LED ring)
uint32_t audio_stat(int which);                   // counters for `stats`
void audio_stats_line(char *buf, size_t n);        // the `stats` reply (resets min/max)

// usb.c
esp_err_t usb_start(void);
bool usb_spk_streaming(void);
bool usb_mic_streaming(void);
void usb_cdc_write(const char *s);                // thread-safe, line oriented, dropped when no one listens
bool usb_cdc_connected(void);
void usb_detach(void);                            // drop off the bus (before a reboot into download mode)

// leds.c
esp_err_t leds_start(void);
void leds_mode(const char *mode);                 // off idle listen think speak error boot
void leds_volume(int pct);                        // show a volume arc for a moment
void leds_rgb(uint8_t r, uint8_t g, uint8_t b);   // base colour for listen/speak/error/boot
void leds_accent(uint8_t r, uint8_t g, uint8_t b); // colour for think and the volume arc (defaults to the base)
void leds_dump(void);                             // report the 12 pixels currently being driven, as "# px ..."
void ctrl_send_line(const char *line);            // one line out of the control port (used by the LED task)
void leds_brightness(int pct);
void leds_set_muted(bool muted);

// ctrl.c: inputs and the serial protocol
esp_err_t ctrl_start(void);
void ctrl_handle_line(char *line);
bool ctrl_mic_muted(void);
void ctrl_log(const char *fmt, ...) __attribute__((format(printf, 1, 2)));
