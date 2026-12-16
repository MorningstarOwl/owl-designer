// TinyUSB configuration for the Nyx Voice PE: one UAC2 function (speaker + microphone, async with feedback)
// and one CDC-ACM serial port for control. Injected into the espressif__tinyusb library by main/CMakeLists.txt.
#pragma once

#include "sdkconfig.h"

#ifdef __cplusplus
extern "C" {
#endif

#define CFG_TUSB_RHPORT0_MODE (OPT_MODE_DEVICE | OPT_MODE_FULL_SPEED)

#ifndef CFG_TUSB_MCU
#error CFG_TUSB_MCU must be defined
#endif
#ifndef CFG_TUSB_OS
#define CFG_TUSB_OS OPT_OS_FREERTOS
#endif
#ifndef ESP_PLATFORM
#define ESP_PLATFORM 1
#endif
#ifndef CFG_TUSB_DEBUG
#define CFG_TUSB_DEBUG 0
#endif
#define CFG_TUSB_OS_INC_PATH freertos/
#define CFG_TUD_ENABLED 1
#ifndef CFG_TUSB_MEM_SECTION
#define CFG_TUSB_MEM_SECTION
#endif
#ifndef CFG_TUSB_MEM_ALIGN
#define CFG_TUSB_MEM_ALIGN __attribute__((aligned(4)))
#endif
#define CFG_TUD_ENDPOINT0_SIZE 64

//------------- classes -------------//
#define CFG_TUD_AUDIO 1
#define CFG_TUD_CDC 1
#define CFG_TUD_MSC 0
#define CFG_TUD_HID 0
#define CFG_TUD_MIDI 0
#define CFG_TUD_VENDOR 0

#define CFG_TUD_CDC_RX_BUFSIZE 256
#define CFG_TUD_CDC_TX_BUFSIZE 2048
#define CFG_TUD_CDC_EP_BUFSIZE 64

//------------- audio -------------//
#define NYX_SAMPLE_RATE 48000
#define NYX_SPK_CHANNELS 2
#define NYX_MIC_CHANNELS 2
#define NYX_BYTES_PER_SAMPLE 2  // 16-bit: the S3's 1 KB USB FIFO RAM can't hold 32-bit stereo both ways
#define NYX_RESOLUTION 16
#define NYX_FRAME_SZ (NYX_BYTES_PER_SAMPLE * NYX_SPK_CHANNELS)
#define NYX_EP_SZ ((NYX_SAMPLE_RATE / 1000 + 1) * NYX_FRAME_SZ)  // one extra frame for rate corrections
#define NYX_SPK_FIFO_PACKETS 32  // 16 ms cushion: the host pauses up to ~15 ms now and then
#define NYX_MIC_FIFO_PACKETS 8

#define CFG_TUD_AUDIO_ENABLE_FEEDBACK_EP 1
#define CFG_TUD_AUDIO_EP_IN_FLOW_CONTROL 1

#define CFG_TUD_AUDIO_FUNC_1_DESC_LEN NYX_AUDIO_DESC_LEN
#define CFG_TUD_AUDIO_FUNC_1_N_AS_INT 2
#define CFG_TUD_AUDIO_FUNC_1_CTRL_BUF_SZ 64

#define CFG_TUD_AUDIO_FUNC_1_N_FORMATS 1
#define CFG_TUD_AUDIO_FUNC_1_MAX_SAMPLE_RATE NYX_SAMPLE_RATE
#define CFG_TUD_AUDIO_FUNC_1_N_CHANNELS_TX NYX_MIC_CHANNELS
#define CFG_TUD_AUDIO_FUNC_1_N_CHANNELS_RX NYX_SPK_CHANNELS
#define CFG_TUD_AUDIO_FUNC_1_FORMAT_1_N_BYTES_PER_SAMPLE_TX NYX_BYTES_PER_SAMPLE
#define CFG_TUD_AUDIO_FUNC_1_FORMAT_1_RESOLUTION_TX NYX_RESOLUTION
#define CFG_TUD_AUDIO_FUNC_1_FORMAT_1_N_BYTES_PER_SAMPLE_RX NYX_BYTES_PER_SAMPLE
#define CFG_TUD_AUDIO_FUNC_1_FORMAT_1_RESOLUTION_RX NYX_RESOLUTION

#define CFG_TUD_AUDIO_ENABLE_EP_IN 1
#define CFG_TUD_AUDIO_FUNC_1_FORMAT_1_EP_SZ_IN NYX_EP_SZ
#define CFG_TUD_AUDIO_FUNC_1_EP_IN_SZ_MAX NYX_EP_SZ
#define CFG_TUD_AUDIO_FUNC_1_EP_IN_SW_BUF_SZ (NYX_EP_SZ * NYX_MIC_FIFO_PACKETS)

#define CFG_TUD_AUDIO_ENABLE_EP_OUT 1
#define CFG_TUD_AUDIO_FUNC_1_FORMAT_1_EP_SZ_OUT NYX_EP_SZ
#define CFG_TUD_AUDIO_FUNC_1_EP_OUT_SZ_MAX NYX_EP_SZ
#define CFG_TUD_AUDIO_FUNC_1_EP_OUT_SW_BUF_SZ (NYX_EP_SZ * NYX_SPK_FIFO_PACKETS)

// Descriptor sizes (see usb_descriptors.c)
#define NYX_SPK_FU_LEN (6 + (NYX_SPK_CHANNELS + 1) * 4)
#define NYX_AC_TOTAL_LEN                                                                                      \
    (TUD_AUDIO_DESC_CLK_SRC_LEN + TUD_AUDIO_DESC_INPUT_TERM_LEN + NYX_SPK_FU_LEN + TUD_AUDIO_DESC_OUTPUT_TERM_LEN + \
     TUD_AUDIO_DESC_INPUT_TERM_LEN + TUD_AUDIO_DESC_OUTPUT_TERM_LEN)
#define NYX_AS_ALT_LEN                                                                                        \
    (TUD_AUDIO_DESC_STD_AS_INT_LEN + TUD_AUDIO_DESC_CS_AS_INT_LEN + TUD_AUDIO_DESC_TYPE_I_FORMAT_LEN +           \
     TUD_AUDIO_DESC_STD_AS_ISO_EP_LEN + TUD_AUDIO_DESC_CS_AS_ISO_EP_LEN)
#define NYX_AUDIO_DESC_LEN                                                                                    \
    (TUD_AUDIO_DESC_IAD_LEN + TUD_AUDIO_DESC_STD_AC_LEN + TUD_AUDIO_DESC_CS_AC_LEN + NYX_AC_TOTAL_LEN +          \
     TUD_AUDIO_DESC_STD_AS_INT_LEN + NYX_AS_ALT_LEN + TUD_AUDIO_DESC_STD_AS_ISO_FB_EP_LEN + /* speaker */       \
     TUD_AUDIO_DESC_STD_AS_INT_LEN + NYX_AS_ALT_LEN /* microphone */)

// Interfaces and entities
enum {
    ITF_AUDIO_CONTROL = 0,
    ITF_AUDIO_SPK,
    ITF_AUDIO_MIC,
    ITF_CDC_COMM,
    ITF_CDC_DATA,
    ITF_TOTAL
};
#define UAC2_CLOCK 0x04
#define UAC2_SPK_IT 0x01
#define UAC2_SPK_FU 0x02
#define UAC2_SPK_OT 0x03
#define UAC2_MIC_IT 0x11
#define UAC2_MIC_OT 0x13

#ifdef __cplusplus
}
#endif
