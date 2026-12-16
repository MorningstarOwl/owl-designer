// Home Assistant Voice PE pin map (from esphome/home-assistant-voice-pe home-assistant-voice.yaml and the
// NabuCasa/home-assistant-voice-pe KiCad schematic). The XMOS XU316 is the I2S clock master on both buses.
#pragma once

#define NYX_FW_VERSION "0.1.0"

// Shared I2C: XMOS control (0x42) and the AIC3204 DAC (0x18)
#define PIN_I2C_SDA 5
#define PIN_I2C_SCL 6
#define I2C_FREQ_HZ 400000
#define XMOS_I2C_ADDR 0x42
#define DAC_I2C_ADDR 0x18

#define PIN_XMOS_RESET 4  // active high

// Speaker bus: ESP -> AIC3204 (the XMOS taps the same data as its AEC reference). 48 kHz, 32-bit, stereo.
#define PIN_SPK_LRCLK 7
#define PIN_SPK_BCLK 8
#define PIN_SPK_DOUT 10
#define SPK_RATE 48000

// Mic bus: XMOS -> ESP. 16 kHz, 32-bit, stereo. ch0 = AGC output (for speech), ch1 = NS output.
#define PIN_MIC_LRCLK 14
#define PIN_MIC_BCLK 13
#define PIN_MIC_DIN 15
#define MIC_RATE 16000

#define PIN_AMP_EN 47  // internal speaker amplifier

#define PIN_LED_DATA 21  // 12 x WS2812 (GRB)
#define PIN_LED_POWER 45
#define LED_COUNT 12

#define PIN_DIAL_A 16
#define PIN_DIAL_B 18
#define PIN_BUTTON 0    // center button, low when pressed
#define PIN_MUTE_SW 3   // side switch, high when muted
#define PIN_JACK 17     // high when a 3.5 mm plug is in
