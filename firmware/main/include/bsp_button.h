#pragma once

#include "esp_err.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef enum {
    BTN_EVT_NONE   = 0,
    BTN_EVT_SHORT  = 1, // Single short press -> PTT (handled by APK)
    BTN_EVT_DOUBLE = 2, // Double press -> Local TARE + APK notification
    BTN_EVT_LONG   = 3, // Long press (1.5-4.0 s) -> APK LONG event (+ re-advertise if disconnected)
} btn_event_t;

/**
 * Start Core 0 (PRO_CPU) debounced physical button task on GPIO 27.
 * Assumes external pull-up resistor to VCC (Active-LOW to GND).
 */
esp_err_t bsp_button_start(void);

#ifdef __cplusplus
}
#endif
