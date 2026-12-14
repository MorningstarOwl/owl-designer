// I2C peripherals: the XMOS XU316 (stock voice-kit-xmos-firmware 1.3.1, left as it is) and the TI AIC3204 DAC.
// Register sequences follow ESPHome's voice_kit (NabuCasa/home-assistant-voice-pe) and aic3204 components.
#include <stdio.h>
#include <string.h>

#include "board.h"
#include "driver/gpio.h"
#include "driver/i2c_master.h"
#include "esp_check.h"
#include "esp_log.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "hw.h"

static const char *TAG = "hw";

static i2c_master_bus_handle_t s_bus;
static i2c_master_dev_handle_t s_xmos, s_dac;
static char s_xmos_ver[16] = "?";

esp_err_t hw_i2c_init(void)
{
    i2c_master_bus_config_t bus = {
        .i2c_port = I2C_NUM_0,
        .sda_io_num = PIN_I2C_SDA,
        .scl_io_num = PIN_I2C_SCL,
        .clk_source = I2C_CLK_SRC_DEFAULT,
        .glitch_ignore_cnt = 7,
        .flags.enable_internal_pullup = true,
    };
    ESP_RETURN_ON_ERROR(i2c_new_master_bus(&bus, &s_bus), TAG, "i2c bus");
    i2c_device_config_t x = {.dev_addr_length = I2C_ADDR_BIT_LEN_7, .device_address = XMOS_I2C_ADDR,
                             .scl_speed_hz = I2C_FREQ_HZ};
    ESP_RETURN_ON_ERROR(i2c_master_bus_add_device(s_bus, &x, &s_xmos), TAG, "xmos dev");
    i2c_device_config_t d = {.dev_addr_length = I2C_ADDR_BIT_LEN_7, .device_address = DAC_I2C_ADDR,
                             .scl_speed_hz = I2C_FREQ_HZ};
    ESP_RETURN_ON_ERROR(i2c_master_bus_add_device(s_bus, &d, &s_dac), TAG, "dac dev");
    return ESP_OK;
}

// ---------------------------------------------------------------- XMOS

#define XMOS_RESID_DFU 240
#define XMOS_RESID_CONF 241
#define XMOS_DFU_GETVERSION 88
#define XMOS_READ_BIT 0x80
#define XMOS_CONF_CH0_STAGE 0x30
#define XMOS_CONF_CH1_STAGE 0x40

static esp_err_t xmos_read_version(void)
{
    uint8_t req[] = {XMOS_RESID_DFU, XMOS_DFU_GETVERSION | XMOS_READ_BIT, 4};
    uint8_t resp[4] = {0};
    ESP_RETURN_ON_ERROR(i2c_master_transmit(s_xmos, req, sizeof(req), 100), TAG, "xmos version req");
    ESP_RETURN_ON_ERROR(i2c_master_receive(s_xmos, resp, sizeof(resp), 100), TAG, "xmos version read");
    if (resp[0] != 0) {
        return ESP_ERR_INVALID_RESPONSE;
    }
    snprintf(s_xmos_ver, sizeof(s_xmos_ver), "%u.%u.%u", resp[1], resp[2], resp[3]);
    return ESP_OK;
}

esp_err_t xmos_set_stages(uint8_t ch0, uint8_t ch1)
{
    uint8_t a[] = {XMOS_RESID_CONF, XMOS_CONF_CH0_STAGE, 1, ch0};
    ESP_RETURN_ON_ERROR(i2c_master_transmit(s_xmos, a, sizeof(a), 100), TAG, "ch0 stage");
    uint8_t b[] = {XMOS_RESID_CONF, XMOS_CONF_CH1_STAGE, 1, ch1};
    ESP_RETURN_ON_ERROR(i2c_master_transmit(s_xmos, b, sizeof(b), 100), TAG, "ch1 stage");
    return ESP_OK;
}

esp_err_t xmos_start(void)
{
    gpio_config_t io = {.pin_bit_mask = 1ULL << PIN_XMOS_RESET, .mode = GPIO_MODE_OUTPUT};
    gpio_config(&io);
    gpio_set_level(PIN_XMOS_RESET, 1);
    vTaskDelay(pdMS_TO_TICKS(2));
    gpio_set_level(PIN_XMOS_RESET, 0);
    vTaskDelay(pdMS_TO_TICKS(3000));  // as ESPHome's voice_kit: let it boot from its own flash
    esp_err_t err = ESP_FAIL;
    for (int i = 0; i < 10 && err != ESP_OK; i++) {
        err = xmos_read_version();
        if (err != ESP_OK) {
            vTaskDelay(pdMS_TO_TICKS(300));
        }
    }
    ESP_RETURN_ON_ERROR(err, TAG, "XMOS did not answer");
    ESP_LOGI(TAG, "XMOS firmware %s", s_xmos_ver);
    return xmos_set_stages(4 /* AGC */, 3 /* NS */);  // the stock defaults
}

const char *xmos_version(void) { return s_xmos_ver; }

// ---------------------------------------------------------------- AIC3204

static esp_err_t dac_w(uint8_t reg, uint8_t val)
{
    uint8_t b[2] = {reg, val};
    return i2c_master_transmit(s_dac, b, 2, 100);
}

static const uint8_t DAC_INIT[][2] = {
    {0x00, 0x00},  // page 0
    {0x01, 0x01},  // software reset
    {0x0B, 0x82},  // NDAC = 2, powered
    {0x0C, 0x82},  // MDAC = 2, powered
    {0x0E, 0x80},  // DOSR = 128
    {0x1B, 0x30},  // I2S, 32-bit
    {0x38, 0x02},  // SCLK/MFP3 = secondary audio data in
    {0x1F, 0x01},  // audio interface 4
    {0x20, 0x01},  // audio interface 5
    {0x3C, 0x01},  // DAC processing block PRB_P1
    {0x00, 0x01},  // page 1
    {0x02, 0x09},  // internal AVDD LDO on
    {0x01, 0x08},  // crude AVdd off
    {0x02, 0x01},  // master analog power
    {0x0A, 0x40},  // common mode 0.75 V
    {0x03, 0x00},  // PTM_P3/4, class AB (left)
    {0x04, 0x00},  // (right)
    {0x7B, 0x01},  // REF charge 40 ms
    {0x14, 0x25},  // HP soft stepping
    {0x0C, 0x08},  // left DAC -> HPL
    {0x0D, 0x08},  // right DAC -> HPR
    {0x0E, 0x08},  // left DAC -> LOL
    {0x0F, 0x08},  // right DAC -> LOR
    {0x10, 0x3e},  // HPL -2 dB, unmuted
    {0x11, 0x3e},  // HPR -2 dB
    {0x12, 0x00},  // LOL 0 dB
    {0x13, 0x00},  // LOR 0 dB
    {0x09, 0x3C},  // power HPL, HPR, LOL, LOR
};

static int s_dac_vol = -20;  // half-dB steps (-10 dB) until the host sets it
static bool s_dac_mute = false;
static bool s_dac_up = false;

esp_err_t dac_set_volume_db2(int db2)
{
    if (db2 < -127) db2 = -127;
    if (db2 > 48) db2 = 48;
    s_dac_vol = db2;
    if (!s_dac_up) return ESP_OK;
    ESP_RETURN_ON_ERROR(dac_w(0x00, 0x00), TAG, "page");
    ESP_RETURN_ON_ERROR(dac_w(0x41, (uint8_t)(int8_t)db2), TAG, "vol L");
    return dac_w(0x42, (uint8_t)(int8_t)db2);
}

esp_err_t dac_set_mute(bool mute)
{
    s_dac_mute = mute;
    if (!s_dac_up) return ESP_OK;
    ESP_RETURN_ON_ERROR(dac_w(0x00, 0x00), TAG, "page");
    return dac_w(0x40, mute ? 0x0c : 0x00);
}

esp_err_t dac_init(void)
{
    for (size_t i = 0; i < sizeof(DAC_INIT) / sizeof(DAC_INIT[0]); i++) {
        ESP_RETURN_ON_ERROR(dac_w(DAC_INIT[i][0], DAC_INIT[i][1]), TAG, "dac init step %u", (unsigned)i);
        if (i == 1) vTaskDelay(pdMS_TO_TICKS(2));  // after the soft reset
    }
    vTaskDelay(pdMS_TO_TICKS(2500));  // soft stepping before power-up
    ESP_RETURN_ON_ERROR(dac_w(0x00, 0x00), TAG, "page");
    ESP_RETURN_ON_ERROR(dac_w(0x3F, 0xd4), TAG, "dac power up");  // L->L, R->R, soft step
    s_dac_up = true;
    ESP_RETURN_ON_ERROR(dac_set_volume_db2(s_dac_vol), TAG, "vol");
    return dac_set_mute(s_dac_mute);
}

void amp_enable(bool on)
{
    static bool configured;
    if (!configured) {
        gpio_config_t io = {.pin_bit_mask = 1ULL << PIN_AMP_EN, .mode = GPIO_MODE_OUTPUT};
        gpio_config(&io);
        configured = true;
    }
    gpio_set_level(PIN_AMP_EN, on);
}
