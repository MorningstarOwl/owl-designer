idf_component_register(
    SRCS main.c hw.c audio.c usb.c leds.c ctrl.c
    INCLUDE_DIRS "." "usb"
    PRIV_REQUIRES esp_driver_i2c esp_driver_i2s esp_driver_gpio esp_driver_pcnt esp_timer usb esp_hw_support
)

# Our TinyUSB configuration and descriptors go into the TinyUSB library itself (as Espressif's usb_device_uac does),
# so its sources see tusb_config.h and the descriptor callbacks link without archive-order trouble.
idf_component_get_property(tusb_lib espressif__tinyusb COMPONENT_LIB)
target_include_directories(${tusb_lib} PUBLIC "${CMAKE_CURRENT_LIST_DIR}/usb")
target_sources(${tusb_lib} PRIVATE "${CMAKE_CURRENT_LIST_DIR}/usb/usb_descriptors.c")
target_link_libraries(${tusb_lib} PRIVATE idf::esp_hw_support)
