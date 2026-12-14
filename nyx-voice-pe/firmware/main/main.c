// Nyx Voice PE: turns a Home Assistant Voice PE into a USB accessory for parliament's Nyx.
//   USB audio (UAC2, 48 kHz 16-bit): speaker out + the XMOS-processed microphone in
//   USB serial (CDC): dial, button, mute switch and jack events out; LED ring modes in
// No Wi-Fi, no Home Assistant. The XMOS keeps its stock firmware.
#include "board.h"
#include "esp_log.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "hw.h"

static const char *TAG = "nyx";

void app_main(void)
{
    ESP_LOGI(TAG, "Nyx Voice PE %s", NYX_FW_VERSION);
    amp_enable(false);
    ESP_ERROR_CHECK(leds_start());     // boot comet while the rest comes up
    ESP_ERROR_CHECK(usb_start());      // enumerate early; streams start silent until the codec is up
    ESP_ERROR_CHECK(ctrl_start());
    ESP_ERROR_CHECK(hw_i2c_init());
    if (xmos_start() != ESP_OK) {      // also starts the I2S clocks both buses depend on
        ESP_LOGE(TAG, "XMOS not responding: no audio");
        leds_mode("error");
        return;
    }
    ESP_ERROR_CHECK(audio_start());
    if (dac_init() != ESP_OK) {
        ESP_LOGE(TAG, "DAC init failed");
        leds_mode("error");
        return;
    }
    amp_enable(true);
    ESP_LOGI(TAG, "ready: XMOS %s", xmos_version());
}
