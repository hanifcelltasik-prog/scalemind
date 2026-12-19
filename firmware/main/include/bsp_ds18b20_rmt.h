#pragma once

#include "esp_err.h"

#ifdef __cplusplus
extern "C" {
#endif

/**
 * Start Core 0 (PRO_CPU) DS18B20 temperature polling task (2000 ms interval)
 * using ESP32 RMT peripheral on GPIO 16 without disabling interrupts.
 */
esp_err_t bsp_ds18b20_rmt_start(void);

#ifdef __cplusplus
}
#endif
