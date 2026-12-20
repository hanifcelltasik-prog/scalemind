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
 * Sets *out_saturated true if ADC hits full-scale rail (0x7FFFFF / 0x800000).
 */
bool bsp_hx711_read_raw(int32_t *out_raw, bool *out_saturated);

/**
 * Pulse SCK HIGH for > 60 us (80 us) then LOW to reset HX711 out of a wedged state.
 */
void bsp_hx711_reset_pulse(void);

#ifdef __cplusplus
}
#endif
