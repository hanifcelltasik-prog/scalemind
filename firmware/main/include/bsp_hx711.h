#pragma once

#include <stdbool.h>
#include <stdint.h>
#include "esp_err.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"

#ifdef __cplusplus
extern "C" {
#endif

/**
 * Initialize HX711 pins (GPIO 26 DOUT falling-edge ISR, GPIO 25 SCK)
 * and bind data-ready notification to the Core 1 metrology task.
 */
esp_err_t bsp_hx711_init(TaskHandle_t consumer_task);

/**
 * Read 24-bit signed sample (Channel A, Gain 128 = 25 clock pulses).
 * Uses a localized critical section (< 15 us) for deterministic SCK timing.
 */
bool bsp_hx711_read_raw(int32_t *out_raw);

#ifdef __cplusplus
}
#endif
