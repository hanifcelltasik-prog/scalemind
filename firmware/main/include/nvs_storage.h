#pragma once

#include <stdbool.h>
#include <stdint.h>
#include "esp_err.h"

#ifdef __cplusplus
extern "C" {
#endif

#define CAL_FLAG_ZERO_DONE  (1U << 0)
#define CAL_FLAG_SPAN_DONE  (1U << 1)
#define CAL_FLAG_TEMP_DONE  (1U << 2)

#define CAL_STRUCT_VERSION  3U

typedef enum {
    LC_BAR_PRECISION  = 0, // Miniature single-point beam (0.5–2 kg)
    LC_BAR_STANDARD   = 1, // Standard kitchen/barista beam (3–10 kg)
    LC_PLATFORM_HEAVY = 2, // Heavy platform/industrial beam (20–200 kg)
    LC_HALF_BRIDGE    = 3, // 4x half-bridge bathroom/parcel array
    LC_S_TYPE         = 4, // Tension/compression S-beam
    LC_CUSTOM         = 5, // User-defined parameters
} loadcell_type_t;

typedef enum {
    FILTER_BALANCED  = 0, // Smooth idle + crisp step response
    FILTER_FAST      = 1, // Fast drip / pour-over response
    FILTER_PRECISION = 2, // Ultra-calm laboratory / micro-dosing
} filter_preset_t;

typedef enum {
    NVS_STATUS_DEFAULTS    = 0,
    NVS_STATUS_OK          = 1,
    NVS_STATUS_MIGRATED_V2 = 2,
    NVS_STATUS_CRC_RESET   = 3,
    NVS_STATUS_SAVE_ERROR  = 4,
} nvs_cal_status_t;

// Legacy v2 layout kept strictly for zero-loss migration from "cal_v2"
typedef struct {
    int32_t zero_offset;
    float scale_factor;
    float temp_cal_ref;
    float thermal_drift_coeff;
    float creep_decay_coeff;
    float temp_offset_c;
    uint32_t crc32;
} cal_data_v2_t;

// v3 layout stored under NVS key "cal_v3"
typedef struct {
    uint32_t version;           // CAL_STRUCT_VERSION (3)
    int32_t zero_offset;        // raw 24-bit ADC zero count
    float scale_factor;         // raw counts per gram
    float temp_cal_ref;         // reference calibration temperature (C)
    float thermal_drift_coeff;  // grams per deg C (default 0.0f — no phantom drift!)
    float creep_decay_coeff;    // grams (default 0.0f)
    float temp_offset_c;        // 1-point DS18B20 probe offset (C)

    uint32_t cal_flags;         // CAL_FLAG_* bitmask
    uint32_t cal_count;         // total successful calibration writes
    uint8_t loadcell_type;      // loadcell_type_t
    uint8_t filter_preset;      // filter_preset_t
    uint16_t reserved;          // explicit alignment padding

    float capacity_g;           // rated max capacity (grams)
    float readability_g;        // nominal display step d (grams)
    float azt_band_g;           // auto-zero tracking capture window (grams)
    float zero_deadband_g;      // empty-pan snap-to-zero deadband (grams)
    float overload_pct;         // overload alarm percentage (100..150%)
    float rated_mv_per_v;       // loadcell rated output (mV/V, diagnostic)
    float ref_mass_g;           // last reference span mass used (grams)

    uint32_t crc32;             // esp_rom_crc32_le over preceding fields
} cal_data_t;

esp_err_t nvs_storage_init(void);
void nvs_storage_defaults(cal_data_t *out);
void nvs_storage_apply_loadcell_preset(cal_data_t *cal, loadcell_type_t type, float capacity_g);
bool nvs_storage_validate_cal(const cal_data_t *cal);
esp_err_t nvs_storage_load_cal(cal_data_t *out, bool *used_defaults, nvs_cal_status_t *status_out);
esp_err_t nvs_storage_save_cal(cal_data_t *cal);
esp_err_t nvs_storage_factory_reset(cal_data_t *out);

#ifdef __cplusplus
}
#endif
