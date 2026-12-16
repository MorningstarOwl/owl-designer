// USB descriptors for the Nyx Voice PE. Adapted from TinyUSB's uac2_headset example (MIT, Jerzy Kasenberg) and
// Espressif's usb_device_uac component (Apache-2.0). Compiled into the TinyUSB library (see main/CMakeLists.txt).
#include <string.h>

#include "esp_mac.h"
#include "tusb.h"

#define USB_VID 0x303A
#define USB_PID 0x80A7  // local use only

static const tusb_desc_device_t desc_device = {
    .bLength = sizeof(tusb_desc_device_t),
    .bDescriptorType = TUSB_DESC_DEVICE,
    .bcdUSB = 0x0200,
    .bDeviceClass = TUSB_CLASS_MISC,  // IADs
    .bDeviceSubClass = MISC_SUBCLASS_COMMON,
    .bDeviceProtocol = MISC_PROTOCOL_IAD,
    .bMaxPacketSize0 = CFG_TUD_ENDPOINT0_SIZE,
    .idVendor = USB_VID,
    .idProduct = USB_PID,
    .bcdDevice = 0x0010,
    .iManufacturer = 1,
    .iProduct = 2,
    .iSerialNumber = 3,
    .bNumConfigurations = 1,
};

uint8_t const *tud_descriptor_device_cb(void) { return (uint8_t const *)&desc_device; }

#define EP_AUDIO_OUT 0x01
#define EP_AUDIO_FB 0x81
#define EP_AUDIO_IN 0x82
#define EP_CDC_NOTIF 0x83
#define EP_CDC_OUT 0x04
#define EP_CDC_IN 0x84

#define FU_CTRL U32_TO_U8S_LE(AUDIO_CTRL_RW << AUDIO_FEATURE_UNIT_CTRL_MUTE_POS | AUDIO_CTRL_RW << AUDIO_FEATURE_UNIT_CTRL_VOLUME_POS)

#define CONFIG_TOTAL_LEN (TUD_CONFIG_DESC_LEN + NYX_AUDIO_DESC_LEN + TUD_CDC_DESC_LEN)

static const uint8_t desc_configuration[] = {
    TUD_CONFIG_DESCRIPTOR(1, ITF_TOTAL, 0, CONFIG_TOTAL_LEN, 0x00, 500),

    // ---- Audio function: interfaces 0 (control), 1 (speaker), 2 (microphone)
    TUD_AUDIO_DESC_IAD(ITF_AUDIO_CONTROL, 3, 0),
    TUD_AUDIO_DESC_STD_AC(ITF_AUDIO_CONTROL, 0, 4),
    TUD_AUDIO_DESC_CS_AC(0x0200, AUDIO_FUNC_HEADSET, NYX_AC_TOTAL_LEN, AUDIO_CS_AS_INTERFACE_CTRL_LATENCY_POS),
    TUD_AUDIO_DESC_CLK_SRC(UAC2_CLOCK, 3 /* internal programmable */, 7 /* freq rw, valid r */, 0, 0),
    // speaker: USB streaming -> feature unit (volume, mute) -> speaker
    TUD_AUDIO_DESC_INPUT_TERM(UAC2_SPK_IT, AUDIO_TERM_TYPE_USB_STREAMING, 0, UAC2_CLOCK, NYX_SPK_CHANNELS,
                              AUDIO_CHANNEL_CONFIG_FRONT_LEFT | AUDIO_CHANNEL_CONFIG_FRONT_RIGHT, 0, 0, 0),
    NYX_SPK_FU_LEN, TUSB_DESC_CS_INTERFACE, AUDIO_CS_AC_INTERFACE_FEATURE_UNIT, UAC2_SPK_FU, UAC2_SPK_IT,
    FU_CTRL, FU_CTRL, FU_CTRL, 0,
    TUD_AUDIO_DESC_OUTPUT_TERM(UAC2_SPK_OT, AUDIO_TERM_TYPE_OUT_GENERIC_SPEAKER, 0, UAC2_SPK_FU, UAC2_CLOCK, 0, 0),
    // microphone: mic -> USB streaming
    TUD_AUDIO_DESC_INPUT_TERM(UAC2_MIC_IT, AUDIO_TERM_TYPE_IN_GENERIC_MIC, 0, UAC2_CLOCK, NYX_MIC_CHANNELS,
                              AUDIO_CHANNEL_CONFIG_NON_PREDEFINED, 0, 0, 0),
    TUD_AUDIO_DESC_OUTPUT_TERM(UAC2_MIC_OT, AUDIO_TERM_TYPE_USB_STREAMING, 0, UAC2_MIC_IT, UAC2_CLOCK, 0, 0),

    // speaker streaming interface
    TUD_AUDIO_DESC_STD_AS_INT(ITF_AUDIO_SPK, 0, 0, 5),
    TUD_AUDIO_DESC_STD_AS_INT(ITF_AUDIO_SPK, 1, 2, 5),
    TUD_AUDIO_DESC_CS_AS_INT(UAC2_SPK_IT, AUDIO_CTRL_NONE, AUDIO_FORMAT_TYPE_I, AUDIO_DATA_FORMAT_TYPE_I_PCM,
                             NYX_SPK_CHANNELS, AUDIO_CHANNEL_CONFIG_FRONT_LEFT | AUDIO_CHANNEL_CONFIG_FRONT_RIGHT, 0),
    TUD_AUDIO_DESC_TYPE_I_FORMAT(NYX_BYTES_PER_SAMPLE, NYX_RESOLUTION),
    TUD_AUDIO_DESC_STD_AS_ISO_EP(EP_AUDIO_OUT, (TUSB_XFER_ISOCHRONOUS | TUSB_ISO_EP_ATT_ASYNCHRONOUS | TUSB_ISO_EP_ATT_DATA),
                                 NYX_EP_SZ, 1),
    TUD_AUDIO_DESC_CS_AS_ISO_EP(AUDIO_CS_AS_ISO_DATA_EP_ATT_NON_MAX_PACKETS_OK, AUDIO_CTRL_NONE,
                                AUDIO_CS_AS_ISO_DATA_EP_LOCK_DELAY_UNIT_MILLISEC, 1),
    TUD_AUDIO_DESC_STD_AS_ISO_FB_EP(EP_AUDIO_FB, 4, 1),

    // microphone streaming interface
    TUD_AUDIO_DESC_STD_AS_INT(ITF_AUDIO_MIC, 0, 0, 6),
    TUD_AUDIO_DESC_STD_AS_INT(ITF_AUDIO_MIC, 1, 1, 6),
    TUD_AUDIO_DESC_CS_AS_INT(UAC2_MIC_OT, AUDIO_CTRL_NONE, AUDIO_FORMAT_TYPE_I, AUDIO_DATA_FORMAT_TYPE_I_PCM,
                             NYX_MIC_CHANNELS, AUDIO_CHANNEL_CONFIG_NON_PREDEFINED, 0),
    TUD_AUDIO_DESC_TYPE_I_FORMAT(NYX_BYTES_PER_SAMPLE, NYX_RESOLUTION),
    TUD_AUDIO_DESC_STD_AS_ISO_EP(EP_AUDIO_IN, (TUSB_XFER_ISOCHRONOUS | TUSB_ISO_EP_ATT_ASYNCHRONOUS | TUSB_ISO_EP_ATT_DATA),
                                 NYX_EP_SZ, 1),
    TUD_AUDIO_DESC_CS_AS_ISO_EP(AUDIO_CS_AS_ISO_DATA_EP_ATT_NON_MAX_PACKETS_OK, AUDIO_CTRL_NONE,
                                AUDIO_CS_AS_ISO_DATA_EP_LOCK_DELAY_UNIT_UNDEFINED, 0),

    // ---- CDC-ACM: interfaces 3, 4
    TUD_CDC_DESCRIPTOR(ITF_CDC_COMM, 7, EP_CDC_NOTIF, 8, EP_CDC_OUT, EP_CDC_IN, CFG_TUD_CDC_EP_BUFSIZE),
};

_Static_assert(sizeof(desc_configuration) == CONFIG_TOTAL_LEN, "configuration descriptor length");

uint8_t const *tud_descriptor_configuration_cb(uint8_t index)
{
    (void)index;
    return desc_configuration;
}

static char s_serial[13];
static const char *const string_desc[] = {
    (const char[]){0x09, 0x04},  // English
    "owl-designer",
    "Nyx Voice PE",
    s_serial,
    "Nyx Voice PE audio",
    "Nyx speaker",
    "Nyx microphone",
    "Nyx Voice PE control",
};

static uint16_t s_desc_str[33];

uint16_t const *tud_descriptor_string_cb(uint8_t index, uint16_t langid)
{
    (void)langid;
    uint8_t n;
    if (index == 0) {
        memcpy(&s_desc_str[1], string_desc[0], 2);
        n = 1;
    } else {
        if (index >= sizeof(string_desc) / sizeof(string_desc[0])) {
            return NULL;
        }
        if (index == 3 && !s_serial[0]) {
            uint8_t mac[6] = {0};
            esp_read_mac(mac, ESP_MAC_WIFI_STA);
            for (int i = 0; i < 6; i++) {
                static const char hex[] = "0123456789ABCDEF";
                s_serial[2 * i] = hex[mac[i] >> 4];
                s_serial[2 * i + 1] = hex[mac[i] & 15];
            }
        }
        const char *s = string_desc[index];
        n = (uint8_t)strlen(s);
        if (n > 32) n = 32;
        for (uint8_t i = 0; i < n; i++) s_desc_str[1 + i] = s[i];
    }
    s_desc_str[0] = (uint16_t)((TUSB_DESC_STRING << 8) | (2 * n + 2));
    return s_desc_str;
}
