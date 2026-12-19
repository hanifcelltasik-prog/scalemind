#pragma once

#include "esp_err.h"

#ifdef __cplusplus
extern "C" {
#endif

/**
 * Start the deterministic Core 1 (APP_CPU) metrology acquisition & DSP task.
 */
esp_err_t metrology_engine_start(void);

#ifdef __cplusplus
}
#endif
