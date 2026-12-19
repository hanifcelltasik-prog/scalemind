#pragma once

#include <stdbool.h>
#include <stdint.h>
#include "esp_err.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct {
    int32_t zero_offset;
    float scale_factor;        // raw counts per gram
    float temp_cal_ref;        // reference calibration temperature (C)
    float thermal_drift_coeff; // grams per deg C
    float creep_decay_coeff;   // grams
    float temp_offset_c;       // 1-point DS18B20 probe offset (C)
    uint32_t crc32;            // esp_rom_crc32_le over preceding fields
} cal_data_t;

esp_err_t nvs_storage_init(void);
void nvs_storage_defaults(cal_data_t *out);
esp_err_t nvs_storage_load_cal(cal_data_t *out, bool *used_defaults);
esp_err_t nvs_storage_save_cal(cal_data_t *cal);
esp_err_t nvs_storage_factory_reset(cal_data_t *out);

#ifdef __cplusplus
}
#endif
